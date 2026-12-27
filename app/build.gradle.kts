plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.quiet.notes"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.quiet.notes"
        minSdk = 26 // variable fonts
        targetSdk = 36
        versionCode = 3
        versionName = "0.3"
    }
    buildTypes {
        // ponytail: signed with the debug key of the PC that builds it. Changing it means reinstalling; do that before any app store.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517") // android.jar only stubs org.json
}
