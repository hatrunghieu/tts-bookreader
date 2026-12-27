package com.ttsaudiobook.app.playback

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.ttsaudiobook.app.R
import com.ttsaudiobook.app.data.AppLanguage
import com.ttsaudiobook.app.data.BookRepository
import com.ttsaudiobook.app.data.UserPreferencesRepository
import com.ttsaudiobook.app.data.db.BookEntity
import com.ttsaudiobook.app.data.db.ChapterEntity
import com.ttsaudiobook.app.tts.EdgeTtsErrorCode
import com.ttsaudiobook.app.tts.EdgeTtsException
import com.ttsaudiobook.app.tts.EdgeTtsNoAudioException
import com.ttsaudiobook.app.tts.EdgeTtsTextUtils
import com.ttsaudiobook.app.tts.TtsAudioCache
import com.ttsaudiobook.app.ui.i18n.withAppLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * Coordinates gapless Edge TTS playback using an ExoPlayer playlist queue,
 * bounded parallel prefetching, rate-independent caching, and MediaController
 * session binding (never calling startForegroundService() from background).
 */
class TtsPlaybackManager(
    private val context: Context,
    private val bookRepository: BookRepository,
    private val audioCache: TtsAudioCache,
    private val prefsRepository: UserPreferencesRepository
) {
    companion object {
        private const val MAX_QUEUED_AHEAD = 8
        private const val PREFETCH_AHEAD_COUNT = 6
        private const val TARGET_HORIZON_SEC = 60.0
        private const val MAX_CONSECUTIVE_ERRORS = 5
        private const val TRIM_FRONT_THRESHOLD = 4
        private const val KEEP_PREVIOUS_ITEMS = 2
    }

    private data class QueueRef(
        val mediaId: String,
        val bookId: String,
        val chapterIndex: Int,
        val paragraphIndex: Int,
        val text: String,
        val chapterTitle: String,
        val totalParagraphsInChapter: Int,
        val filePath: String
    )

    private data class PendingStartRequest(
        val bookId: String,
        val chapterIndex: Int,
        val paragraphIndex: Int,
        val autoPlay: Boolean
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(TtsPlaybackState())
    val state: StateFlow<TtsPlaybackState> = _state.asStateFlow()

    private var player: Player? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private var currentBook: BookEntity? = null
    private var currentCoverArtworkBytes: ByteArray? = null
    private var chapters: List<ChapterEntity> = emptyList()
    private val chapterParagraphCache = mutableMapOf<Int, List<String>>()
    private val queuedRefs = ConcurrentHashMap<String, QueueRef>()

    private val sessionGeneration = AtomicLong(0L)
    private var feederJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var voiceRestartJob: Job? = null
    private val queueSignal = Channel<Unit>(Channel.CONFLATED)

    private var pendingStartRequest: PendingStartRequest? = null
    private var userWantsPlaying: Boolean = false
    private var prefsLoaded: Boolean = false
    private var feederTerminalError: String? = null
    private var activeVoice: String = "vi-VN-HoaiMyNeural"
    private var activeSpeed: Float = 1.0f
    private var activePitchHz: Int = 0
    private var activeLanguage: AppLanguage = AppLanguage.SYSTEM

    fun activeQueuedFilePaths(): Set<String> =
        queuedRefs.values.mapTo(HashSet()) { it.filePath }

    private fun localizedString(resId: Int, vararg args: Any): String {
        val ctx = context.withAppLanguage(activeLanguage)
        return if (args.isEmpty()) ctx.getString(resId) else ctx.getString(resId, *args)
    }

    private fun formatTtsError(e: Throwable): String {
        if (e is EdgeTtsException) {
            return when (e.errorCode) {
                EdgeTtsErrorCode.TIMEOUT -> localizedString(R.string.playback_error_timeout)
                EdgeTtsErrorCode.HTTP_ERROR -> {
                    val code = e.httpCode
                    if (code != null) localizedString(R.string.playback_error_http, code)
                    else localizedString(R.string.playback_error_edge_connect)
                }
                EdgeTtsErrorCode.CONNECTION_CLOSED -> {
                    val code = e.wsCloseCode
                    if (code != null) localizedString(R.string.playback_error_closed_early, code)
                    else localizedString(R.string.playback_error_edge_connect)
                }
                EdgeTtsErrorCode.EMPTY_RESPONSE,
                EdgeTtsErrorCode.CONNECTION_FAILED -> localizedString(R.string.playback_error_edge_connect)
            }
        }
        return e.message?.takeIf { it.isNotBlank() } ?: localizedString(R.string.playback_error_edge_connect)
    }

    // Isolated MediaPlayer for voice previews so book playback is never disturbed
    private var previewJob: Job? = null
    private var previewMediaPlayer: MediaPlayer? = null

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            handleMediaItemTransition(mediaItem)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val activePlayer = player ?: return
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    if (_state.value.hasActiveBook && !activePlayer.isPlaying) {
                        _state.update { it.copy(isBuffering = true) }
                    }
                }
                Player.STATE_READY -> {
                    _state.update {
                        it.copy(
                            isBuffering = false,
                            bufferedAheadCount = computeAheadCount(activePlayer)
                        )
                    }
                }
                Player.STATE_ENDED -> {
                    if (_state.value.hasActiveBook && userWantsPlaying) {
                        // Signal feeder; if more audio is coming, it will append & resume seamlessly.
                        queueSignal.trySend(Unit)
                        val hasMore = hasUpcomingCursorBeyondCurrent()
                        if (!hasMore) {
                            val terminalErr = feederTerminalError
                            feederTerminalError = null
                            if (_state.value.sleepAtEndOfChapter) {
                                cancelSleepTimer()
                            }
                            userWantsPlaying = false
                            _state.update {
                                it.copy(
                                    isPlaying = false,
                                    isBuffering = false,
                                    bufferedAheadCount = 0,
                                    errorMessage = terminalErr
                                )
                            }
                        } else {
                            _state.update { it.copy(isBuffering = true, bufferedAheadCount = 0) }
                        }
                    } else {
                        _state.update { it.copy(isPlaying = false, isBuffering = false) }
                    }
                }
                else -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update {
                it.copy(
                    isPlaying = isPlaying,
                    isBuffering = if (isPlaying) false else it.isBuffering
                )
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            userWantsPlaying = false
            feederJob?.cancel()
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = localizedString(
                        R.string.playback_error_audio,
                        error.localizedMessage ?: localizedString(R.string.playback_error_unknown)
                    )
                )
            }
        }
    }

    init {
        scope.launch {
            prefsRepository.preferencesFlow.collect { prefs ->
                val prevVoice = activeVoice
                val prevRate = activeSpeed
                val prevPitch = activePitchHz
                activeVoice = prefs.voiceShortName
                activeSpeed = prefs.speechRate
                activePitchHz = prefs.pitchHz
                activeLanguage = prefs.appLanguage

                _state.update {
                    it.copy(
                        voiceShortName = prefs.voiceShortName,
                        speechRate = prefs.speechRate,
                        pitchHz = prefs.pitchHz
                    )
                }

                // Speed & pitch apply INSTANTLY via ExoPlayer Sonic without re-synthesizing!
                if (prevRate != prefs.speechRate || prevPitch != prefs.pitchHz) {
                    applyPlaybackParameters(prefs.speechRate, prefs.pitchHz)
                }

                // Only re-synthesize when the actual voice model changes after initial prefs load
                val wasLoaded = prefsLoaded
                prefsLoaded = true
                if (wasLoaded && prevVoice != prefs.voiceShortName && _state.value.hasActiveBook) {
                    voiceRestartJob?.cancel()
                    voiceRestartJob = scope.launch {
                        delay(250L)
                        val st = _state.value
                        val bId = st.bookId ?: return@launch
                        startPlayback(bId, st.chapterIndex, st.paragraphIndex, autoPlay = userWantsPlaying)
                    }
                }
            }
        }
    }

    fun attachPlayer(exoPlayer: Player) {
        if (player === exoPlayer) return
        player?.removeListener(playerListener)
        player = exoPlayer
        exoPlayer.addListener(playerListener)
        applyPlaybackParameters(activeSpeed, activePitchHz)
        pendingStartRequest?.let { req ->
            pendingStartRequest = null
            startPlayback(req.bookId, req.chapterIndex, req.paragraphIndex, autoPlay = req.autoPlay)
        }
    }

    fun detachPlayer(exoPlayer: Player) {
        if (player === exoPlayer) {
            exoPlayer.removeListener(playerListener)
            player = null
            releaseMediaController()
        }
    }

    /**
     * Connects to TtsPlaybackService via Media3 MediaController (safe on Android 8–15,
     * never throws ForegroundServiceDidNotStartInTimeException).
     */
    private fun ensureServiceBound() {
        if (controllerFuture != null) return
        try {
            val token = SessionToken(context, ComponentName(context, TtsPlaybackService::class.java))
            var thisFuture: ListenableFuture<MediaController>? = null
            val future = MediaController.Builder(context, token)
                .setListener(object : MediaController.Listener {
                    override fun onDisconnected(controller: MediaController) {
                        if (mediaController === controller) {
                            mediaController = null
                        }
                        if (controllerFuture === thisFuture) {
                            controllerFuture = null
                        }
                    }
                })
                .buildAsync()
            thisFuture = future
            controllerFuture = future
            future.addListener(
                {
                    try {
                        val obtained = future.get()
                        if (controllerFuture === future) {
                            mediaController = obtained
                        } else {
                            obtained.release()
                        }
                    } catch (_: Exception) {
                        if (controllerFuture === future) {
                            controllerFuture = null
                        }
                    }
                },
                ContextCompat.getMainExecutor(context)
            )
        } catch (_: Exception) {
            controllerFuture = null
        }
    }

    private fun releaseMediaController() {
        try {
            controllerFuture?.let { MediaController.releaseFuture(it) }
        } catch (_: Exception) {
            // ignore
        }
        controllerFuture = null
        mediaController = null
    }

    private fun applyPlaybackParameters(speed: Float, pitchHz: Int) {
        val activePlayer = player ?: return
        val safeSpeed = speed.coerceIn(0.5f, 2.0f)
        val safePitch = (1.0f + pitchHz * 0.01f).coerceIn(0.75f, 1.25f)
        try {
            activePlayer.playbackParameters = PlaybackParameters(safeSpeed, safePitch)
        } catch (_: Exception) {
            // ignore if player released
        }
    }

    fun startPlayback(
        bookId: String,
        chapterIndex: Int,
        paragraphIndex: Int,
        autoPlay: Boolean = true
    ) {
        stopPreview()
        userWantsPlaying = autoPlay
        ensureServiceBound()

        if (player == null) {
            pendingStartRequest = PendingStartRequest(bookId, chapterIndex, paragraphIndex, autoPlay)
            _state.update {
                it.copy(
                    bookId = bookId,
                    chapterIndex = chapterIndex,
                    paragraphIndex = paragraphIndex,
                    isBuffering = true,
                    errorMessage = null
                )
            }
            return
        }

        val gen = sessionGeneration.incrementAndGet()
        feederJob?.cancel()
        queuedRefs.clear()
        queueSignal.tryReceive() // clear stale signal

        feederJob = scope.launch {
            _state.update { it.copy(isBuffering = true, errorMessage = null, bufferedAheadCount = 0) }
            val loaded = ensureBookLoaded(bookId)
            if (!loaded || gen != sessionGeneration.get()) {
                if (gen == sessionGeneration.get()) {
                    _state.update {
                        it.copy(
                            isBuffering = false,
                            isPlaying = false,
                            errorMessage = localizedString(R.string.playback_error_book_not_found)
                        )
                    }
                }
                return@launch
            }

            val safeCh = chapterIndex.coerceIn(0, chapters.lastIndex)
            val chParas = loadChapterParagraphsCached(safeCh)
            val safePara = paragraphIndex.coerceIn(0, (chParas.size - 1).coerceAtLeast(0))

            _state.update {
                it.copy(
                    bookId = currentBook?.id,
                    bookTitle = currentBook?.title.orEmpty(),
                    coverPath = currentBook?.coverPath,
                    chapterIndex = safeCh,
                    chapterTitle = chapters.getOrNull(safeCh)?.title.orEmpty(),
                    totalChapters = chapters.size,
                    paragraphIndex = safePara,
                    totalParagraphs = chParas.size,
                    isBuffering = true,
                    errorMessage = null
                )
            }

            launch(Dispatchers.IO) {
                bookRepository.updateReadingProgress(bookId, safeCh, safePara)
            }

            runQueueFeeder(gen, bookId, safeCh, safePara, autoPlay)
        }
    }

    private var cursorChapter: Int = 0
    private var cursorParagraph: Int = 0
    private var cursorExhausted: Boolean = false

    private fun hasUpcomingCursorBeyondCurrent(): Boolean =
        !cursorExhausted && feederJob?.isActive == true

    private suspend fun runQueueFeeder(
        gen: Long,
        bookId: String,
        startChapter: Int,
        startParagraph: Int,
        autoPlayFirst: Boolean
    ) {
        if (!prefsLoaded) {
            val prefs = prefsRepository.currentPreferences()
            activeVoice = prefs.voiceShortName
            activeSpeed = prefs.speechRate
            activePitchHz = prefs.pitchHz
            activeLanguage = prefs.appLanguage
            prefsLoaded = true
        }
        val voice = activeVoice
        cursorChapter = startChapter
        cursorParagraph = startParagraph
        cursorExhausted = false
        feederTerminalError = null

        var firstItemLoaded = false
        var consecutiveErrors = 0

        try {
            while (gen == sessionGeneration.get()) {
                val activePlayer = player ?: return

                // Wait while ExoPlayer already has enough upcoming items queued
                if (firstItemLoaded && computeAheadCount(activePlayer) >= MAX_QUEUED_AHEAD) {
                    queueSignal.receive()
                    continue
                }

                // Advance to the next speakable paragraph across chapters
                val nextRef = nextSpeakableRef(bookId)
                if (nextRef == null) {
                    cursorExhausted = true
                    if (!firstItemLoaded && gen == sessionGeneration.get()) {
                        _state.update {
                            it.copy(
                                isBuffering = false,
                                isPlaying = false,
                                errorMessage = localizedString(R.string.playback_error_no_readable_text)
                            )
                        }
                    }
                    return
                }

                // Fire bounded parallel prefetch for upcoming horizon (rate/pitch pinned to neutral)
                scheduleParallelPrefetch(bookId, cursorChapter, cursorParagraph, voice)

                try {
                    // Synthesize at neutral rate/pitch so cache survives speed/pitch tweaks
                    val mp3File = audioCache.getOrSynthesize(
                        text = nextRef.text,
                        voice = voice,
                        rate = "+0%",
                        pitch = "+0Hz"
                    )
                    if (gen != sessionGeneration.get()) return
                    consecutiveErrors = 0

                    val resolvedRef = nextRef.copy(filePath = mp3File.absolutePath)
                    val mediaItem = buildMediaItem(resolvedRef, mp3File)
                    queuedRefs[resolvedRef.mediaId] = resolvedRef

                    val p = player ?: return
                    if (!firstItemLoaded) {
                        firstItemLoaded = true
                        p.setMediaItem(mediaItem)
                        applyPlaybackParameters(activeSpeed, activePitchHz)
                        p.prepare()
                        p.playWhenReady = autoPlayFirst
                        _state.update {
                            it.copy(
                                bookId = resolvedRef.bookId,
                                chapterIndex = resolvedRef.chapterIndex,
                                chapterTitle = resolvedRef.chapterTitle,
                                paragraphIndex = resolvedRef.paragraphIndex,
                                totalParagraphs = resolvedRef.totalParagraphsInChapter,
                                isBuffering = false,
                                errorMessage = null,
                                bufferedAheadCount = 0
                            )
                        }
                    } else {
                        p.addMediaItem(mediaItem)
                        // If playback had briefly drained due to slow network, resume immediately
                        if (p.playbackState == Player.STATE_ENDED && userWantsPlaying) {
                            val lastIdx = (p.mediaItemCount - 1).coerceAtLeast(0)
                            p.seekTo(lastIdx, 0L)
                            p.prepare()
                            p.play()
                        }
                        _state.update {
                            it.copy(
                                bufferedAheadCount = computeAheadCount(p),
                                errorMessage = null
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: EdgeTtsNoAudioException) {
                    // Unpronounceable paragraph: skip cleanly
                    consecutiveErrors++
                    if (consecutiveErrors > MAX_CONSECUTIVE_ERRORS) {
                        val err = localizedString(R.string.playback_error_consecutive)
                        if (!firstItemLoaded) {
                            _state.update {
                                it.copy(
                                    isBuffering = false,
                                    isPlaying = false,
                                    errorMessage = err
                                )
                            }
                        } else {
                            feederTerminalError = err
                        }
                        return
                    }
                } catch (e: Exception) {
                    consecutiveErrors++
                    if (gen != sessionGeneration.get()) return
                    val p = player
                    val hasBufferPlaying = firstItemLoaded && p != null && (p.isPlaying || computeAheadCount(p) > 0)
                    if (hasBufferPlaying && consecutiveErrors <= MAX_CONSECUTIVE_ERRORS) {
                        // Stay silent and retry quietly while current buffer keeps playing
                        delay(1500L)
                        // Rewind cursor by 1 paragraph to retry this same paragraph
                        rewindCursorTo(nextRef.chapterIndex, nextRef.paragraphIndex)
                        continue
                    } else {
                        val err = formatTtsError(e)
                        if (firstItemLoaded && p != null && computeAheadCount(p) > 0) {
                            feederTerminalError = err
                        } else {
                            userWantsPlaying = false
                            _state.update {
                                it.copy(
                                    isBuffering = false,
                                    isPlaying = false,
                                    errorMessage = err
                                )
                            }
                        }
                        return
                    }
                }
            }
        } finally {
            if (gen == sessionGeneration.get()) {
                cursorExhausted = true
            }
        }
    }

    private suspend fun nextSpeakableRef(bookId: String): QueueRef? {
        while (cursorChapter < chapters.size) {
            val paras = loadChapterParagraphsCached(cursorChapter)
            while (cursorParagraph < paras.size) {
                val pIdx = cursorParagraph
                val text = paras[pIdx]
                cursorParagraph++
                if (EdgeTtsTextUtils.isSpeakable(text)) {
                    val chTitle = chapters.getOrNull(cursorChapter)?.title.orEmpty()
                    return QueueRef(
                        mediaId = "$bookId|$cursorChapter|$pIdx",
                        bookId = bookId,
                        chapterIndex = cursorChapter,
                        paragraphIndex = pIdx,
                        text = text,
                        chapterTitle = chTitle,
                        totalParagraphsInChapter = paras.size,
                        filePath = ""
                    )
                }
            }
            cursorChapter++
            cursorParagraph = 0
        }
        return null
    }

    private fun rewindCursorTo(chapterIdx: Int, paragraphIdx: Int) {
        cursorChapter = chapterIdx
        cursorParagraph = paragraphIdx
        cursorExhausted = false
    }

    private suspend fun scheduleParallelPrefetch(
        bookId: String,
        fromChapter: Int,
        fromParagraph: Int,
        voice: String
    ) {
        var ch = fromChapter
        var p = fromParagraph
        var count = 0
        var estSeconds = 0.0
        while (ch < chapters.size && count < PREFETCH_AHEAD_COUNT && estSeconds < TARGET_HORIZON_SEC) {
            val paras = loadChapterParagraphsCached(ch)
            while (p < paras.size && count < PREFETCH_AHEAD_COUNT && estSeconds < TARGET_HORIZON_SEC) {
                val text = paras[p]
                p++
                if (EdgeTtsTextUtils.isSpeakable(text)) {
                    audioCache.prefetch(text, voice, rate = "+0%", pitch = "+0Hz")
                    estSeconds += EdgeTtsTextUtils.estimateDurationSeconds(text)
                    count++
                }
            }
            ch++
            p = 0
        }
        // Unused param guard
        if (bookId.isEmpty()) return
    }

    private fun handleMediaItemTransition(mediaItem: MediaItem?) {
        val id = mediaItem?.mediaId ?: return
        val ref = queuedRefs[id] ?: return
        val activePlayer = player ?: return
        val prevState = _state.value

        // Enforce "stop at end of chapter" sleep timer on exact audible boundary
        if (prevState.sleepAtEndOfChapter &&
            prevState.hasActiveBook &&
            ref.chapterIndex > prevState.chapterIndex
        ) {
            cancelSleepTimer()
            userWantsPlaying = false
            activePlayer.pause()
        }

        _state.update {
            it.copy(
                bookId = ref.bookId,
                chapterIndex = ref.chapterIndex,
                chapterTitle = ref.chapterTitle,
                totalChapters = chapters.size,
                paragraphIndex = ref.paragraphIndex,
                totalParagraphs = ref.totalParagraphsInChapter,
                isBuffering = false,
                errorMessage = null,
                bufferedAheadCount = computeAheadCount(activePlayer)
            )
        }

        scope.launch(Dispatchers.IO) {
            bookRepository.updateReadingProgress(ref.bookId, ref.chapterIndex, ref.paragraphIndex)
        }

        // Trim already-played items from front of playlist to keep memory bounded
        val currentIdx = activePlayer.currentMediaItemIndex
        if (currentIdx > TRIM_FRONT_THRESHOLD) {
            val removeCount = currentIdx - KEEP_PREVIOUS_ITEMS
            if (removeCount > 0) {
                for (i in 0 until removeCount) {
                    val removedId = activePlayer.getMediaItemAt(i).mediaId
                    queuedRefs.remove(removedId)
                }
                activePlayer.removeMediaItems(0, removeCount)
            }
        }

        // Wake feeder to top up lookahead window
        queueSignal.trySend(Unit)
    }

    private fun computeAheadCount(p: Player): Int {
        val count = p.mediaItemCount
        val idx = p.currentMediaItemIndex
        if (count == 0 || idx < 0) return 0
        return max(0, count - idx - 1)
    }

    private fun buildMediaItem(ref: QueueRef, mp3File: File): MediaItem {
        val book = currentBook
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(ref.chapterTitle.ifBlank { book?.title ?: localizedString(R.string.app_name) })
            .setArtist(book?.title ?: localizedString(R.string.app_name))
            .setSubtitle(
                localizedString(
                    R.string.playback_subtitle_paragraph,
                    ref.paragraphIndex + 1,
                    ref.totalParagraphsInChapter
                )
            )
        currentCoverArtworkBytes?.let { bytes ->
            metadataBuilder.setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        }
        return MediaItem.Builder()
            .setUri(Uri.fromFile(mp3File))
            .setMediaId(ref.mediaId)
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    private suspend fun ensureBookLoaded(bookId: String): Boolean {
        if (currentBook?.id == bookId && chapters.isNotEmpty()) return true
        val book = bookRepository.getBook(bookId) ?: return false
        val chs = bookRepository.getChapters(bookId)
        if (chs.isEmpty()) return false
        currentBook = book
        chapters = chs
        chapterParagraphCache.clear()
        currentCoverArtworkBytes = loadCoverArtworkBytes(book.coverPath)
        return true
    }

    private suspend fun loadChapterParagraphsCached(chapterIndex: Int): List<String> {
        chapterParagraphCache[chapterIndex]?.let { return it }
        val ch = chapters.getOrNull(chapterIndex) ?: return emptyList()
        val paras = bookRepository.loadChapterParagraphs(ch)
        if (chapterParagraphCache.size > 6) {
            chapterParagraphCache.keys.firstOrNull { it != chapterIndex }?.let {
                chapterParagraphCache.remove(it)
            }
        }
        chapterParagraphCache[chapterIndex] = paras
        return paras
    }

    private suspend fun loadCoverArtworkBytes(coverPath: String?): ByteArray? =
        withContext(Dispatchers.IO) {
            if (coverPath.isNullOrBlank()) return@withContext null
            try {
                val file = File(coverPath)
                if (!file.exists()) return@withContext null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sampleSize = 1
                val maxDim = 300
                while (bounds.outWidth / sampleSize > maxDim || bounds.outHeight / sampleSize > maxDim) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return@withContext null
                val baos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 80, baos)
                bmp.recycle()
                baos.toByteArray()
            } catch (_: Exception) {
                null
            }
        }

    fun togglePlayPause() {
        val activePlayer = player
        val st = _state.value
        if (!st.hasActiveBook) return
        if (activePlayer == null) {
            startPlayback(st.bookId!!, st.chapterIndex, st.paragraphIndex, autoPlay = true)
            return
        }
        if (st.errorMessage != null) {
            startPlayback(st.bookId!!, st.chapterIndex, st.paragraphIndex, autoPlay = true)
            return
        }
        if (activePlayer.isPlaying) {
            userWantsPlaying = false
            activePlayer.pause()
        } else {
            userWantsPlaying = true
            if (activePlayer.mediaItemCount == 0 ||
                activePlayer.playbackState == Player.STATE_IDLE ||
                activePlayer.playbackState == Player.STATE_ENDED
            ) {
                startPlayback(st.bookId!!, st.chapterIndex, st.paragraphIndex, autoPlay = true)
            } else {
                activePlayer.play()
            }
        }
    }

    fun nextParagraph() {
        val activePlayer = player
        val st = _state.value
        val bookId = st.bookId ?: return
        if (activePlayer != null && activePlayer.hasNextMediaItem()) {
            userWantsPlaying = true
            activePlayer.seekToNextMediaItem()
            if (!activePlayer.isPlaying) activePlayer.play()
            return
        }
        val chParas = chapterParagraphCache[st.chapterIndex].orEmpty()
        if (st.paragraphIndex + 1 < chParas.size) {
            startPlayback(bookId, st.chapterIndex, st.paragraphIndex + 1, autoPlay = true)
        } else if (st.chapterIndex + 1 < chapters.size) {
            startPlayback(bookId, st.chapterIndex + 1, 0, autoPlay = true)
        }
    }

    fun previousParagraph() {
        val activePlayer = player
        val st = _state.value
        val bookId = st.bookId ?: return
        if (activePlayer != null && activePlayer.hasPreviousMediaItem()) {
            userWantsPlaying = true
            activePlayer.seekToPreviousMediaItem()
            if (!activePlayer.isPlaying) activePlayer.play()
            return
        }
        if (st.paragraphIndex > 0) {
            startPlayback(bookId, st.chapterIndex, st.paragraphIndex - 1, autoPlay = true)
        } else if (st.chapterIndex > 0) {
            scope.launch {
                val prevCh = chapters.getOrNull(st.chapterIndex - 1) ?: return@launch
                val lastPara = (prevCh.paragraphCount - 1).coerceAtLeast(0)
                startPlayback(bookId, st.chapterIndex - 1, lastPara, autoPlay = true)
            }
        }
    }

    fun nextChapter() {
        val st = _state.value
        val bookId = st.bookId ?: return
        if (st.chapterIndex + 1 < chapters.size) {
            startPlayback(bookId, st.chapterIndex + 1, 0, autoPlay = true)
        }
    }

    fun previousChapter() {
        val st = _state.value
        val bookId = st.bookId ?: return
        if (st.chapterIndex > 0) {
            startPlayback(bookId, st.chapterIndex - 1, 0, autoPlay = true)
        }
    }

    fun retry() {
        val st = _state.value
        if (st.hasActiveBook) {
            startPlayback(st.bookId!!, st.chapterIndex, st.paragraphIndex, autoPlay = true)
        }
    }

    fun stop() {
        sessionGeneration.incrementAndGet()
        feederJob?.cancel()
        voiceRestartJob?.cancel()
        stopPreview()
        cancelSleepTimer()
        userWantsPlaying = false
        queuedRefs.clear()
        chapterParagraphCache.clear()
        currentCoverArtworkBytes = null
        currentBook = null
        chapters = emptyList()
        player?.stop()
        player?.clearMediaItems()
        releaseMediaController()
        _state.value = TtsPlaybackState(
            voiceShortName = activeVoice,
            speechRate = activeSpeed,
            pitchHz = activePitchHz
        )
    }

    /**
     * @param minutes null = off, 0 = stop at end of chapter, >0 = stop after N minutes
     */
    fun setSleepTimer(minutes: Int?) {
        sleepTimerJob?.cancel()
        when {
            minutes == null -> _state.update {
                it.copy(
                    sleepTimerRemainingMs = null,
                    sleepAtEndOfChapter = false,
                    sleepTimerSelectedMinutes = null
                )
            }
            minutes == 0 -> _state.update {
                it.copy(
                    sleepTimerRemainingMs = null,
                    sleepAtEndOfChapter = true,
                    sleepTimerSelectedMinutes = 0
                )
            }
            else -> {
                val endTime = System.currentTimeMillis() + minutes * 60_000L
                _state.update {
                    it.copy(
                        sleepTimerRemainingMs = minutes * 60_000L,
                        sleepAtEndOfChapter = false,
                        sleepTimerSelectedMinutes = minutes
                    )
                }
                sleepTimerJob = scope.launch {
                    while (true) {
                        val remaining = endTime - System.currentTimeMillis()
                        if (remaining <= 0L) {
                            userWantsPlaying = false
                            player?.pause()
                            _state.update {
                                it.copy(
                                    sleepTimerRemainingMs = null,
                                    sleepAtEndOfChapter = false,
                                    sleepTimerSelectedMinutes = null,
                                    isPlaying = false
                                )
                            }
                            break
                        }
                        _state.update { it.copy(sleepTimerRemainingMs = remaining) }
                        delay(1000L)
                    }
                }
            }
        }
    }

    private fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        _state.update {
            it.copy(
                sleepTimerRemainingMs = null,
                sleepAtEndOfChapter = false,
                sleepTimerSelectedMinutes = null
            )
        }
    }

    /**
     * Isolated voice preview using a dedicated short-lived MediaPlayer so
     * audiobook playback queue and service state are never affected.
     */
    fun previewVoice(voiceShortName: String, onError: (String) -> Unit = {}) {
        stopPreview()
        if (player?.isPlaying == true) {
            userWantsPlaying = false
            player?.pause()
        }
        previewJob = scope.launch {
            var preparedPlayer: MediaPlayer? = null
            try {
                val sample = if (voiceShortName.startsWith("vi", ignoreCase = true)) {
                    "Xin chào, đây là giọng đọc thử của ứng dụng TTS BookReader."
                } else {
                    "Hello, this is a voice preview from TTS BookReader."
                }
                val file = audioCache.getOrSynthesize(
                    text = sample,
                    voice = voiceShortName,
                    rate = "+0%",
                    pitch = "+0Hz"
                )
                val mp = withContext(Dispatchers.IO) {
                    val created = MediaPlayer()
                    try {
                        created.setDataSource(file.absolutePath)
                        created.prepare()
                        preparedPlayer = created
                        created
                    } catch (t: Throwable) {
                        try {
                            created.release()
                        } catch (_: Exception) {
                            // ignore
                        }
                        throw t
                    }
                }
                mp.setOnCompletionListener { releasePreviewPlayer() }
                mp.setOnErrorListener { _, _, _ ->
                    releasePreviewPlayer()
                    true
                }
                previewMediaPlayer = mp
                mp.start()
            } catch (e: CancellationException) {
                if (preparedPlayer != null && previewMediaPlayer !== preparedPlayer) {
                    try {
                        preparedPlayer.release()
                    } catch (_: Exception) {
                        // ignore
                    }
                }
                throw e
            } catch (e: Exception) {
                if (preparedPlayer != null && previewMediaPlayer !== preparedPlayer) {
                    try {
                        preparedPlayer.release()
                    } catch (_: Exception) {
                        // ignore
                    }
                }
                val msg = if (e is EdgeTtsException) formatTtsError(e)
                else e.message?.takeIf { it.isNotBlank() } ?: localizedString(R.string.playback_error_preview)
                onError(msg)
            }
        }
    }

    private fun stopPreview() {
        previewJob?.cancel()
        previewJob = null
        releasePreviewPlayer()
    }

    private fun releasePreviewPlayer() {
        try {
            previewMediaPlayer?.stop()
        } catch (_: Exception) {
            // ignore
        }
        try {
            previewMediaPlayer?.release()
        } catch (_: Exception) {
            // ignore
        }
        previewMediaPlayer = null
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }
}
