# Fokk Browser Proguard / R8 Rules
-renamesourcefileattribute Fokk
-keepattributes LineNumberTable,*Annotation*

# Keep DNS, Data Models & Services
-keep class com.adshield.app.model.** { *; }
-keep class com.adshield.app.service.** { *; }

# Keep WebKit JavascriptInterface classes & methods
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface

# Keep Brave adblock-rust JNI classes and native bindings
-keep class org.mlm.adblock.** { *; }
-keepclassmembers class org.mlm.adblock.** { *; }
-dontwarn org.mlm.adblock.**

# Keep Google Play Services Code Scanner & AndroidX
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.android.gms.**
-dontwarn androidx.webkit.**
-dontwarn androidx.biometric.**
-dontwarn org.slf4j.**
-dontwarn javax.annotation.**

# OkHttp, Coil, Markwon & DiffUtils
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn coil.**
-keep class io.noties.markwon.** { *; }
-dontwarn io.noties.markwon.**
-dontwarn org.commonmark.**
-dontwarn com.github.difflib.**

# ML Kit GenAI (AICore / Gemini Nano)
-keep class com.google.mlkit.genai.** { *; }
-dontwarn com.google.mlkit.genai.**
-keepattributes Signature, RuntimeVisibleAnnotations, AnnotationDefault
