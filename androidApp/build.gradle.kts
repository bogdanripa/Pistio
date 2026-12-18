import java.util.Properties

/**
 * OAuth "Web application" client id used as the server client id for Sign in with Google
 * (see docs/google-sign-in.md). Set `pistio.googleWebClientId` in local.properties,
 * gradle.properties or the PISTIO_GOOGLE_WEB_CLIENT_ID environment variable.
 */
val googleWebClientId: String = run {
    val local = Properties().apply {
        rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    local.getProperty("pistio.googleWebClientId")
        ?: providers.gradleProperty("pistio.googleWebClientId").orNull
        ?: System.getenv("PISTIO_GOOGLE_WEB_CLIENT_ID")
        ?: ""
}

/**
 * Release (upload key) signing, read from a properties file kept outside the repo:
 * ~/.pistio/keystore.properties by default, or the path in PISTIO_KEYSTORE_PROPERTIES.
 * Keys: storeFile, storePassword, keyAlias, keyPassword. Without it, release builds are unsigned.
 */
val releaseKeystore: Properties? = run {
    val path = System.getenv("PISTIO_KEYSTORE_PROPERTIES")
        ?: "${System.getProperty("user.home")}/.pistio/keystore.properties"
    file(path).takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "app.pistio.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.pistio.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 12
        versionName = "1.0.1"
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
    }

    signingConfigs {
        releaseKeystore?.let { k ->
            create("release") {
                storeFile = file(k.getProperty("storeFile"))
                storePassword = k.getProperty("storePassword")
                keyAlias = k.getProperty("keyAlias")
                keyPassword = k.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                // Robolectric fetches its Android runtime itself; use the same Maven Central mirror as the build.
                it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2/")
                it.systemProperty("roborazzi.test.record", "true")
                it.maxHeapSize = "3g"
            }
        }
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.compose.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.service)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.play.services.location)
    implementation(libs.androidx.work)
    implementation(libs.core.splashscreen)
    implementation(libs.osmdroid)
    implementation(libs.documentfile)
    // QR codes for invites (friend next to you without the app).
    implementation(libs.zxing.core)
    // Pinned: older transitive versions break registerForActivityResult.
    implementation(libs.fragment)
    // Sign in with Google (Credential Manager) — the only sign-in method.
    implementation(libs.credentials)
    implementation(libs.credentials.play.services)
    implementation(libs.googleid)
    // Wear OS companion link.
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.play.services)

    // Screenshot tests: ./gradlew :androidApp:recordRoborazziDebug → androidApp/build/outputs/roborazzi
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.test.ext)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
