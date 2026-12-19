plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

val releaseKeystorePath: String? = System.getenv("SE1_KEYSTORE_PATH")
val hasReleaseKey: Boolean = !releaseKeystorePath.isNullOrBlank()

android {
    namespace = "ir.se1.monitor.companion"
    compileSdk = 36

    defaultConfig {
        // Shared with the Wear OS module so Wearable Data Layer can route
        // messages and DataItems between the phone and the watch.
        applicationId = "ir.se1.monitor"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "0.3.0"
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
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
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

    buildFeatures {
        viewBinding = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.google.material)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.playservices.wearable)
    testImplementation(libs.junit)
}
