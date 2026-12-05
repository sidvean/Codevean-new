# ==============================================================================
# Codevean R8 / ProGuard Hardening Rules
# Preserves serialization, Room DAOs, Sora Editor, OkHttp, Firebase Auth, and
# Android Credential Manager while stripping verbose debug logs in release APKs.
# ==============================================================================

# Preserve line numbers for crash diagnostics while obfuscating source file names
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,AnnotationDefault

# Respect @androidx.annotation.Keep annotations
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# ------------------------------------------------------------------------------
# 1. kotlinx.serialization (Gemini SSE DTOs, GitHub REST DTOs, Navigation)
# ------------------------------------------------------------------------------
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.example.core.data.remote.**$$serializer { *; }
-keepclassmembers class com.example.core.data.remote.** {
    *** Companion;
}
-keepclasseswithmembers class com.example.core.data.remote.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keep class <1>$$serializer { *; }
-keepclassmembers class * extends kotlinx.serialization.internal.GeneratedSerializer {
    *;
}
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

# ------------------------------------------------------------------------------
# 2. Room Database (@Entity, @Dao, generated _Impl classes)
# ------------------------------------------------------------------------------
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-keep class **.*_Impl { *; }
-keep class com.example.core.data.local.** { *; }
-dontwarn androidx.room.paging.**

# ------------------------------------------------------------------------------
# 3. Sora Editor (io.github.rosemoe.sora.** & JNI/native methods)
# ------------------------------------------------------------------------------
-keep class io.github.rosemoe.sora.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-dontwarn io.github.rosemoe.sora.**
-dontwarn org.joni.**
-dontwarn org.jcodings.**

# ------------------------------------------------------------------------------
# 4. OkHttp / OkHttp-SSE / Okio / TLS Providers
# ------------------------------------------------------------------------------
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-keep class okio.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ------------------------------------------------------------------------------
# 5. Firebase Auth & Android Credential Manager (Google Sign-In / GitHub OAuth)
# ------------------------------------------------------------------------------
-keep class com.google.firebase.** { *; }
-keep class com.google.android.gms.auth.** { *; }
-keep class com.google.android.recaptcha.** { *; }
-keep class androidx.browser.customtabs.** { *; }
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn com.google.firebase.**
-dontwarn com.google.android.recaptcha.**
-dontwarn androidx.browser.customtabs.**
-dontwarn androidx.credentials.**
-dontwarn com.google.android.libraries.identity.googleid.**

# ------------------------------------------------------------------------------
# 6. Strip verbose debug logging (Log.d / Log.v) in minified release builds
# ------------------------------------------------------------------------------
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
}
