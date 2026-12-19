plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

val releaseKeystorePath: String? = System.getenv("SE1_KEYSTORE_PATH")
val hasReleaseKey: Boolean = !releaseKeystorePath.isNullOrBlank()

android {
    namespace = "ir.se1.monitor.wear"
    compileSdk = 36

    defaultConfig {
        // Same applicationId as the phone companion so Wearable Data Layer
        // messages and DataItems are routed between the paired phone and watch.
        applicationId = "ir.se1.monitor"
        minSdk = 30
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
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.wear.watchface.complications.data.source.ktx)
    implementation(libs.androidx.wear.tiles)
    implementation(libs.androidx.wear.protolayout)
    implementation(libs.androidx.wear.protolayout.material3)
    implementation(libs.guava.android)
    implementation(libs.playservices.wearable)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
