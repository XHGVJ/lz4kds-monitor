plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

/** Gradle 命令行属性 -PverCode= -PverName= 由 CI 传入；本地构建时退回默认值。 */
fun buildVersionCode(): Int = (project.findProperty("verCode") as String?)?.toIntOrNull() ?: 1
fun buildVersionName(): String = (project.findProperty("verName") as String?) ?: "1.0.0"

android {
    namespace = "io.github.lz4kdsmonitor"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.lz4kdsmonitor"
        minSdk = 26
        targetSdk = 35
        versionCode = buildVersionCode()
        versionName = buildVersionName()
    }

    signingConfigs {
        // CI 用 keystore/release.jks（由 workflow 生成并缓存），本地没有就跳过签名配置，
        // 这样 assembleDebug 在没有 keystore 的机器上也能直接跑。
        val ksFile = rootProject.file("keystore/release.jks")
        if (ksFile.exists()) {
            create("release") {
                storeFile = ksFile
                storePassword = System.getenv("KEYSTORE_PASSWORD") ?: "lz4kdsmonitor"
                keyAlias = System.getenv("KEY_ALIAS") ?: "lz4kds"
                keyPassword = System.getenv("KEY_PASSWORD") ?: "lz4kdsmonitor"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            signingConfig = signingConfigs.findByName("release")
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
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
}
