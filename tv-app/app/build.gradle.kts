plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

fun prop(name: String): String = (project.findProperty(name) as String?)?.trim().orEmpty()

android {
    namespace = "org.cinemabaptist.kiosk"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.cinemabaptist.kiosk"
        // Fire OS 6 (Android 7.1) and newer: covers Insignia/Toshiba Fire TV Edition sets.
        minSdk = 25
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"

        buildConfigField("String", "DEFAULT_SERVER_URL", "\"${prop("kioskServerUrl")}\"")
        buildConfigField("String", "DEFAULT_KIOSK_KEY", "\"${prop("kioskKey")}\"")

        // Fire TV hardware is ARM; skipping x86 roughly halves the APK.
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }

    signingConfigs {
        create("release") {
            val ks = System.getenv("KIOSK_KEYSTORE_FILE")
            if (!ks.isNullOrBlank()) {
                storeFile = file(ks)
                storePassword = System.getenv("KIOSK_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KIOSK_KEY_ALIAS")
                keyPassword = System.getenv("KIOSK_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Without a keystore the release build is signed with the debug key, which is
            // fine for sideloading. Set the KIOSK_KEYSTORE_* env vars before store upload.
            signingConfig = if (System.getenv("KIOSK_KEYSTORE_FILE").isNullOrBlank())
                signingConfigs.getByName("debug") else signingConfigs.getByName("release")
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true // java.time on Fire OS 6
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging { jniLibs { useLegacyPackaging = true } }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation("org.videolan.android:libvlc-all:3.7.8")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    testImplementation("junit:junit:4.13.2")
}
