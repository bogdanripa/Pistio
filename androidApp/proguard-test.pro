# Only for the `minified` test build: the UI tests reach into app classes by name, so no renaming there.
# Shrinking and optimisation still run exactly as in release.
-dontobfuscate
-keep class app.pistio.android.** { *; }
# The test APK links against the app's copies of Kotlin, coroutines, AndroidX and Compose: keep them whole.
-keep class kotlin.** { *; }
-keep class kotlinx.** { *; }
-keep class androidx.** { *; }
-keep class org.junit.** { *; }
-dontwarn org.junit.**
