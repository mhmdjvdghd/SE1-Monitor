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
        versionCode = 1
        versionName = "0.1.0"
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
            isMinifyEnabled = false
        }
        release {
            if (hasReleaseKey) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
