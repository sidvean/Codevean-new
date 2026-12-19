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
# 1. kotlinx.serialization (Gemini SSE DTOs, GitHub REST DTOs, Checkpoints, Baselines, Trace, OTA, Jobs)
# ------------------------------------------------------------------------------
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.sidvean.codevean.** { *; }
-keep,includedescriptorclasses class com.sidvean.codevean.**$$serializer { *; }
-keep class com.sidvean.codevean.**$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.sidvean.codevean.core.data.remote.** { *; }
-keep class com.sidvean.codevean.core.data.remote.GitHubPagesInfo { *; }
-keep class com.sidvean.codevean.core.data.remote.GitHubPagesInfo$* { *; }
-keep class com.sidvean.codevean.core.data.social.** { *; }
-keep class com.sidvean.codevean.feature.social.*Dto { *; }
-keep class com.sidvean.codevean.feature.social.*Dto$* { *; }
-dontwarn com.google.zxing.**
-keep class com.sidvean.codevean.core.data.runtime.*Dto { *; }
-keep class com.sidvean.codevean.core.data.runtime.*Dto$* { *; }
-keep class com.sidvean.codevean.core.data.runtime.BackgroundJobRecord { *; }
-keep class com.sidvean.codevean.core.data.runtime.BackgroundJobRecord$* { *; }
-keep class com.sidvean.codevean.core.data.runtime.AppUpdateManager$* { *; }
-keep class com.sidvean.codevean.core.data.workspace.BaselineSnapshotDto { *; }
-keep class com.sidvean.codevean.core.data.workspace.BaselineSnapshotDto$* { *; }
-keep class com.sidvean.codevean.core.data.workspace.CheckpointSnapshotPayload { *; }
-keep class com.sidvean.codevean.core.data.workspace.CheckpointSnapshotPayload$* { *; }
-keep class com.sidvean.codevean.core.data.workspace.CheckpointFileEntry { *; }
-keep class com.sidvean.codevean.core.data.workspace.CheckpointFileEntry$* { *; }
-keep class com.sidvean.codevean.core.data.memory.UserMemoryItem { *; }
-keep class com.sidvean.codevean.core.data.memory.UserMemoryItem$* { *; }
-keep class com.sidvean.codevean.core.data.memory.UserMemoryProfile { *; }
-keep class com.sidvean.codevean.core.data.memory.UserMemoryProfile$* { *; }
-keep class com.sidvean.codevean.feature.core.PersistedDiffLineDto { *; }
-keep class com.sidvean.codevean.feature.core.PersistedDiffLineDto$* { *; }
-keep class com.sidvean.codevean.feature.core.PersistedTraceStepDto { *; }
-keep class com.sidvean.codevean.feature.core.PersistedTraceStepDto$* { *; }
-keep class com.sidvean.codevean.feature.core.PersistedAttachmentDto { *; }
-keep class com.sidvean.codevean.feature.core.PersistedAttachmentDto$* { *; }
-keepclassmembers class com.sidvean.codevean.** {
    *** Companion;
}
-keepclasseswithmembers class com.sidvean.codevean.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keep class <1>$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepnames class <1>$Companion
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1>$* {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepnames class <1>$$serializer
-keepclassmembers class <1>$$serializer {
    static <1>$$serializer INSTANCE;
    kotlinx.serialization.KSerializer[] childSerializers();
    java.lang.Object deserialize(kotlinx.serialization.encoding.Decoder);
    void serialize(kotlinx.serialization.encoding.Encoder, java.lang.Object);
    kotlinx.serialization.descriptors.SerialDescriptor getDescriptor();
}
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
-keep class com.sidvean.codevean.core.data.local.** { *; }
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
# 4. OkHttp / OkHttp-SSE / Okio / TLS Providers (rely on bundled consumer rules)
# ------------------------------------------------------------------------------
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ------------------------------------------------------------------------------
# 5. Firebase Auth, Messaging, Credential Manager, WorkManager & IPC Providers
# ------------------------------------------------------------------------------
-keep class com.google.firebase.auth.** { *; }
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.sidvean.codevean.core.data.runtime.ServerHealthWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.sidvean.codevean.core.notifications.CodeveanMessagingService { *; }
-keep class com.sidvean.codevean.core.data.auth.SharedAuthContentProvider { *; }
-keep class com.sidvean.codevean.core.data.workspace.CodeveanDocumentsProvider { *; }

# ------------------------------------------------------------------------------
# 6. Strip verbose debug logging (Log.d / Log.v) in minified release builds
# ------------------------------------------------------------------------------
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
