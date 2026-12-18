plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.offlinetranslator"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.offlinetranslator"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // Google ML Kit 온디바이스 번역 (언어팩을 받은 뒤에는 인터넷 없이 동작)
    implementation("com.google.mlkit:translate:17.0.3")
}
