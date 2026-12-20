package com.ttsaudiobook.app

import com.ttsaudiobook.app.tts.EdgeTtsClient
import com.ttsaudiobook.app.tts.EdgeTtsConstants
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

class EdgeTtsLiveSmokeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun liveFetchVoicesAndSynthesizeVietnameseMp3() = runTest {
        assumeTrue(
            "Skipping live Edge TTS test (pass -DrunLiveTtsTest=true to run)",
            System.getProperty("runLiveTtsTest") == "true"
        )

        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
        val tts = EdgeTtsClient(client)

        val voices = tts.fetchVoices()
        println("Fetched ${voices.size} voices from Edge TTS")
        assertTrue(
            "Expected vi-VN-HoaiMyNeural in voice list",
            voices.any { it.shortName == EdgeTtsConstants.DEFAULT_VOICE }
        )

        val startMs = System.currentTimeMillis()
        val outFile = tempFolder.newFile("vi_test.mp3")
        tts.synthesizeToFile(
            text = "Xin chào, đây là ứng dụng đọc truyện sử dụng giọng nói Edge TTS qua máy chủ tốc độ cao.",
            voice = EdgeTtsConstants.DEFAULT_VOICE,
            rate = "+0%",
            pitch = "+0Hz",
            outputFile = outFile
        )
        val elapsedMs = System.currentTimeMillis() - startMs

        val size = outFile.length()
        println("Synthesized MP3 size: $size bytes in ${elapsedMs}ms")
        assertTrue("Expected MP3 > 2000 bytes, got $size", size > 2000L)

        // Check for valid MP3 frame sync (0xFF 0xE0+) or ID3 tag header
        val header = outFile.inputStream().use { ins ->
            val buf = ByteArray(3)
            ins.read(buf)
            buf
        }
        val isId3 = header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()
        val isMp3Sync = (header[0].toInt() and 0xFF) == 0xFF && (header[1].toInt() and 0xE0) == 0xE0
        assertTrue("Output does not look like valid MP3 (header=${header.joinToString { "%02X".format(it) }})", isId3 || isMp3Sync)
    }
}
