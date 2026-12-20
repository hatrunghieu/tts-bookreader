package com.ttsaudiobook.app.tts

import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.floor

/**
 * Direct Kotlin port of rany2/edge-tts drm.py (v2 Sec-MS-GEC token generation).
 * All 32-bit unsigned arithmetic uses Long masked with 0xFFFFFFFFL to avoid signed overflow bugs.
 */
object EdgeTtsDrm {
    private const val WIN_EPOCH = 11644473600L
    private const val TICKS_PER_SECOND = 10_000_000L
    private const val U32_MASK = 0xFFFFFFFFL

    private val SHA256_INITIAL = longArrayOf(
        0x6A09E667L, 0xBB67AE85L, 0x3C6EF372L, 0xA54FF53AL,
        0x510E527FL, 0x9B05688CL, 0x1F83D9ABL, 0x5BE0CD19L
    )

    private val SHA256_STATE = longArrayOf(
        0xFD9FBEA2L, 0x91243CE7L, 0xBE499094L, 0xCD2E1E0AL,
        0x6C006F49L, 0x04BD35ABL, 0xFEB0A7E4L, 0x03EFFBD2L
    )

    private val SHA256_SCHEDULE = longArrayOf(
        0xEB24BF9EL, 0x1558691FL, 0xA0C09EE2L, 0x0CFA32BAL,
        0xA622EE8CL, 0xD1DD9491L, 0xC0DD25A0L, 0xF9E70AB6L,
        0xF0C31573L, 0x7058CE4EL, 0x7188E606L, 0x00E5AB33L,
        0xD258B060L, 0x72766564L
    )

    private val SHA256_ROUND_CONSTANTS = longArrayOf(
        0x428A2F98L, 0x71374491L, 0xB5C0FBCFL, 0xE9B5DBA5L,
        0x3956C25BL, 0x59F111F1L, 0x923F82A4L, 0xAB1C5ED5L,
        0xD807AA98L, 0x12835B01L, 0x243185BEL, 0x550C7DC3L,
        0x72BE5D74L, 0x80DEB1FEL, 0x9BDC06A7L, 0xC19BF174L,
        0xE49B69C1L, 0xEFBE4786L, 0x0FC19DC6L, 0x240CA1CCL,
        0x2DE92C6FL, 0x4A7484AAL, 0x5CB0A9DCL, 0x76F988DAL,
        0x983E5152L, 0xA831C66DL, 0xB00327C8L, 0xBF597FC7L,
        0xC6E00BF3L, 0xD5A79147L, 0x06CA6351L, 0x14292967L,
        0x27B70A85L, 0x2E1B2138L, 0x4D2C6DFCL, 0x53380D13L,
        0x650A7354L, 0x766A0ABBL, 0x81C2C92EL, 0x92722C85L,
        0xA2BFE8A1L, 0xA81A664BL, 0xC24B8B70L, 0xC76C51A3L,
        0xD192E819L, 0xD6990624L, 0xF40E3585L, 0x106AA070L,
        0x19A4C116L, 0x1E376C08L, 0x2748774CL, 0x34B0BCB5L,
        0x391C0CB3L, 0x4ED8AA4AL, 0x5B9CCA4FL, 0x682E6FF3L,
        0x748F82EEL, 0x78A5636FL, 0x84C87814L, 0x8CC70208L,
        0x90BEFFFAL, 0xA4506CEBL, 0xBEF9A3F7L, 0xC67178F2L
    )

    private const val SHA256_ADJUSTMENT = 0xC9DC06A7L
    private val SHA256_BLOCK_CONSTANTS = SHA256_ROUND_CONSTANTS.copyOf().apply {
        this[14] = SHA256_ADJUSTMENT
    }
    private const val SHA256_SIGMA0_ADJUSTMENT = 0x059C0B80L
    private const val SHA256_SIGMA1_ADJUSTMENT = 0x000B92C0L

