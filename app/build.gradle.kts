plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val runNum = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 19
val patchNum = (runNum - 19).coerceAtLeast(0)

android {
    namespace = "com.lnstin.sitevisa"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lnstin.sitevisa"
        minSdk = 26
        targetSdk = 35
        versionCode = 200 + runNum
        versionName = "2.2.$patchNum"
    }

    signingConfigs {
        create("fixed") {
            // 固定签名：保证每次云端编译的 APK 可以直接覆盖安装（不丢数据）
            storeFile = rootProject.file("keystore/sitevisa.p12")
            storePassword = "sitevisa2026"
            keyAlias = "sitevisa"
            keyPassword = "sitevisa2026"
            storeType = "pkcs12"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixed")
        }
        debug {
            signingConfig = signingConfigs.getByName("fixed")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
