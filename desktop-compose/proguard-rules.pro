# Kasane Desktop ProGuard rules

-keep public class cord.kasane.desktop.MainKt {
    public static void main(java.lang.String[]);
}

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keep,includedescriptorclasses class cord.kasane.**$$serializer { *; }
-keepclassmembers class cord.kasane.** {
    *** Companion;
}
-keepclasseswithmembers class cord.kasane.** {
    public static kotlinx.serialization.KSerializer serializer(...);
}

# Compose / Skiko / AWT / Swing reflection
-keep class org.jetbrains.skiko.** { *; }
-keep class org.jetbrains.skia.** { *; }
-dontwarn org.jetbrains.skiko.**
-dontwarn org.jetbrains.skia.**

# JNA & D-Bus (MPRIS2, Secret Service, WebKitGTK helper)
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep class * implements com.sun.jna.Callback { *; }
-keep class org.freedesktop.dbus.** { *; }
-dontwarn com.sun.jna.**
-dontwarn org.freedesktop.dbus.**

# ONNX Runtime JNI
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# jMDNS & OkHttp (OkHttp includes AndroidPlatform classes unused on Desktop JVM)
-keep class javax.jmdns.** { *; }
-dontwarn android.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn java.lang.management.**
