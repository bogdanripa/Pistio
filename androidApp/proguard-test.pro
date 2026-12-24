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
# The tests set mock locations through the app's copy of Play services' location client (setMockMode,
# setMockLocation): the app never calls those, so R8 drops them and the tests' fixes are silently lost.
-keep class com.google.android.gms.location.** { *; }
-keep class com.google.android.gms.tasks.** { *; }
# Shared code the tests call but the app doesn't (keeping all of app.pistio.core would hide what R8 does to it in release).
-keepclassmembers class app.pistio.core.routing.PaceBook$Companion { *** sample(...); }
-keep class app.pistio.core.conditions.Webcam { <init>(...); }
-keep class app.pistio.core.conditions.ResortConditions { <init>(...); }
-keepclassmembers class app.pistio.core.PistioCore { *** demoBoard(...); }
