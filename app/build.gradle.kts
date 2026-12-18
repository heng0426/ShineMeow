import icons.GenerateAppIconTask

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.shinemeow.app"
    compileSdk = 37
    // 用本机已装的 NDK 30，避免 AGP 联网去装它默认的 ndk;28.2.13676358
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "com.shinemeow.app"
        minSdk = 28
        targetSdk = 37
        versionCode = 2
        versionName = "1.2.0"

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

    // ===== 签名（release 自测用）=====
    // release 复用本机 debug keystore（alias androiddebugkey，密码都是默认的 android）：
    // 证书与 debug 包**完全一致**，所以 release 包能直接覆盖安装已装的 debug 包，
    // prefs/缩略图缓存/已下载标记全部保留，不用卸载重装。
    // ⚠️ 这只是"内部自测版"签名，不能对外发布（debug 证书人人都能生成）；
    //    将来正式发布要换成自己的 keystore —— 换签名后必须先卸载旧包才能装。
    signingConfigs {
        create("selfTest") {
            // keystore 位置跟随 ANDROID_USER_HOME（本机已把 .android 迁到 D 盘）；
            // 未设置该变量时回退到传统的 ~/.android。
            val androidUserHome = System.getenv("ANDROID_USER_HOME")
                ?.takeIf { it.isNotBlank() }
                ?: (System.getProperty("user.home") + "/.android")
            storeFile = file("$androidUserHome/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("selfTest")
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
    // 摄影参数调值已改用自绘胶囊滚轮（ParamWheel.kt WheelCapsule，组件参考移植），
    // 第三方滚轮库退役（material3-picker / WheelPickerCompose / kotlinx-collections-immutable）。
    // 快速滚动条（右侧可拖动定位）已自绘（GridParts.GridScrollbarOverlay）。
    // 曾用 com.github.nanihadesuka:LazyColumnScrollbar:2.2.0，但它的滑块位置按 item 索引算，
    // 而本工程日期节头只占 1 个 item 却有一整行高、照片一行是 3 个 item —— 跨节头必跳，
    // 且映射改不动，于是 2026-10-23 移除依赖（绘制与拖动都自己实现）。
}