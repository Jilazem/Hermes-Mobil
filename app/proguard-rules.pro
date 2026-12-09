# kotlinx.serialization — tüm Hermes paketlerindeki @Serializable serializer'ları korunur
-keepattributes *Annotation*, InnerClasses, Signature, JavascriptInterface
-dontnote kotlinx.serialization.**
-keepclassmembers class com.hermes.mobile.** {
    *** Companion;
}
-keepclasseswithmembers class com.hermes.mobile.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# WebView JS köprüsü (ArenaSceneView @JavascriptInterface)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# JNI & Reflection köprüleri (sherpa-onnx, onnxruntime, ShizukuBridge.getDeclaredMethod)
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class ai.onnxruntime.** { *; }
-keep class rikka.shizuku.** { *; }

# OkHttp, Room & Coil 3
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.**
-dontwarn coil3.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**

# Google Tink AEAD (SecretStore v9)
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**
