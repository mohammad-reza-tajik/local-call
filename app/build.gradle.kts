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
        // Hobby-project setup: the keystore lives in the repo, so every CI build is signed with the
        // same key and installs over the previous one. Anyone who can read the repo can sign as you,
        // so for anything public move this to GitHub secrets.
        create("release") {
            storeFile = file("release.jks")
            storePassword = "zRa9i7gcbSR6PRcwCKBjHkcH"
            keyAlias = "localcall"
            keyPassword = "zRa9i7gcbSR6PRcwCKBjHkcH"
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
            signingConfig = signingConfigs.getByName("release")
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

// Kotlin is built into AGP 9, so no Kotlin plugin is applied.
// Only the Kotlin standard library comes along (added automatically, and shrunk by R8).
// No Compose, no AndroidX: plain Android framework views, which keeps the APK tiny.
