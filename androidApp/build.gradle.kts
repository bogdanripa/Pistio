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

// A release build without the web client id ships with Google sign-in broken (build 51 did, from a
// checkout without local.properties). Fail any release task instead.
gradle.taskGraph.whenReady {
    val releasing = allTasks.any { it.project == project && Regex("(assemble|bundle)Release").matches(it.name) }
    if (releasing && !googleWebClientId.endsWith(".apps.googleusercontent.com")) {
        throw GradleException("pistio.googleWebClientId is empty: set it in local.properties (see docs/google-sign-in.md) before a release build")
    }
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

/**
 * Firebase Cloud Messaging (friend-request pushes): read from androidApp/google-services.json when it's
 * there (kept out of git). Without it the app builds the same and push stays off.
 */
val firebase: Map<String, String> = run {
    // androidApp/google-services.json, else ~/.pistio/google-services.json (the release machine keeps it there).
    val f = file("google-services.json").takeIf { it.exists() }
        ?: File(System.getProperty("user.home"), ".pistio/google-services.json")
    if (!f.exists()) return@run emptyMap()
    @Suppress("UNCHECKED_CAST")
    val j = groovy.json.JsonSlurper().parse(f) as Map<String, Any?>
    val info = j["project_info"] as Map<String, Any?>
    @Suppress("UNCHECKED_CAST")
    val client = (j["client"] as List<Map<String, Any?>>).firstOrNull {
        ((it["client_info"] as Map<*, *>)["android_client_info"] as Map<*, *>)["package_name"] == "app.pistio.android"
    } ?: return@run emptyMap()
    mapOf(
        "appId" to (client["client_info"] as Map<*, *>)["mobilesdk_app_id"].toString(),
        "apiKey" to ((client["api_key"] as List<*>).first() as Map<*, *>)["current_key"].toString(),
        "projectId" to info["project_id"].toString(),
        "senderId" to info["project_number"].toString(),
    )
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
    // The world's ski areas (shared/catalog/skiareas.tsv), for recognising a first visit offline.
    sourceSets["main"].assets.srcDir("../shared/catalog")

    defaultConfig {
        applicationId = "app.pistio.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 67
        versionName = "1.0.21"
        // Test hooks (developer sign-in with demo friends, tools/replay) in a release build, for verifying on replays of
        // real days: ./gradlew :androidApp:assembleRelease -Ppistio.replay=true. Never set for store builds.
        buildConfigField("boolean", "TEST_HOOKS", (project.findProperty("pistio.replay") == "true").toString())
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
        buildConfigField("String", "FIREBASE_APP_ID", "\"${firebase["appId"].orEmpty()}\"")
        buildConfigField("String", "FIREBASE_API_KEY", "\"${firebase["apiKey"].orEmpty()}\"")
        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"${firebase["projectId"].orEmpty()}\"")
        buildConfigField("String", "FIREBASE_SENDER_ID", "\"${firebase["senderId"].orEmpty()}\"")
        // Instrumented UI tests (src/androidTest): ./gradlew :androidApp:connectedDebugAndroidTest on a running emulator.
        // Each test starts from a fresh install state (the orchestrator clears the app's data and permissions between tests).
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testInstrumentationRunnerArguments["clearPackageData"] = "true"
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

    // `-PtestBuildType=minified`: the UI tests against an R8-shrunk build (the release's rules, debug hooks on).
    testBuildType = (project.findProperty("testBuildType") as String?) ?: "debug"
    buildTypes {
        create("minified") {
            initWith(getByName("debug"))
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "proguard-test.pro")
            matchingFallbacks += listOf("debug")
        }
        release {
            // R8: Play's DEX optimisation check (due Feb 2027), and a much smaller app. The `minified` UI suite runs the same
            // rules; build/outputs/mapping/release/mapping.txt turns crash stack traces back into names.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
        animationsDisabled = true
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
    // ProcessLifecycleOwner: the app going to the background (location bg_state).
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.play.services.location)
    // The small engine of Pistio's own voice (tools/voice-engine): 64-bit ARM only, other phones keep their own voice.
    implementation(files("libs/onnxruntime.aar"))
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
    // The invite someone came from, passed on by Google Play (WaitingInvite).
    implementation(libs.installreferrer)
    // Wear OS companion link.
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.play.services)
    // Friend-request pushes (Firebase Cloud Messaging). Off until google-services.json is present.
    implementation(libs.firebase.messaging)

    // Screenshot tests: ./gradlew :androidApp:recordRoborazziDebug → androidApp/build/outputs/roborazzi
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.test.ext)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)

    // Instrumented UI tests on an emulator or phone: ./gradlew :androidApp:connectedDebugAndroidTest
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    androidTestUtil("androidx.test:orchestrator:1.5.1")
}
