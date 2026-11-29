plugins {
    alias(libs.plugins.android.application)
}

// CI passes the run number, so every build gets a higher versionCode and can be installed over the last one.
val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0

android {
    namespace = "com.localcall"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.localcall"
        minSdk = 14 // Android 4.0
        targetSdk = 36
        versionCode = 100 + runNumber
        versionName = "2.0.$runNumber"
    }

    signingConfigs {
        // Only defined when CI restored the keystore from GitHub secrets.
        val keystorePath = System.getenv("KEYSTORE_PATH")
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8 shrinks, optimizes and obfuscates the code; resource shrinking drops unused resources.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Your own key when the secrets exist (updates install over old versions);
            // otherwise the debug key, so the build never fails.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    lint {
        checkReleaseBuilds = false
    }

    dependenciesInfo {
        // Removes Google's signed dependency metadata blob from the APK.
        includeInApk = false
    }
}

// No dependencies on purpose: plain Android framework only, which keeps the APK tiny.
