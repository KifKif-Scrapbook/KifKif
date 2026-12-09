
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.kifkif_scrapbook"
    compileSdk = 35

    defaultConfig {
        // The app's permanent identity (Android, F-Droid). Matches github.com/KifKif-Scrapbook.
        // Changing it would make Android treat the app as a different app.
        applicationId = "io.github.kifkif_scrapbook"
        minSdk = 26
        targetSdk = 35
        versionCode = 12
        versionName = "1.2.0"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    // Compile for Java 17 with whatever JDK (17 or newer) runs Gradle: no toolchain download.
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    // FileProvider, to share sync files (already used by the libraries above)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    // QR codes for pairing (both Apache-2.0, F-Droid friendly)
    implementation("com.google.zxing:core:3.5.4")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    // Drag-to-reorder for the card wall (Apache-2.0, F-Droid friendly; 2.4.x matches Compose 1.7)
    implementation("sh.calvin.reorderable:reorderable:2.4.3")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
