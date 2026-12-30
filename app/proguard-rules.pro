# Proguard rules for Kugou Concept Music App
-keep class com.concept.music.data.model.** { *; }
-keep class com.concept.music.data.recommendation.ArtistImplicitSignal { *; }
-keep class com.concept.music.data.recommendation.BetaBanditArm { *; }
-keep class com.concept.music.data.recommendation.FmPositiveRecord { *; }
-keep class com.concept.music.data.recommendation.PersistedTasteProfile { *; }
-keep class com.concept.music.data.recommendation.PersistedPreferenceRecord { *; }
-keep class com.concept.music.data.recommendation.SongTagMeta { *; }
-keep class com.concept.music.data.repository.LocalListen* { *; }
-keep class com.concept.music.data.repository.PersistedLocalMusicIndex { *; }
-keep class com.concept.music.data.repository.LocalOnlyPlaylistRecord { *; }
-keep class com.concept.music.data.repository.PersistedLocalPlaylistStore { *; }
-keep class com.concept.music.data.repository.RecognizedSongRecord { *; }
-keep class com.concept.music.service.DownloadTaskItem { *; }
-keep enum com.concept.music.service.DownloadTaskStatus { *; }
-keep class com.concept.music.service.CarBluetoothDeviceRecord { *; }
-keep enum com.concept.music.service.CarDeviceClassification { *; }
-keep class com.concept.music.service.PreCarEverydaySnapshot { *; }
-keep enum com.concept.music.service.CarCabinAcousticMode { *; }
-keep enum com.concept.music.service.CarInterludeStyle { *; }
-keep enum com.concept.music.service.CarConnectionSource { *; }
-keep enum com.concept.music.ui.theme.CarPerformanceMode { *; }
-keep class com.concept.music.data.kugou.SavedAccount { *; }
-keep class com.concept.music.data.kugou.KugouSession { *; }
-keep class com.concept.music.data.kugou.DeviceIdentity { *; }
-keep enum com.concept.music.data.kugou.LoginChannel { *; }
-keep enum com.concept.music.service.EffectPreset { *; }
-keep enum com.concept.music.service.ReverbMode { *; }
-keep enum com.concept.music.service.PeqFilterType { *; }
-keep class com.concept.music.service.OfficialSoundEffectItem { *; }
-keep enum com.concept.music.service.OfficialEffectSourceCategory { *; }
-keep enum com.concept.music.service.SoundEffectSourceType { *; }
-keep class com.concept.music.service.SavedCustomSoundEffect { *; }
-keep enum com.concept.music.service.AudioFocusMode { *; }
-keep enum com.concept.music.service.BluetoothDeviceCategory { *; }
-keep class com.concept.music.ui.viewmodel.SavedPlayQueue { *; }
-keep enum com.concept.music.ui.viewmodel.PlayMode { *; }
-keep enum com.concept.music.ui.viewmodel.CoverStyle { *; }
-keep enum com.concept.music.ui.viewmodel.PlayerBackgroundStyle { *; }
-keep enum com.concept.music.ui.viewmodel.LyricAlignment { *; }
-keep enum com.concept.music.ui.viewmodel.LyricHighlightTheme { *; }
-keepattributes Signature, *Annotation*, InnerClasses, EnclosingMethod
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken

# Keep Media3 FFmpeg audio extension renderer instantiated via reflection by DefaultRenderersFactory
-keep class androidx.media3.decoder.ffmpeg.** { *; }

# Keep user-space USB DAC JNI native bridge methods (loaded lazily on phone/tablet when USB DAC exclusive is active)
-keep class com.concept.music.service.usb.UsbDacNativeBridge {
    native <methods>;
}

# Keep Media3 1.3.1 legacy MediaSessionCompat bridge for session extras & initial RATING_HEART sync (native in Media3 1.4+)
-keepclassmembers class androidx.media3.session.MediaSession {
    android.support.v4.media.session.MediaSessionCompat getSessionCompat();
}
-keepclassmembers class android.support.v4.media.session.MediaSessionCompat {
    public void setExtras(android.os.Bundle);
    public void setRatingType(int);
}

# Keep Compose 1.6.x LocalLifecycleOwner accessor looked up via reflection by lifecycle-runtime-compose 2.8.x (b/336842920)
-keep class androidx.compose.ui.platform.AndroidCompositionLocals_androidKt {
    public static androidx.compose.runtime.ProvidableCompositionLocal getLocalLifecycleOwner();
}

# Strip debug/verbose/info logs in release builds to prevent leaking user IDs, tokens, or playback traces
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Strip Jetpack Compose tracing markers from precompiled Compose/Material3 AARs in release builds
-assumenosideeffects public class androidx.compose.runtime.ComposerKt {
    boolean isTraceInProgress() return false;
    void traceEventStart(int, int, int, java.lang.String);
    void traceEventStart(int, java.lang.String);
    void traceEventEnd();
}

# Strip Kotlin compiler runtime null-check parameter assertions & parameter-name string constants across app & Jetpack libraries
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    public static void checkNotNull(java.lang.Object);
    public static void checkNotNull(java.lang.Object, java.lang.String);
    public static void checkExpressionValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkNotNullExpressionValue(java.lang.Object, java.lang.String);
    public static void checkParameterIsNotNull(java.lang.Object, java.lang.String);
    public static void checkNotNullParameter(java.lang.Object, java.lang.String);
    public static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkFieldIsNotNull(java.lang.Object, java.lang.String);
}
