package com.ttsaudiobook.app.tts

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class EdgeTtsErrorCode {
    HTTP_ERROR,
    EMPTY_RESPONSE,
    TIMEOUT,
    CONNECTION_CLOSED,
    CONNECTION_FAILED
}

class EdgeTtsException(
    message: String,
    val httpCode: Int? = null,
    val serverDateHeader: String? = null,
    cause: Throwable? = null,
    val errorCode: EdgeTtsErrorCode = EdgeTtsErrorCode.CONNECTION_FAILED,
    val wsCloseCode: Int? = null
) : IOException(message, cause)

/**
 * Thrown when Edge TTS cleanly completes a turn (`turn.end`) without sending
 * any audio bytes (e.g. unpronounceable symbols). Permanent for that text, so
 * callers should skip instead of retrying.
 */
class EdgeTtsNoAudioException(
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

class EdgeTtsClient(
    private val okHttpClient: OkHttpClient
) {
    companion object {
        private const val WS_INACTIVITY_TIMEOUT_MS = 15_000L
        private val watchdogScheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "edge-tts-watchdog").apply { isDaemon = true }
        }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation {
            cancel()
        }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) {
                    cont.resume(response)
                } else {
                    response.close()
                }
            }
        })
    }

    suspend fun fetchVoices(): List<EdgeVoice> = withContext(Dispatchers.IO) {
        var drmRetried = false
        while (true) {
            val url = "${EdgeTtsConstants.VOICE_LIST_URL}" +
                "&Sec-MS-GEC=${EdgeTtsDrm.generateSecMsGec()}" +
                "&Sec-MS-GEC-Version=${EdgeTtsConstants.SEC_MS_GEC_VERSION}"
            val reqBuilder = Request.Builder().url(url)
            EdgeTtsConstants.VOICE_HEADERS.forEach { (k, v) -> reqBuilder.addHeader(k, v) }
            reqBuilder.addHeader("Cookie", "muid=${EdgeTtsDrm.generateMuid()};")

            var shouldRetryForSkew = false
            val result = okHttpClient.newCall(reqBuilder.build()).awaitResponse().use { response ->
                if (response.code == 403 && !drmRetried) {
                    val adjusted = EdgeTtsDrm.adjustClockSkewFromDateHeader(response.header("Date"))
                    if (adjusted) {
                        drmRetried = true
                        shouldRetryForSkew = true
                        return@use null
                    }
                }
                if (!response.isSuccessful) {
                    throw EdgeTtsException(
                        message = "Failed to fetch voice list (HTTP ${response.code})",
                        httpCode = response.code,
                        serverDateHeader = response.header("Date"),
                        errorCode = EdgeTtsErrorCode.HTTP_ERROR
                    )
                }
                val body = response.body?.string()
                    ?: throw EdgeTtsException(
                        message = "Empty voice list response",
                        errorCode = EdgeTtsErrorCode.EMPTY_RESPONSE
                    )
                val arr = JSONArray(body)
                val voices = mutableListOf<EdgeVoice>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val shortName = obj.optString("ShortName")
                    if (shortName.isBlank()) continue
                    val locale = obj.optString("Locale")
                    val gender = obj.optString("Gender")
                    val friendlyRaw = obj.optString("FriendlyName", shortName)
                    voices.add(
                        EdgeVoice(
                            shortName = shortName,
                            friendlyName = friendlyRaw
                                .removePrefix("Microsoft ")
                                .replace(" Online (Natural)", ""),
                            locale = locale,
                            gender = gender
                        )
                    )
                }
                voices.sortedWith(
                    compareByDescending<EdgeVoice> { it.locale.startsWith("vi", ignoreCase = true) }
                        .thenByDescending { it.locale.startsWith("en-US", ignoreCase = true) }
                        .thenBy { it.locale }
                        .thenBy { it.shortName }
                )
            }
            if (shouldRetryForSkew) continue
            return@withContext result ?: emptyList()
        }
        emptyList()
    }

    suspend fun synthesizeToFile(
        text: String,
        voice: String = EdgeTtsConstants.DEFAULT_VOICE,
        rate: String = "+0%",
        pitch: String = "+0Hz",
        volume: String = "+0%",
        outputFile: File
    ): File = withContext(Dispatchers.IO) {
        val cleaned = EdgeTtsTextUtils.normalizeForSpeech(
            EdgeTtsTextUtils.removeIncompatibleCharacters(text)
        )
        if (!EdgeTtsTextUtils.isSpeakable(cleaned)) {
            throw EdgeTtsNoAudioException("Text contains no speakable characters")
        }
        val escaped = EdgeTtsTextUtils.escapeXml(cleaned)
        val chunks = EdgeTtsTextUtils.splitTextByUtf8ByteLength(escaped, maxBytes = 3500)
        if (chunks.isEmpty()) {
            throw EdgeTtsNoAudioException("Text is empty")
        }

        val fullVoice = EdgeTtsTextUtils.formatVoiceName(voice)
        val xmlLang = EdgeTtsTextUtils.extractVoiceLocale(voice)
        outputFile.parentFile?.mkdirs()
        val tempFile = File(outputFile.parentFile, "${outputFile.name}.${UUID.randomUUID().toString().take(8)}.tmp")
        var totalBytes = 0L

        try {
            FileOutputStream(tempFile).use { fos ->
                for (chunk in chunks) {
                    val bytesWritten = synthesizeChunkWithRetry(
                        escapedText = chunk,
                        fullVoice = fullVoice,
                        xmlLang = xmlLang,
                        rate = rate,
                        pitch = pitch,
                        volume = volume,
                        fos = fos
                    )
                    totalBytes += bytesWritten
                }
            }
            if (totalBytes <= 0L) {
                throw EdgeTtsNoAudioException("Edge TTS returned no audio data")
            }
            if (outputFile.exists()) {
                outputFile.delete()
            }
            if (!tempFile.renameTo(outputFile)) {
                tempFile.copyTo(outputFile, overwrite = true)
                tempFile.delete()
            }
            outputFile
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }

    private suspend fun synthesizeChunkWithRetry(
        escapedText: String,
        fullVoice: String,
        xmlLang: String,
        rate: String,
        pitch: String,
        volume: String,
        fos: FileOutputStream
    ): Long {
        val endpoints = arrayOf(
            EdgeTtsConstants.PRIMARY_WSS_URL,
            EdgeTtsConstants.FALLBACK_WSS_URL
        )
        val retryDelays = longArrayOf(250L, 600L)
        var drmAdjusted = false
        var lastError: Throwable? = null

        val maxAttempts = 3
        var attempt = 0
        var endpointIndex = 0

        while (attempt < maxAttempts) {
            val endpoint = endpoints[endpointIndex % endpoints.size]
            try {
                return synthesizeSingleChunk(
                    baseWssUrl = endpoint,
                    escapedText = escapedText,
                    fullVoice = fullVoice,
                    xmlLang = xmlLang,
                    rate = rate,
                    pitch = pitch,
                    volume = volume,
                    fos = fos
                )
            } catch (e: EdgeTtsNoAudioException) {
                // Permanent for this chunk; do not retry
                throw e
            } catch (e: EdgeTtsException) {
                lastError = e
                if (e.httpCode == 403 && !drmAdjusted) {
                    drmAdjusted = EdgeTtsDrm.adjustClockSkewFromDateHeader(e.serverDateHeader)
                }
                // Switch endpoint on the next attempt for fast failover
                endpointIndex++
                if (attempt < maxAttempts - 1) {
                    delay(retryDelays.getOrElse(attempt) { 600L })
                }
                attempt++
            } catch (e: IOException) {
                lastError = e
                endpointIndex++
                if (attempt < maxAttempts - 1) {
                    delay(retryDelays.getOrElse(attempt) { 600L })
                }
                attempt++
            }
        }
        throw (lastError ?: EdgeTtsException(
            message = "Unable to connect to Edge TTS",
            errorCode = EdgeTtsErrorCode.CONNECTION_FAILED
        ))
    }

    private suspend fun synthesizeSingleChunk(
        baseWssUrl: String,
        escapedText: String,
        fullVoice: String,
        xmlLang: String,
        rate: String,
        pitch: String,
        volume: String,
        fos: FileOutputStream
    ): Long = suspendCancellableCoroutine { cont ->
        val connId = connectId()
        val url = "$baseWssUrl" +
            "&ConnectionId=$connId" +
            "&Sec-MS-GEC=${EdgeTtsDrm.generateSecMsGec()}" +
            "&Sec-MS-GEC-Version=${EdgeTtsConstants.SEC_MS_GEC_VERSION}"

        val reqBuilder = Request.Builder().url(url)
        EdgeTtsConstants.WSS_HEADERS.forEach { (k, v) -> reqBuilder.addHeader(k, v) }
        reqBuilder.addHeader("Cookie", "muid=${EdgeTtsDrm.generateMuid()};")

        val ssml = buildSsml(fullVoice, xmlLang, pitch, rate, volume, escapedText)
        val buffer = ByteArrayOutputStream()
        val finished = AtomicBoolean(false)
        val turnEnded = AtomicBoolean(false)
        val wsRef = AtomicReference<WebSocket?>(null)
        val watchdogFuture = AtomicReference<ScheduledFuture<*>?>(null)

        fun stopWatchdog() {
            watchdogFuture.getAndSet(null)?.cancel(false)
        }

        fun failWith(err: Throwable) {
            if (!finished.compareAndSet(false, true)) return
            stopWatchdog()
            wsRef.get()?.cancel()
            if (cont.isActive) {
                cont.resumeWithException(err)
            }
        }

        fun armWatchdog() {
            val prev = watchdogFuture.getAndSet(
                watchdogScheduler.schedule(
                    {
                        failWith(
                            EdgeTtsException(
                                message = "Edge TTS timeout (no response received)",
                                errorCode = EdgeTtsErrorCode.TIMEOUT
                            )
                        )
                    },
                    WS_INACTIVITY_TIMEOUT_MS,
                    TimeUnit.MILLISECONDS
                )
            )
            prev?.cancel(false)
        }

        fun finishSuccess() {
            if (!finished.compareAndSet(false, true)) return
            stopWatchdog()
            try {
                val bytes = buffer.toByteArray()
                if (bytes.isEmpty()) {
                    if (cont.isActive) {
                        cont.resumeWithException(
                            EdgeTtsNoAudioException("Edge TTS finished without sending audio data")
                        )
                    }
                    return
                }
                fos.write(bytes)
                fos.flush()
                if (cont.isActive) {
                    cont.resume(bytes.size.toLong())
                }
            } catch (e: Exception) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }
        }

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (finished.get()) {
                    webSocket.cancel()
                    return
                }
                armWatchdog()
                val ts = jsUtcTimestamp()
                val configMessage =
                    "X-Timestamp:$ts\r\n" +
                        "Content-Type:application/json; charset=utf-8\r\n" +
                        "Path:speech.config\r\n\r\n" +
                        "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{" +
                        "\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"" +
                        "},\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n"
                webSocket.send(configMessage)

                val ssmlMessage =
                    "X-RequestId:${connectId()}\r\n" +
                        "Content-Type:application/ssml+xml\r\n" +
                        "X-Timestamp:${ts}Z\r\n" +
                        "Path:ssml\r\n\r\n" +
                        ssml
                webSocket.send(ssmlMessage)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (finished.get()) return
                armWatchdog()
                val sep = text.indexOf("\r\n\r\n")
                if (sep < 0) return
                val headers = parseHeaders(text.substring(0, sep))
                if (headers["Path"] == "turn.end") {
                    turnEnded.set(true)
                    stopWatchdog()
                    webSocket.close(1000, "done")
                    finishSuccess()
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (finished.get()) return
                armWatchdog()
                if (bytes.size < 2) return
                val headerLen = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
                val payloadStart = 2 + headerLen
                if (payloadStart > bytes.size) return
                val headerStr = bytes.substring(2, payloadStart).utf8()
                val headers = parseHeaders(headerStr)
                if (headers["Path"] != "audio") return
                val contentType = headers["Content-Type"]
                val payloadSize = bytes.size - payloadStart
                if (contentType == "audio/mpeg" && payloadSize > 0) {
                    val chunk = bytes.substring(payloadStart).toByteArray()
                    synchronized(buffer) {
                        buffer.write(chunk)
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (finished.get()) return
                if (turnEnded.get()) {
                    finishSuccess()
                } else {
                    failWith(
                        EdgeTtsException(
                            message = "Edge TTS connection closed early (code $code, bytes=${buffer.size()})",
                            errorCode = EdgeTtsErrorCode.CONNECTION_CLOSED,
                            wsCloseCode = code
                        )
                    )
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code
                val dateHeader = response?.header("Date")
                val msg = if (code != null) {
                    "Edge TTS HTTP $code: ${t.message ?: response.message}"
                } else {
                    "Edge TTS connection error: ${t.message ?: t::class.simpleName}"
                }
                failWith(
                    EdgeTtsException(
                        message = msg,
                        httpCode = code,
                        serverDateHeader = dateHeader,
                        cause = t,
                        errorCode = if (code != null) EdgeTtsErrorCode.HTTP_ERROR else EdgeTtsErrorCode.CONNECTION_FAILED
                    )
                )
            }
        }

        armWatchdog()
        val ws = okHttpClient.newWebSocket(reqBuilder.build(), listener)
        wsRef.set(ws)

        cont.invokeOnCancellation {
            finished.set(true)
            stopWatchdog()
            ws.cancel()
        }
    }

    private fun parseHeaders(raw: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        for (line in raw.split("\r\n")) {
            val idx = line.indexOf(':')
            if (idx > 0) {
                val key = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim()
                map[key] = value
            }
        }
        return map
    }

    private fun buildSsml(
        fullVoice: String,
        xmlLang: String,
        pitch: String,
        rate: String,
        volume: String,
        escapedText: String
    ): String {
        val safeLang = EdgeTtsTextUtils.escapeXmlAttribute(xmlLang)
        val safeVoice = EdgeTtsTextUtils.escapeXmlAttribute(fullVoice)
        val safePitch = EdgeTtsTextUtils.escapeXmlAttribute(pitch)
        val safeRate = EdgeTtsTextUtils.escapeXmlAttribute(rate)
        val safeVolume = EdgeTtsTextUtils.escapeXmlAttribute(volume)
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='$safeLang'>" +
            "<voice name='$safeVoice'>" +
            "<prosody pitch='$safePitch' rate='$safeRate' volume='$safeVolume'>" +
            escapedText +
            "</prosody>" +
            "</voice>" +
            "</speak>"
    }

    private fun connectId(): String = UUID.randomUUID().toString().replace("-", "")

    private fun jsUtcTimestamp(): String {
        val sdf = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("GMT")
        return sdf.format(Date())
    }
}
