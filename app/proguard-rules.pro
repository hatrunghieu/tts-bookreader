# ProGuard rules for TTS BookReader
-keepattributes *Annotation*
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# App models & Room
-keep class com.ttsaudiobook.app.tts.EdgeVoice { *; }
-keep class com.ttsaudiobook.app.playback.TtsPlaybackService { *; }
-keep class com.ttsaudiobook.app.data.db.AppDatabase { *; }
-keep @androidx.room.Entity class com.ttsaudiobook.app.data.db.** { *; }
-keep interface com.ttsaudiobook.app.data.db.*Dao { *; }
-keep class * extends androidx.room.RoomDatabase { *; }

# OkHttp / Okio optional platform dependencies
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Jsoup optional dependencies
-dontwarn org.jsoup.**
-dontwarn javax.annotation.**
