plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.10"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.10"
}

android {
    namespace = "com.clearcam.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.clearcam.app"
        minSdk = 26
        targetSdk = 34
        // 小版本号随每次修复递增，设置页「关于」与直播日志首行会显示，便于区分安装的包
        versionCode = 78
        versionName = "1.8.5"
        // QHVC/GodSees SDK 的 .so 是包体大头（libqhffmpeg.so 单个 20MB），
        // 只保留 arm64-v8a：2019 年后的设备与 x86_64 模拟器（ARM 转译）均覆盖，
        // 去掉 armeabi-v7a 重复的一整套可省约 20MB+。
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        release {
            // R8 裁剪 + 资源收缩：classes.dex 从 32MB 降到 ~x MB；keep 规则见 proguard-rules.pro
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // 三方库附带的许可文本与 Kotlin 反射元数据（运行时不使用 kotlin-reflect）
            excludes += "/META-INF/androidx/**"
            excludes += "/kotlin/**"
            excludes += "DebugProbesKt.bin"
        }
        jniLibs {
            // 帝视 GodSee SDK 的 9 个 so 随 APK 压缩分发，避免未压缩体积翻倍
            useLegacyPackaging = true
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    implementation(composeBom)

    // COUI —— ColorOS 风格的 Compose 组件库
    implementation("io.github.suqi8.coui.kmp:coui-ui:2.2.0")
    implementation("io.github.suqi8.coui.kmp:coui-preference:2.2.0")
    implementation("io.github.suqi8.coui.kmp:coui-icons:2.2.0")

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // 网络与序列化
    implementation("com.squareup.okhttp3:okhttp:5.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // 本地存储
    implementation("androidx.datastore:datastore-preferences:1.2.0")

    // WebView 文档开始注入（最早时机抓包）
    implementation("androidx.webkit:webkit:1.14.0")

    // 帝视 GodSee / 智汇云 P2P SDK（在线卡录像）：jar + jniLibs
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar"))))
}
