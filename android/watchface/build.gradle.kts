plugins {
    alias(libs.plugins.android.application)
}

val releaseKeystorePath: String? = System.getenv("SE1_KEYSTORE_PATH")
val hasReleaseKey: Boolean = !releaseKeystorePath.isNullOrBlank()

android {
    namespace = "ir.se1.monitor.face"
    compileSdk = 36

    defaultConfig {
        applicationId = "ir.se1.monitor.face"
        minSdk = 33
        targetSdk = 36
        versionCode = 5
        versionName = "0.4.0"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storeType = System.getenv("SE1_KEYSTORE_TYPE") ?: "PKCS12"
                storePassword = System.getenv("SE1_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SE1_KEY_ALIAS") ?: "se1monitor"
                keyPassword = System.getenv("SE1_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // WFF packages must be resource-only. R8 strips the generated R class
            // so no classes.dex (code) is packaged into the watch face APK.
            isMinifyEnabled = true
            isShrinkResources = false
        }
        release {
            if (hasReleaseKey) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
