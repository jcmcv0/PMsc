package com.pmsc.music.playback

import android.net.Uri
import com.pmsc.music.data.MusicRepository
import com.pmsc.music.engine.StreamInfo
import com.pmsc.music.engine.YtDlpEngine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

sealed interface ResolvedSource {
    data class Local(val file: File) : ResolvedSource
    data class Remote(val stream: StreamInfo) : ResolvedSource
}

/**
 * Decide de dónde sale el audio de una canción en el momento de reproducirla:
 * archivo descargado si existe; si no, stream en línea de YouTube (sin guardar nada en disco).
 */
class StreamResolver(
    private val repo: MusicRepository,
    private val engine: YtDlpEngine,
) {
    private val cache = ConcurrentHashMap<String, StreamInfo>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    suspend fun resolve(trackId: String): ResolvedSource {
        val track = repo.track(trackId) ?: throw IOException("Canción desconocida: $trackId")
        track.localPath?.let { path ->
            val f = File(path)
            if (f.exists()) return ResolvedSource.Local(f)
        }
        val lock = locks.getOrPut(trackId) { Mutex() }
        return lock.withLock {
            // Un ID guardado inválido (p. ej. una radio "RDAMVM…" de versiones anteriores) se vuelve a buscar.
            val videoId = repo.track(trackId)?.youtubeId?.takeIf { YtDlpEngine.isVideoId(it) }
                ?: engine.findVideoId(track.primaryArtist.ifBlank { track.artists }, track.title, track.durationMs)
                    ?.also { repo.setYoutubeId(trackId, it) }
                ?: throw IOException("No se encontró \"${track.title}\" en YouTube")
            val cached = cache[videoId]
            val stream = if (cached != null && cached.isValid) cached else engine.resolveStream(videoId).also { cache[videoId] = it }
            ResolvedSource.Remote(stream)
        }
    }

    /** Precarga el stream de la siguiente canción para reducir la espera entre pistas. */
    suspend fun prefetch(trackId: String) {
        runCatching { resolve(trackId) }
    }

    fun invalidate(videoId: String) {
        cache.remove(videoId)
    }

    companion object {
        const val SCHEME = "pmsc"

        fun uriFor(trackId: String): Uri = Uri.Builder().scheme(SCHEME).authority("track").appendPath(trackId).build()

        fun trackIdOf(uri: Uri): String? = if (uri.scheme == SCHEME) uri.lastPathSegment else null
    }
}
