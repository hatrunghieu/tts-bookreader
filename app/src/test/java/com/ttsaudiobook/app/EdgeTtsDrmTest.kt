package com.ttsaudiobook.app

import com.ttsaudiobook.app.tts.EdgeTtsDrm
import com.ttsaudiobook.app.tts.EdgeTtsTextUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EdgeTtsDrmTest {

    @Before
    fun setUp() {
        EdgeTtsDrm.resetClockSkewForTesting()
    }

    @Test
    fun generateSecMsGecV2_matchesExpectedFormat() {
        val token = EdgeTtsDrm.generateSecMsGecV2(1700000100.0)
        val pattern = Regex("^[0-9A-F]{16}-[0-9A-F]{64}$")
        assertTrue("Unexpected token format: $token", pattern.matches(token))
    }

    @Test
    fun generateSecMsGecV2_isStableWithinFiveMinuteBucket() {
        val base = 1700000100.0 // divisible by 300
        val tokenA = EdgeTtsDrm.generateSecMsGecV2(base)
        val tokenB = EdgeTtsDrm.generateSecMsGecV2(base + 299.9)
        val tokenNextBucket = EdgeTtsDrm.generateSecMsGecV2(base + 300.0)
        assertEquals(tokenA, tokenB)
        assertNotEquals(tokenA, tokenNextBucket)
    }

    @Test
    fun generateMuid_is32HexUpper() {
        val muid = EdgeTtsDrm.generateMuid()
        assertTrue(Regex("^[0-9A-F]{32}$").matches(muid))
    }

    @Test
    fun formatVoiceName_convertsShortName() {
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (vi-VN, HoaiMyNeural)",
            EdgeTtsTextUtils.formatVoiceName("vi-VN-HoaiMyNeural")
        )
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (en-US, EmmaMultilingualNeural)",
            EdgeTtsTextUtils.formatVoiceName("en-US-EmmaMultilingualNeural")
        )
    }

    @Test
    fun formatRateAndPitch_produceValidSsmlValues() {
        assertEquals("+0%", EdgeTtsTextUtils.formatRate(1.0f))
        assertEquals("+25%", EdgeTtsTextUtils.formatRate(1.25f))
        assertEquals("-25%", EdgeTtsTextUtils.formatRate(0.75f))
        assertEquals("+0Hz", EdgeTtsTextUtils.formatPitch(0))
        assertEquals("-5Hz", EdgeTtsTextUtils.formatPitch(-5))
        assertEquals("+10Hz", EdgeTtsTextUtils.formatPitch(10))
    }

    @Test
    fun escapeAndSplitText_preservesXmlEntitiesAndUtf8Limit() {
        val raw = "Xin chào & tạm biệt <thế giới>! ".repeat(150)
        val escaped = EdgeTtsTextUtils.escapeXml(raw)
        val chunks = EdgeTtsTextUtils.splitTextByUtf8ByteLength(escaped, maxBytes = 500)
        assertTrue(chunks.size > 1)
        for (chunk in chunks) {
            assertTrue(chunk.toByteArray(Charsets.UTF_8).size <= 500)
            assertFalse("Chunk ends with broken entity: $chunk", Regex("&[a-zA-Z]*$").containsMatchIn(chunk))
        }
    }

    @Test
    fun isSpeakable_skipsSymbolOnlyLines() {
        assertFalse(EdgeTtsTextUtils.isSpeakable("***"))
        assertFalse(EdgeTtsTextUtils.isSpeakable("-------"))
        assertFalse(EdgeTtsTextUtils.isSpeakable("... ..."))
        assertFalse(EdgeTtsTextUtils.isSpeakable("   \t  "))
        assertTrue(EdgeTtsTextUtils.isSpeakable("Chương 1"))
        assertTrue(EdgeTtsTextUtils.isSpeakable("Xin chào!"))
        assertTrue(EdgeTtsTextUtils.estimateDurationSeconds("Xin chào") >= 1.5)
        assertTrue(EdgeTtsTextUtils.estimateDurationSeconds("a".repeat(2000)) <= 45.0)
    }

    @Test
    fun normalizeForSpeech_andEscapeXml_andExtractLocale() {
        assertEquals(
            "Hắn nói, Đi thôi!",
            EdgeTtsTextUtils.normalizeForSpeech("""Hắn nói: "Đi thôi!"""")
        )
        assertEquals(
            "a b c, d e f",
            EdgeTtsTextUtils.normalizeForSpeech("a b c: “d e f”")
        )
        assertEquals(
            "Anh hỏi có phải không?",
            EdgeTtsTextUtils.normalizeForSpeech("Anh hỏi “có phải” không?")
        )
        assertEquals(
            "a &amp; b &lt;c&gt; \"d\" 'e'",
            EdgeTtsTextUtils.escapeXml("a & b <c> \"d\" 'e'")
        )
        assertEquals(
            "a &amp; b &lt;c&gt; &quot;d&quot; &apos;e&apos;",
            EdgeTtsTextUtils.escapeXmlAttribute("a & b <c> \"d\" 'e'")
        )
        assertEquals("vi-VN", EdgeTtsTextUtils.extractVoiceLocale("vi-VN-HoaiMyNeural"))
        assertEquals("en-US", EdgeTtsTextUtils.extractVoiceLocale("en-US-EmmaMultilingualNeural"))
        assertEquals("zh-CN", EdgeTtsTextUtils.extractVoiceLocale("zh-CN-liaoning-XiaobeiNeural"))
        assertEquals("sr-Latn-RS", EdgeTtsTextUtils.extractVoiceLocale("sr-Latn-RS-NicholasNeural"))
        assertEquals(
            "vi-VN",
            EdgeTtsTextUtils.extractVoiceLocale("Microsoft Server Speech Text to Speech Voice (vi-VN, HoaiMyNeural)")
        )
        assertEquals(
            "zh-CN",
            EdgeTtsTextUtils.extractVoiceLocale("Microsoft Server Speech Text to Speech Voice (zh-CN-liaoning, XiaobeiNeural)")
        )
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (en-US, StandardA)",
            EdgeTtsTextUtils.formatVoiceName("en-US-StandardA")
        )
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (vi-VN, HoaiMyNeural)",
            EdgeTtsTextUtils.formatVoiceName("invalid-voice-name")
        )
        assertEquals("vi-VN", EdgeTtsTextUtils.extractVoiceLocale("invalid-voice-name"))
    }
}
