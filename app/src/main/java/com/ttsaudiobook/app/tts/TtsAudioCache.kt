package com.ttsaudiobook.app.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

class TtsAudioCache(
    private val cacheRootDir: File,
    private val edgeTtsClient: EdgeTtsClient,
    private val maxCacheBytes: Long = 200L * 1024L * 1024L,
    maxConcurrentRequests: Int = 3
) {
    private val cacheDir = File(cacheRootDir, "tts_cache").apply { mkdirs() }
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<File>>()
    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val synthesisSemaphore = Semaphore(maxConcurrentRequests)
    private val evictionMutex = Mutex()

    @Volatile
    var protectedFilePathsProvider: () -> Set<String> = { emptySet() }

    fun cacheKey(
        text: String,
        voice: String,
        rate: String = "+0%",
        pitch: String = "+0Hz"
    ): String {
        val raw = "v3|$voice|$rate|$pitch|$text"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun isCached(
        text: String,
        voice: String,
        rate: String = "+0%",
        pitch: String = "+0Hz"
    ): Boolean {
        val file = File(cacheDir, "${cacheKey(text, voice, rate, pitch)}.mp3")
        return file.exists() && file.length() > 0L
    }

    fun getCachedFile(
        text: String,
        voice: String,
        rate: String = "+0%",
        pitch: String = "+0Hz"
    ): File? {
        val file = File(cacheDir, "${cacheKey(text, voice, rate, pitch)}.mp3")
        return if (file.exists() && file.length() > 0L) {
            file.setLastModified(System.currentTimeMillis())
            file
        } else {
            null
        }
    }

    /**
     * Synthesizes (at neutral rate/pitch by default so playback rate changes
     * never invalidate the cache) or returns the cached / in-flight MP3 file.
     */
    suspend fun getOrSynthesize(
        text: String,
        voice: String,
        rate: String = "+0%",
        pitch: String = "+0Hz"
    ): File = withContext(Dispatchers.IO) {
        val key = cacheKey(text, voice, rate, pitch)
        val target = File(cacheDir, "$key.mp3")
        if (target.exists() && target.length() > 0L) {
            target.setLastModified(System.currentTimeMillis())
            return@withContext target
        }

        val deferred = startOrJoin(key, target, text, voice, rate, pitch)
        deferred.await()
    }

    /**
     * Fires a background synthesis request into the bounded pool.
     * Errors are safely captured in the deferred and never crash the app.
     */
    fun prefetch(
        text: String,
        voice: String,
        rate: String = "+0%",
        pitch: String = "+0Hz"
    ) {
        if (!EdgeTtsTextUtils.isSpeakable(text)) return
        val key = cacheKey(text, voice, rate, pitch)
        val target = File(cacheDir, "$key.mp3")
        if (target.exists() && target.length() > 0L) return
        if (inFlight.containsKey(key)) return
        startOrJoin(key, target, text, voice, rate, pitch)
    }

    private fun startOrJoin(
        key: String,
        target: File,
        text: String,
        voice: String,
        rate: String,
        pitch: String
    ): CompletableDeferred<File> {
        inFlight[key]?.let { return it }

        val candidate = CompletableDeferred<File>()
        val existing = inFlight.putIfAbsent(key, candidate)
        if (existing != null) return existing

        cacheScope.launch {
            try {
                if (target.exists() && target.length() > 0L) {
                    target.setLastModified(System.currentTimeMillis())
                    candidate.complete(target)
                    return@launch
                }
                val file = synthesisSemaphore.withPermit {
                    if (target.exists() && target.length() > 0L) {
                        target.setLastModified(System.currentTimeMillis())
                        target
                    } else {
                        val out = edgeTtsClient.synthesizeToFile(
                            text = text,
                            voice = voice,
                            rate = rate,
                            pitch = pitch,
                            outputFile = target
                        )
                        evictIfNeeded()
                        out
                    }
                }
                candidate.complete(file)
            } catch (t: Throwable) {
                candidate.completeExceptionally(t)
            } finally {
                inFlight.remove(key, candidate)
            }
        }
        return candidate
    }

    suspend fun getCacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        if (!cacheDir.exists()) return@withContext 0L
        cacheDir.listFiles()?.filter { it.isFile && it.extension == "mp3" }?.sumOf { it.length() } ?: 0L
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        evictionMutex.withLock {
            val protectedPaths = protectedFilePathsProvider()
            cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && file.extension == "mp3") {
                    val key = file.nameWithoutExtension
                    if (!inFlight.containsKey(key) && file.absolutePath !in protectedPaths) {
                        file.delete()
                    }
                }
            }
        }
    }

    private suspend fun evictIfNeeded() = evictionMutex.withLock {
        val files = cacheDir.listFiles()?.filter { it.isFile && it.extension == "mp3" } ?: return@withLock
        var total = files.sumOf { it.length() }
        if (total <= maxCacheBytes) return@withLock
        val protectedPaths = protectedFilePathsProvider()
        val sorted = files.sortedBy { it.lastModified() }
        for (file in sorted) {
            if (total <= maxCacheBytes * 8 / 10) break
            val key = file.nameWithoutExtension
            if (inFlight.containsKey(key) || file.absolutePath in protectedPaths) continue
            val size = file.length()
            if (file.delete()) {
                total -= size
            }
        }
    }
}
