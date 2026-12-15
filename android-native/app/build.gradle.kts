plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.artifi.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.artifi.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("VERSION_CODE").orNull?.toIntOrNull() ?: 1
        versionName = providers.gradleProperty("VERSION_NAME").orElse("1.0.0").get()
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("ARTIFI_RELEASE_STORE_FILE")
            if (!keystorePath.isNullOrBlank()) storeFile = file(keystorePath)
            storePassword = System.getenv("ARTIFI_RELEASE_STORE_PASSWORD") ?: ""
            keyAlias = System.getenv("ARTIFI_RELEASE_KEY_ALIAS") ?: ""
            keyPassword = System.getenv("ARTIFI_RELEASE_KEY_PASSWORD") ?: ""
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
}

dependencies {
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}