    private val CS64_COEFFICIENTS = arrayOf(
        0xE82E91B1L to 0xB32700D0L,
        0x44DE24C6L to 0x88DFF51DL,
        0x3BEB65BCL to 0x29514038L,
        0xC89C5933L to 0xB328CBDFL,
        0x8D1EC211L to 0xD405B4D5L,
        0x314EF5D5L to 0x26E55F3CL,
        0xE92491B1L to 0x607801C6L,
        0xF0A5B9D5L to 0x82B2C1FBL,
        0x06064CF3L to 0xFA51A3DAL,
        0xDA79FA60L to 0x207CC464L,
        0xBED20560L to 0x3C3C74F3L,
        0x89F9C9F8L to 0xD2D14B61L,
        0x35FA38C6L to 0xBB04A2C1L,
        0xCB49E3C6L to 0xC5626167L
    )
    private const val CS64_FACTOR = 0x82893933L
    private const val CS64_ADJUSTMENT0 = 0xF2F90B1AL
    private const val CS64_ADJUSTMENT1 = 0x0B1A0000L

    private val random = SecureRandom()

    @Volatile
    var clockSkewSeconds: Double = 0.0
        private set

    fun adjClockSkewSeconds(skewSeconds: Double) {
        synchronized(this) {
            clockSkewSeconds += skewSeconds
        }
    }

    fun resetClockSkewForTesting() {
        synchronized(this) {
            clockSkewSeconds = 0.0
        }
    }

    fun getUnixTimestamp(): Double {
        return (System.currentTimeMillis() / 1000.0) + clockSkewSeconds
    }

