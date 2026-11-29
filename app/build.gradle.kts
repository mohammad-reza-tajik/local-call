plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.localcall"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.localcall"
        minSdk = 14 // Android 4.0
        targetSdk = 36
        versionCode = 2
        versionName = "2.0"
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
            // Signed with the auto-generated debug key so the CI APK is installable as-is.
            // Swap for a real keystore before publishing anywhere.
            signingConfig = signingConfigs.getByName("debug")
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
