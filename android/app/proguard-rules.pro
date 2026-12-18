# Kasane Android R8 / ProGuard rules

-keep class cord.kasane.music.BuildConfig { *; }

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.SerializationKt
-keep,includedescriptorclasses class cord.kasane.**$$serializer { *; }
-keepclassmembers class cord.kasane.** {
    *** Companion;
}
-keepclasseswithmembers class cord.kasane.** {
    public static kotlinx.serialization.KSerializer serializer(...);
}

# Room
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }

# ONNX Runtime JNI
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# WebView JS bridge
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Optional JVM providers referenced by OkHttp / Coroutines / JmDNS not shipped on Android
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn java.lang.invoke.StringConcatFactory
-dontwarn javax.naming.**
