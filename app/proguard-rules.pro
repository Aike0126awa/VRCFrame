# Preserve annotations & line numbers for crash diagnostics
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# App entrypoints, Services, TileService, and data models
-keep class com.vrcframe.app.VrcFrameApp { *; }
-keep class com.vrcframe.app.ui.MainActivity { *; }
-keep class com.vrcframe.app.service.CameraMonitorService { *; }
-keep class com.vrcframe.app.service.WatermarkTileService { *; }
-keep class com.vrcframe.app.service.AutoWatermarkProgressNotifier { *; }
-keep class com.vrcframe.app.service.AutoWatermarkQueue { *; }
-keep class com.vrcframe.app.service.BatterySettingsHelper { *; }
-keep class com.vrcframe.app.service.MonitorOverlayBubble { *; }
-keep class com.vrcframe.app.data.model.** { *; }

# ViewModel & AndroidViewModel reflective constructors (R8 full mode)
-keep class * extends androidx.lifecycle.ViewModel {
    public <init>(...);
}
-keep class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
}

# AndroidX Startup, WorkManager & Room Database reflective constructors (fixes WorkDatabase_Impl.<init> crash)
-keep class * extends androidx.startup.Initializer {
    public <init>();
}
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# AndroidX ExifInterface
-keep class androidx.exifinterface.media.ExifInterface { *; }

# AndroidX Media3 (Transformer, Effect, ExoPlayer AssetLoader, OpenGL shaders)
-keep class androidx.media3.transformer.** { *; }
-keep class androidx.media3.effect.** { *; }
-keep class androidx.media3.common.** { *; }
-keep class androidx.media3.exoplayer.** { *; }
-keep class androidx.media3.extractor.** { *; }
-keep class androidx.media3.muxer.** { *; }
-dontwarn androidx.media3.**

# AndroidX DataStore Preferences
-keep class androidx.datastore.preferences.** { *; }
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}

# Kotlin Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
