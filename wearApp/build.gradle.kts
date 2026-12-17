plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.pistio.wear"
    compileSdk = 36

    defaultConfig {
        // Must equal the phone app's id: the Wear OS Data Layer only connects apps with the same id.
        applicationId = "app.pistio.android"
        minSdk = 30
        targetSdk = 35
        // Same listing as the phone app, so its version codes must never collide: 1_000_000 + n.
        versionCode = 1_000_003
        versionName = "1.0.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation(project(":shared"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.icons)
    implementation(libs.wear.compose.material)
    implementation(libs.wear.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.fragment) // play-services pulls an old Fragment; activity-result needs ≥ 1.3
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.play.services)
}
