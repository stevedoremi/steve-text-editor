plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 릴리스 서명
//  KEYSTORE_PATH · KEYSTORE_PASSWORD · KEY_ALIAS · KEY_PASSWORD 환경변수가 모두 있으면
//  그 키로, 없으면 debug 키로 서명한다(그래도 설치 가능한 APK 가 나온다).
val keystorePath = System.getenv("KEYSTORE_PATH")
val keystorePassword = System.getenv("KEYSTORE_PASSWORD")
val keyAliasValue = System.getenv("KEY_ALIAS")
val keyPasswordValue = System.getenv("KEY_PASSWORD") ?: keystorePassword
val releaseKeystoreFile = keystorePath
    ?.takeIf { it.isNotBlank() }
    ?.let { path -> file(path) }
    ?.takeIf { it.exists() }
val hasReleaseSigning = releaseKeystoreFile != null &&
    !keystorePassword.isNullOrBlank() &&
    !keyAliasValue.isNullOrBlank()

android {
    namespace = "com.steve.texteditor"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.steve.texteditor"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = keystorePassword
                keyAlias = keyAliasValue
                keyPassword = keyPasswordValue
            }
        }
    }

    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
        }
        getByName("release") {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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
        buildConfig = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
}
