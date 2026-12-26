import icons.GenerateAppIconTask
import java.security.MessageDigest
import java.time.LocalDate
import java.util.Locale
import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// 版本号与发布信息统一来自根目录 version.properties，避免 versionCode、update.json 与 tag 漂移
val versionFile = rootProject.file("version.properties")
val appVersion = Properties().apply {
    if (versionFile.exists()) versionFile.reader(Charsets.UTF_8).use { load(it) }
}
val appVersionCode = appVersion.getProperty("versionCode")?.toIntOrNull() ?: 1
val appVersionName = appVersion.getProperty("versionName")?.trim().orEmpty().ifEmpty { "0.0.0" }
val appMinSdk = appVersion.getProperty("minSdk")?.toIntOrNull() ?: 28
val appRepo = appVersion.getProperty("repo")?.trim().orEmpty().ifEmpty { "heng0426/ShineMeow" }
val appChangelog = appVersion.getProperty("changelog", "")
    .split("|")
    .map { it.trim() }
    .filter { it.isNotEmpty() }
val appMirrors = appVersion.getProperty("mirrors", "")
    .split("|")
    .map { it.trim() }
    .filter { it.startsWith("https://") }

// 正式发布签名配置不入库：keystore.properties 与 .jks 均保存在本机与离线备份中
val keystoreFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystoreFile.exists()) keystoreFile.reader(Charsets.UTF_8).use { load(it) }
}
val releaseStorePath = keystoreProps.getProperty("storeFile")?.trim().orEmpty()
val releaseStoreFile = releaseStorePath.takeIf { it.isNotEmpty() }?.let { rootProject.file(it) }
val hasReleaseKey = keystoreFile.exists() &&
    releaseStoreFile != null &&
    releaseStoreFile.isFile &&
    !keystoreProps.getProperty("storePassword").isNullOrBlank() &&
    !keystoreProps.getProperty("keyAlias").isNullOrBlank() &&
    !keystoreProps.getProperty("keyPassword").isNullOrBlank()

android {
    namespace = "com.shinemeow.app"
    compileSdk = 37
    // 用本机已装的 NDK 30，避免 AGP 联网去装它默认的 ndk;28.2.13676358
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "com.shinemeow.app"
        minSdk = appMinSdk
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField(
            "String",
            "UPDATE_REPO",
            "\"${appRepo.replace("\\", "\\\\").replace("\"", "\\\"")}\"",
        )

        ndk {
            // 只编 arm64；以后要支持老 32 位机再加 armeabi-v7a（需重编一遍库）
            abiFilters += "arm64-v8a"
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.1.2"
        }
    }

    packaging {
        jniLibs {
            // 关键：让 .so 以解压形式放在 /data/app/.../lib/，
            // 这样 camlib 的 dlopen 才能找到依赖（默认 false 会直接从 APK 加载）
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    // ===== 正式发布签名 =====
    // keystore 与口令走仓库根目录 keystore.properties（已 gitignore，绝不入库）。
    // 使用独立发布证书可长期平滑覆盖升级，不随本机 debug.keystore 变化；
    // 缺失配置时不回退 debug 签名，仅告警并输出未签名包，防止调试签名包被误发。
    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias").trim()
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            if (hasReleaseKey) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                logger.warn(
                    "[ShineMeow] 未找到完整的 keystore.properties，release 包将不签名；" +
                        "请先配置 keystore.properties 与 shinemeow-release.jks 后再出包。",
                )
            }
            // 不开 R8：Compose + 大量 JNI 反射点（GPhoto2Bridge 的 native* 静态方法、
            // gphoto2 的 .so 回调）一旦被裁剪/改名的后果是"装机后连相机即崩"，
            // 而本项目 release 的主要收益只是关掉 debuggable 的那些运行时开销。
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
}

