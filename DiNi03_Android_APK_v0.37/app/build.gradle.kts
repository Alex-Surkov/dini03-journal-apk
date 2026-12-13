plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ru.dini03.journal"
    compileSdk = 34

    defaultConfig {
        applicationId = "ru.dini03.journal"
        minSdk = 24
        targetSdk = 34
        versionCode = 37
        versionName = "0.37"
    }

    signingConfigs {
        create("release") {
            storeFile = file("dini03-release.jks")
            storePassword = "dini03field2026"
            keyAlias = "dini03key"
            keyPassword = "dini03field2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
}
