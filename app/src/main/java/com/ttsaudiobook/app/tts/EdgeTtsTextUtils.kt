package com.ttsaudiobook.app.tts

import kotlin.math.roundToInt

object EdgeTtsTextUtils {
    private val VOICE_REGEX = Regex("""^([a-z]{2,}(?:-[A-Z][a-z]{3})?)-([A-Z]{2,})-(.+Neural)$""")
    private val FULL_VOICE_REGEX = Regex("""^Microsoft Server Speech Text to Speech Voice \(.+,.+\)$""")

    fun removeIncompatibleCharacters(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val code = ch.code
            if (code in 0..8 || code in 11..12 || code in 14..31) {
                sb.append(' ')
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun escapeXml(text: String): String {
        val sb = StringBuilder(text.length + 16)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '\'' -> sb.append("&apos;")
                '"' -> sb.append("&quot;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun formatVoiceName(shortName: String): String {
        val trimmed = shortName.trim()
        if (FULL_VOICE_REGEX.matches(trimmed)) {
            return trimmed
        }
        val match = VOICE_REGEX.matchEntire(trimmed)
            ?: return "Microsoft Server Speech Text to Speech Voice (vi-VN, HoaiMyNeural)"
        val lang = match.groupValues[1]
        var region = match.groupValues[2]
        var name = match.groupValues[3]
        val dashIdx = name.indexOf('-')
        if (dashIdx != -1) {
            region = "$region-${name.substring(0, dashIdx)}"
            name = name.substring(dashIdx + 1)
        }
        return "Microsoft Server Speech Text to Speech Voice ($lang-$region, $name)"
    }

    fun formatRate(speedMultiplier: Float): String {
        val pct = ((speedMultiplier.coerceIn(0.5f, 2.0f) - 1.0f) * 100f).roundToInt()
        return if (pct >= 0) "+${pct}%" else "${pct}%"
    }

    fun formatPitch(pitchHz: Int): String {
        val clamped = pitchHz.coerceIn(-50, 50)
        return if (clamped >= 0) "+${clamped}Hz" else "${clamped}Hz"
    }

    fun isSpeakable(text: String): Boolean {
        return text.any { it.isLetterOrDigit() }
    }

    fun estimateDurationSeconds(text: String): Double {
        return (text.length / 14.0).coerceIn(1.5, 45.0)
    }

    /**
     * Splits already XML-escaped text into UTF-8 chunks <= maxBytes without splitting
     * multi-byte UTF-8 characters or XML entities.
     */
    fun splitTextByUtf8ByteLength(escapedText: String, maxBytes: Int = 3500): List<String> {
        val trimmed = escapedText.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.toByteArray(Charsets.UTF_8).size <= maxBytes) {
            return listOf(trimmed)
        }

        val chunks = mutableListOf<String>()
        var start = 0
        while (start < trimmed.length) {
            // Advance as far as possible within maxBytes
            var byteCount = 0
            var end = start
            var lastSentenceBreak = -1
            var lastSpaceBreak = -1
            while (end < trimmed.length) {
                val ch = trimmed[end]
                val cp = if (Character.isHighSurrogate(ch) && end + 1 < trimmed.length) {
                    Character.toCodePoint(ch, trimmed[end + 1])
                } else {
                    ch.code
                }
                val charLen = if (cp > 0xFFFF) 2 else 1
                val charBytes = when {
                    cp <= 0x7F -> 1
                    cp <= 0x7FF -> 2
                    cp <= 0xFFFF -> 3
                    else -> 4
                }
                if (byteCount + charBytes > maxBytes) break

                byteCount += charBytes
                end += charLen

                if (ch == '.' || ch == '!' || ch == '?' || ch == '。' || ch == '！' || ch == '？' || ch == '\n') {
                    lastSentenceBreak = end
                } else if (ch.isWhitespace() || ch == ',' || ch == ';' || ch == '，' || ch == '；') {
                    lastSpaceBreak = end
                }
            }

            if (end >= trimmed.length) {
                val last = trimmed.substring(start).trim()
                if (last.isNotEmpty()) chunks.add(last)
                break
            }

            var splitAt = when {
                lastSentenceBreak > start -> lastSentenceBreak
                lastSpaceBreak > start -> lastSpaceBreak
                else -> end
            }

            // Avoid splitting inside an XML entity like &amp; or &quot;
            val ampIdx = trimmed.lastIndexOf('&', splitAt - 1)
            if (ampIdx >= start) {
                val semiIdx = trimmed.indexOf(';', ampIdx)
                if (semiIdx == -1 || semiIdx >= splitAt) {
                    if (ampIdx > start) {
                        splitAt = ampIdx
                    }
                }
            }

            val piece = trimmed.substring(start, splitAt).trim()
            if (piece.isNotEmpty()) chunks.add(piece)
            start = splitAt
            while (start < trimmed.length && trimmed[start].isWhitespace()) {
                start++
            }
        }
        return chunks
    }
}
