package com.ttsaudiobook.app.playback

data class TtsPlaybackState(
    val bookId: String? = null,
    val bookTitle: String = "",
    val coverPath: String? = null,
    val chapterIndex: Int = 0,
    val chapterTitle: String = "",
    val totalChapters: Int = 0,
    val paragraphIndex: Int = 0,
    val totalParagraphs: Int = 0,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val errorMessage: String? = null,
    val bufferedAheadCount: Int = 0,
    val sleepTimerRemainingMs: Long? = null,
    val sleepAtEndOfChapter: Boolean = false,
    val sleepTimerSelectedMinutes: Int? = null,
    val voiceShortName: String = "vi-VN-HoaiMyNeural",
    val speechRate: Float = 1.0f,
    val pitchHz: Int = 0
) {
    val hasActiveBook: Boolean get() = bookId != null
}
