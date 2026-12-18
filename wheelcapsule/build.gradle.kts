plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    id("maven-publish")
}

android {
    namespace = "com.shinemeow.wheelcapsule"
    compileSdk = 37

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
        // 组件只用到 Compose 1.7 的 API，不依赖 compileSdk 37 的新符号；
        // 把 AAR 的 minCompileSdk 降到 35，避免宿主被迫升到 37 才能依赖。
        aarMetadata {
            minCompileSdk = 35
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // 供 publishToMavenLocal / JitPack 生成 AAR 使用
    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // 只依赖标准 Compose。不引 BOM，避免抬高宿主工程的 Compose 版本；
    // 下列版本是 Compose 1.7 系列基线，宿主用更高版本时会由 Gradle 自然升级。
    api("androidx.compose.ui:ui:1.7.6")
    api("androidx.compose.foundation:foundation:1.7.6")
    api("androidx.compose.material3:material3:1.3.1")
    // @Preview 只需要注解与工具，不打进 AAR
    compileOnly("androidx.compose.ui:ui-tooling-preview:1.7.6")
    debugImplementation("androidx.compose.ui:ui-tooling:1.7.6")
}

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "com.shinemeow"
            artifactId = "wheelcapsule"
            version = "1.0.0"
            afterEvaluate { from(components["release"]) }
        }
    }
}