kotlin {
    compilerOptions {
        // Gradle 9.x 已移除 kotlinOptions DSL，用 compilerOptions 替代
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}


// ===== 应用图标：构建时自动读取仓库根 img/logo.png 生成 mipmap =====
// 逻辑在 buildSrc（Gradle Kotlin DSL 脚本里引用不到 java.awt）；换图标只需替换 logo.png 重新编译
val generateAppIcon = tasks.register("generateAppIcon", GenerateAppIconTask::class.java)
tasks.named("preBuild") { dependsOn(generateAppIcon) }

/**
 * 一键出包：assembleRelease + 复制到 dist/ + 生成 GitHub Release 需要的 update.json。
 *
 * 产物：
 * - dist/shinemeow.apk           发布用固定资源名（URL 恒定）
 * - dist/拾影喵-v<版本>.apk       便于人工识别与存档
 * - dist/update.json             版本清单，随 Release 一起上传
 *
 * 使用独立 DefaultTask 类以兼容 Gradle Configuration Cache。
 */
abstract class ReleaseArtifactsTask : DefaultTask() {

    @get:Input
    abstract val versionCode: Property<Int>

    @get:Input
    abstract val versionName: Property<String>

    @get:Input
    abstract val repo: Property<String>

    @get:Input
    abstract val minSdk: Property<Int>

    @get:Input
    abstract val changelog: ListProperty<String>

    @get:Input
    abstract val mirrors: ListProperty<String>

    @get:Input
    abstract val signingReady: Property<Boolean>

    @get:InputFile
    abstract val apk: RegularFileProperty

    @get:OutputFile
    abstract val fixedApk: RegularFileProperty

    @get:OutputFile
    abstract val versionedApk: RegularFileProperty

    @get:OutputFile
    abstract val manifestFile: RegularFileProperty

    @TaskAction
    fun generate() {
        if (!signingReady.get()) {
            throw GradleException(
                "缺少 keystore.properties 或签名文件不存在，无法生成可覆盖升级的 release 包。" +
                    "请先恢复 shinemeow-release.jks 与 keystore.properties。",
            )
        }
        val code = versionCode.get()
        val name = versionName.get().trim()
        val notes = changelog.get()
        if (code <= 0) throw GradleException("version.properties 中的 versionCode 必须大于 0")
        if (name.isEmpty()) throw GradleException("version.properties 中的 versionName 不能为空")
        if (notes.isEmpty()) throw GradleException("version.properties 中的 changelog 不能为空")

        val apkFile = apk.get().asFile
        if (!apkFile.isFile) throw GradleException("未找到 release 产物：${apkFile.absolutePath}")

        fixedApk.get().asFile.apply { parentFile.mkdirs() }
        apkFile.copyTo(fixedApk.get().asFile, overwrite = true)
        apkFile.copyTo(versionedApk.get().asFile, overwrite = true)

        val sha256 = MessageDigest.getInstance("SHA-256").run {
            apkFile.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    update(buffer, 0, read)
                }
            }
            digest().joinToString("") { "%02x".format(it) }
        }

        // 指向不可变的版本标签资产地址，避免检查与下载之间发版导致哈希错配
        val apkUrl = "https://github.com/${repo.get()}/releases/download/v$name/shinemeow.apk"
        val changelogJson = notes.joinToString(", ") { "\"${it.jsonEscape()}\"" }
        val mirrorsJson = mirrors.get().joinToString(", ") { "\"${it.jsonEscape()}\"" }
        val json = buildString {
            append("{\n")
            append("  \"versionCode\": $code,\n")
            append("  \"versionName\": \"${name.jsonEscape()}\",\n")
            append("  \"apkUrl\": \"${apkUrl.jsonEscape()}\",\n")
            append("  \"sha256\": \"$sha256\",\n")
            append("  \"sizeBytes\": ${apkFile.length()},\n")
            append("  \"minSdk\": ${minSdk.get()},\n")
            append("  \"changelog\": [$changelogJson],\n")
            append("  \"mirrors\": [$mirrorsJson],\n")
            append("  \"publishedAt\": \"${LocalDate.now()}\"\n")
            append("}\n")
        }
        manifestFile.get().asFile.writeText(json, Charsets.UTF_8)

        val sizeMb = String.format(Locale.US, "%.2f", apkFile.length() / 1024.0 / 1024.0)
        logger.lifecycle(
            """
            |
            |[ShineMeow] 发布产物已生成：
            |  dist/shinemeow.apk          $sizeMb MB
            |  dist/拾影喵-v$name.apk
            |  dist/update.json            versionCode $code
            |  sha256 $sha256
            |
            |下一步（发版打 Tag / 创建 Release 前请先确认）：
            |  git tag v$name && git push origin v$name
            |  gh release create v$name dist/shinemeow.apk dist/update.json --title "拾影喵 $name" --generate-notes
            |
            """.trimMargin(),
        )
    }

    private fun String.jsonEscape(): String = buildString {
        for (ch in this@jsonEscape) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
    }
}

val distDir = rootProject.layout.projectDirectory.dir("dist")

tasks.register<ReleaseArtifactsTask>("releaseArtifacts") {
    group = "release"
    description = "构建 release 包，输出 dist/shinemeow.apk 与 dist/update.json"

    dependsOn("assembleRelease")

    versionCode.set(appVersionCode)
    versionName.set(appVersionName)
    repo.set(appRepo)
    minSdk.set(appMinSdk)
    changelog.set(appChangelog)
    mirrors.set(appMirrors)
    signingReady.set(hasReleaseKey)
    apk.set(layout.buildDirectory.file("outputs/apk/release/app-release.apk"))
    fixedApk.set(distDir.file("shinemeow.apk"))
    versionedApk.set(distDir.file("拾影喵-v$appVersionName.apk"))
    manifestFile.set(distDir.file("update.json"))
}

dependencies {
    // 自绘胶囊滚轮已抽成独立 library（wheelcapsule/），其他项目可直接复用
    implementation(project(":wheelcapsule"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    // Material Icons（Icons.Filled.*）：此前经 material3 传递间接可用；引入 material3-picker
    // 后其传递的 icons-core 在 runtime classpath 解析中丢失（compile 有、runtime 无 →
    // 装机后连接即 ClassNotFoundException Icons$Filled 闪退），显式声明强制进包。
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    testImplementation("junit:junit:4.13.2")
    // 摄影参数调值已改用自绘胶囊滚轮（ParamWheel.kt WheelCapsule，组件参考移植），
    // 第三方滚轮库退役（material3-picker / WheelPickerCompose / kotlinx-collections-immutable）。
    // 快速滚动条（右侧可拖动定位）已自绘（GridParts.GridScrollbarOverlay）。
    // 曾用 com.github.nanihadesuka:LazyColumnScrollbar:2.2.0，但它的滑块位置按 item 索引算，
    // 而本工程日期节头只占 1 个 item 却有一整行高、照片一行是 3 个 item —— 跨节头必跳，
    // 且映射改不动，于是 2026-10-23 移除依赖（绘制与拖动都自己实现）。
}