# R8 for release (Play's "DEX code optimization" check). Names are obfuscated; what must keep its name is below.

# kotlinx.serialization: the library ships its own rules; keep the generated serializers of our @Serializable classes.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keepclassmembers @kotlinx.serialization.Serializable class app.pistio.** {
    *** Companion;
    *** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class app.pistio.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.pistio.**$$serializer { *; }
-keepclassmembers class app.pistio.** {
    *** Companion;
}

# Enums read by name (valueOf) from stored JSON and settings.
-keepclassmembers enum app.pistio.** { *; }

# Android entry points (activities, services, receivers, workers) are kept by AAPT's manifest rules; workers too:
-keep class * extends androidx.work.ListenableWorker { <init>(...); }

# osmdroid reads tile sources and its config reflectively.
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**

# Credential Manager / Google ID token (their consumer rules cover most; keep the providers they load by name).
-keep class androidx.credentials.playservices.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }

# Firebase messaging ships consumer rules.
-dontwarn org.slf4j.**
-dontwarn javax.annotation.**

# Crash reports read stack traces: keep line numbers (the mapping file is uploaded with each Play build).
-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile

# The voice's engine: its C++ side finds these classes by name.
-keep class ai.onnxruntime.** { *; }