    fun parseRfc2616Date(date: String): Double? {
        val patterns = arrayOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy"
        )
        for (pattern in patterns) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US)
                sdf.timeZone = TimeZone.getTimeZone("GMT")
                val parsed = sdf.parse(date.trim())
                if (parsed != null) {
                    return parsed.time / 1000.0
                }
            } catch (_: Exception) {
                // try next pattern
            }
        }
        return null
    }

    fun adjustClockSkewFromDateHeader(dateHeader: String?): Boolean {
        if (dateHeader.isNullOrBlank()) return false
        val serverDate = parseRfc2616Date(dateHeader) ?: return false
        val clientDate = getUnixTimestamp()
        adjClockSkewSeconds(serverDate - clientDate)
        return true
    }

    fun generateMuid(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.toHexUpper()
    }

    fun generateSecMsGec(): String = generateSecMsGecV2(null)

    fun generateSecMsGecV2(unixTimestamp: Double? = null): String {
        val ts = unixTimestamp ?: getUnixTimestamp()
        var ticks = floor(ts).toLong() + WIN_EPOCH
        ticks -= Math.floorMod(ticks, 300L)
        ticks *= TICKS_PER_SECOND
        val strToHash = "${ticks}${EdgeTtsConstants.TRUSTED_CLIENT_TOKEN}".toByteArray(Charsets.US_ASCII)
        val sha256 = sha256Digest(strToHash)
        val (cs0, cs1) = cs64Digest(strToHash, sha256)
        val cs64Bytes = ByteArray(8)
        putU32LE(cs64Bytes, 0, cs0)
        putU32LE(cs64Bytes, 4, cs1)
        return "${cs64Bytes.toHexUpper()}-${sha256.toHexUpper()}"
    }

    private fun rotr(value: Long, bits: Int): Long {
        val v = value and U32_MASK
        return ((v ushr bits) or (v shl (32 - bits))) and U32_MASK
    }

    private fun rol16(value: Long): Long {
        val v = value and U32_MASK
        return ((v shl 16) or (v ushr 16)) and U32_MASK
    }

    private fun sigma0(value: Long): Long {
        val v = value and U32_MASK
        return ((v ushr 7) xor (v shl 25) xor (v ushr 18) xor (v shl 14) xor (v ushr 3)) and U32_MASK
    }

    private fun sigma1(value: Long): Long {
        val v = value and U32_MASK
        return ((v ushr 17) xor (v shl 15) xor (v ushr 19) xor (v shl 13) xor (v ushr 10)) and U32_MASK
    }

    private fun sha256Rounds(state: LongArray, words: LongArray, firstRound: Int = 0): LongArray {
        var a = state[0]
        var b = state[1]
        var c = state[2]
        var d = state[3]
        var e = state[4]
        var f = state[5]
        var g = state[6]
        var h = state[7]
        val constants = if (firstRound == 14) SHA256_BLOCK_CONSTANTS else SHA256_ROUND_CONSTANTS

        for (index in firstRound until 64) {
            val s1 = rotr(e, 6) xor rotr(e, 11) xor rotr(e, 25)
            val ch = g xor (e and (f xor g))
            val t1 = (h + s1 + ch + constants[index] + words[index]) and U32_MASK
            val s0 = rotr(a, 2) xor rotr(a, 13) xor rotr(a, 22)
            val maj = (a and b) or (c and (a or b))
            val t2 = (s0 + maj) and U32_MASK

            h = g
            g = f
            f = e
            e = (d + t1) and U32_MASK
            d = c
            c = b
            b = a
            a = (t1 + t2) and U32_MASK
        }
        return longArrayOf(a, b, c, d, e, f, g, h)
    }

    private fun expandSha256Schedule(words: LongArray, firstWord: Int = 16) {
        for (index in firstWord until 64) {
            val x = words[index - 2]
            val y = words[index - 15]
            val s1 = sigma1(x)
            val s0 = sigma0(y)
            words[index] = (s1 + words[index - 7] + s0 + words[index - 16]) and U32_MASK
        }
    }

    private fun sha256Init(data: ByteArray): LongArray {
        val words = LongArray(64)
        words[14] = ((data[0].toLong() and 0xFFL) shl 16) or
            ((data[1].toLong() and 0xFFL) shl 8) or
            (data[2].toLong() and 0xFFL)
        words[15] = ((data[3].toLong() and 0xFFL) shl 24) or
            ((data[4].toLong() and 0xFFL) shl 16) or
            ((data[5].toLong() and 0xFFL) shl 8) or
            (data[6].toLong() and 0xFFL)

        for (index in 16 until 30) {
            var value = SHA256_SCHEDULE[index - 16]
            if (index - 2 >= 14) {
                val s1 = sigma1(words[index - 2])
                value += if (index == 16) (s1 xor SHA256_SIGMA1_ADJUSTMENT) else s1
            }
            if (index - 7 >= 14) {
                value += words[index - 7]
            }
            if (index - 15 >= 14) {
                val s0 = sigma0(words[index - 15])
                value += if (index == 29) (s0 xor SHA256_SIGMA0_ADJUSTMENT) else s0
            }
            words[index] = value and U32_MASK
        }

        words[30] = (
            sigma1(words[28]) +
                words[23] +
                sigma0(words[15]) +
                words[14] +
                SHA256_ADJUSTMENT -
                SHA256_ROUND_CONSTANTS[14]
            ) and U32_MASK

        expandSha256Schedule(words, 31)
        val working = sha256Rounds(SHA256_STATE, words, 14)
        return LongArray(8) { i -> (SHA256_INITIAL[i] + working[i]) and U32_MASK }
    }

    private fun sha256Digest(data: ByteArray): ByteArray {
        require(data.size >= 7) { "Token salt must contain at least seven bytes" }
        val totalLen = 57 + data.size
        val tail = data.copyOfRange(7, data.size)
        val zeroPadLen = Math.floorMod(55 - totalLen, 64)
        val padded = ByteArray(tail.size + 1 + zeroPadLen + 8)
        System.arraycopy(tail, 0, padded, 0, tail.size)
        padded[tail.size] = 0x80.toByte()
        val bitLen = totalLen.toLong() * 8L
        val lenOffset = padded.size - 8
        for (i in 0 until 8) {
            padded[lenOffset + i] = ((bitLen ushr (56 - i * 8)) and 0xFFL).toByte()
        }

        var state = sha256Init(data.copyOfRange(0, 7))
        val words = LongArray(64)
        var offset = 0
        while (offset < padded.size) {
            for (i in 0 until 16) {
                words[i] = getU32BE(padded, offset + i * 4)
            }
            expandSha256Schedule(words, 16)
            val working = sha256Rounds(state, words, 0)
            state = LongArray(8) { i -> (state[i] + working[i]) and U32_MASK }
            offset += 64
        }

        val out = ByteArray(32)
        for (i in 0 until 8) {
            putU32BE(out, i * 4, state[i])
        }
        return out
    }

    private fun wordsLe4Even(data: ByteArray): LongArray {
        val pad = Math.floorMod(-data.size, 4)
        val padded = data.copyOf(data.size + pad)
        if (padded.isEmpty()) return LongArray(0)
        val rawCount = padded.size / 4
        val evenCount = if (rawCount % 2 == 1) rawCount + 1 else rawCount
        val words = LongArray(evenCount)
        for (i in 0 until rawCount) {
            words[i] = getU32LE(padded, i * 4)
        }
        return words
    }

    private fun cs64Digest(data: ByteArray, digest: ByteArray): Pair<Long, Long> {
        val keyA = getU32LE(digest, 0) or 1L
        val keyB = getU32LE(digest, 4) or 1L
        val factorA = (keyA * CS64_FACTOR) and U32_MASK
        val factorB = (keyB * CS64_FACTOR) and U32_MASK

        val prefixed = ByteArray(data.size + 1)
        System.arraycopy(data, 0, prefixed, 1, data.size)
        val dataWords = wordsLe4Even(prefixed)

        val total = CS64_COEFFICIENTS.size + dataWords.size
        val terms = LongArray(total)
        val offsets = LongArray(total)

        for (i in CS64_COEFFICIENTS.indices) {
            val (coeff, off) = CS64_COEFFICIENTS[i]
            val factor = if (i % 2 == 0) factorA else factorB
            terms[i] = (coeff * factor) and U32_MASK
            offsets[i] = off
        }

        for (i in dataWords.indices) {
            val word = dataWords[i]
            val idx = CS64_COEFFICIENTS.size + i
            var term = (word * (if (i % 2 == 0) keyA else keyB)) and U32_MASK
            var offset = (rol16(word) * (if (i % 2 == 0) 0xEF0569FBL else 0xC31713DBL)) and U32_MASK
            if (i == 0) {
                term = (term + ((CS64_ADJUSTMENT0 * factorA) and U32_MASK)) and U32_MASK
                offset = (offset + CS64_ADJUSTMENT1) and U32_MASK
            }
            terms[idx] = term
            offsets[idx] = offset
        }

        var swapAcc = 0L
        var swapLast = 0L
        var state = 0L
        var acc = 0L

        var i = 0
        while (i < total) {
            val x = terms[i]
            val y = terms[i + 1]

            var t = rol16((offsets[i] + x) and U32_MASK)
            var q = (t * 0x76F50F34L) and U32_MASK
            swapAcc = (swapAcc + ((rol16(q) * 0xC3EFEA97L + q) and U32_MASK)) and U32_MASK

            t = rol16((offsets[i + 1] + y) and U32_MASK)
            q = (t * 0x1881CE3CL) and U32_MASK
            swapLast = (rol16(q) * 0x35BD1EC9L + q) and U32_MASK
            swapAcc = (swapAcc + swapLast) and U32_MASK

            state = (state * keyA + x) and U32_MASK
            state = (rol16(state) * 0xCF98B111L) and U32_MASK
            state = (rol16(state) * 0x87085B9FL) and U32_MASK
            state = (rol16(state) * 0x12CEB96DL) and U32_MASK
            state = (rol16(state) * 0x257E1D83L) and U32_MASK
            acc = (acc + state) and U32_MASK

            t = (state * keyB + y) and U32_MASK
            t = (rol16(t) * 0xA27416F5L) and U32_MASK
            t = (rol16(t) * 0xD38396FFL) and U32_MASK
            state = (rol16((rol16(t) * 0x7C932B89L) and U32_MASK) * 0xBFA49F69L) and U32_MASK
            acc = (acc + state) and U32_MASK

            i += 2
        }
        return ((swapLast xor state) and U32_MASK) to ((swapAcc xor acc) and U32_MASK)
    }

    private fun getU32BE(bytes: ByteArray, offset: Int): Long {
        return ((bytes[offset].toLong() and 0xFFL) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 8) or
            (bytes[offset + 3].toLong() and 0xFFL)
    }

    private fun putU32BE(bytes: ByteArray, offset: Int, value: Long) {
        bytes[offset] = ((value ushr 24) and 0xFFL).toByte()
        bytes[offset + 1] = ((value ushr 16) and 0xFFL).toByte()
        bytes[offset + 2] = ((value ushr 8) and 0xFFL).toByte()
        bytes[offset + 3] = (value and 0xFFL).toByte()
    }

    private fun getU32LE(bytes: ByteArray, offset: Int): Long {
        return (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
    }

    private fun putU32LE(bytes: ByteArray, offset: Int, value: Long) {
        bytes[offset] = (value and 0xFFL).toByte()
        bytes[offset + 1] = ((value ushr 8) and 0xFFL).toByte()
        bytes[offset + 2] = ((value ushr 16) and 0xFFL).toByte()
        bytes[offset + 3] = ((value ushr 24) and 0xFFL).toByte()
    }

    private fun ByteArray.toHexUpper(): String {
        val hex = "0123456789ABCDEF"
        val chars = CharArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }
}
