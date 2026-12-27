package com.ttsaudiobook.app

import android.app.Application
import android.content.Context
import com.ttsaudiobook.app.data.BookRepository
import com.ttsaudiobook.app.data.UserPreferencesRepository
import com.ttsaudiobook.app.data.db.AppDatabase
import com.ttsaudiobook.app.playback.TtsPlaybackManager
import com.ttsaudiobook.app.tts.EdgeTtsClient
import com.ttsaudiobook.app.tts.TtsAudioCache
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 16
                maxRequestsPerHost = 8
            }
        )
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    val database: AppDatabase = AppDatabase.getInstance(appContext)
    val prefsRepository: UserPreferencesRepository = UserPreferencesRepository(appContext)
    val bookRepository: BookRepository = BookRepository(
        context = appContext,
        database = database,
        languageProvider = { prefsRepository.currentPreferences().appLanguage }
    )
    val edgeTtsClient: EdgeTtsClient = EdgeTtsClient(okHttpClient)
    val audioCache: TtsAudioCache = TtsAudioCache(appContext.cacheDir, edgeTtsClient)
    val playbackManager: TtsPlaybackManager = TtsPlaybackManager(
        context = appContext,
        bookRepository = bookRepository,
        audioCache = audioCache,
        prefsRepository = prefsRepository
    )

    init {
        audioCache.protectedFilePathsProvider = { playbackManager.activeQueuedFilePaths() }
    }
}

class TruyenAudioApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
