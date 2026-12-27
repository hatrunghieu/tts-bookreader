package com.ttsaudiobook.app

import com.ttsaudiobook.app.tts.EdgeTtsClient
import com.ttsaudiobook.app.tts.TtsAudioCache
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class TtsAudioCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun cacheKey_usesV3PrefixAndIsDeterministic() {
        val cache = TtsAudioCache(tempFolder.root, EdgeTtsClient(OkHttpClient()))
        val text = "Xin chào thế giới"
        val voice = "vi-VN-HoaiMyNeural"
        val key1 = cache.cacheKey(text, voice)
        val key2 = cache.cacheKey(text, voice, "+0%", "+0Hz")
        assertEquals(key1, key2)

        val v2Raw = "v2|$voice|+0%|+0Hz|$text"
        val v2Hash = MessageDigest.getInstance("SHA-256")
            .digest(v2Raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val v3Raw = "v3|$voice|+0%|+0Hz|$text"
        val v3Hash = MessageDigest.getInstance("SHA-256")
            .digest(v3Raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        assertEquals(v3Hash, key1)
        assertNotEquals(v2Hash, key1)
    }

    @Test
    fun clearCache_preservesProtectedAndTempFiles() = runTest {
        val cache = TtsAudioCache(tempFolder.root, EdgeTtsClient(OkHttpClient()))
        val cacheDir = File(tempFolder.root, "tts_cache").apply { mkdirs() }

        val protectedMp3 = File(cacheDir, "active.mp3").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val removableMp3 = File(cacheDir, "old.mp3").apply { writeBytes(byteArrayOf(5, 6, 7)) }
        val inProgressTmp = File(cacheDir, "partial.mp3.abcd1234.tmp").apply { writeBytes(byteArrayOf(8, 9)) }

        cache.protectedFilePathsProvider = { setOf(protectedMp3.absolutePath) }

        assertEquals(7L, cache.getCacheSizeBytes())

        cache.clearCache()

        assertTrue("Protected active MP3 should remain", protectedMp3.exists())
        assertTrue("In-progress .tmp file should remain", inProgressTmp.exists())
        assertFalse("Unprotected MP3 should be deleted", removableMp3.exists())
        assertEquals(4L, cache.getCacheSizeBytes())
    }
}
