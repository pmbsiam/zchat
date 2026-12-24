plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

fun env(name: String, default: String = "") = System.getenv(name)?.takeIf { it.isNotBlank() } ?: default

android {
    namespace = "com.zchat.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.android.zchat"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
        // Values come from GitHub secrets at build time, never from the source code.
        buildConfigField("String", "BOT_TOKEN", "\"${env("TELEGRAM_BOT_TOKEN")}\"")
        buildConfigField("String", "CHANNEL_ID", "\"${env("TELEGRAM_CHAT_ID", "-1006008341351")}\"")
    }

    signingConfigs {
        getByName("debug") {
            val ks = env("KEYSTORE_FILE")
            if (ks.isNotEmpty()) {
                storeFile = file(ks)
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
}
