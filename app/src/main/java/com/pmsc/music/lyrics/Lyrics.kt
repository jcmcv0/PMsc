package com.pmsc.music.lyrics

import com.pmsc.music.data.db.LyricsDao
import com.pmsc.music.data.db.LyricsEntity
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.data.remote.LrcLibApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

data class LyricLine(val timeMs: Long, val text: String)

sealed interface Lyrics {
    data class Synced(val lines: List<LyricLine>) : Lyrics
    data class Plain(val text: String) : Lyrics
    data object NotFound : Lyrics
    /** No se pudo consultar el servicio (sin conexión o red que lo bloquea). */
    data class Unavailable(val reason: String) : Lyrics
}

object LrcParser {
    private val tag = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")

    fun parse(lrc: String): List<LyricLine> {
        val lines = mutableListOf<LyricLine>()
        lrc.lineSequence().forEach { raw ->
            val matches = tag.findAll(raw).toList()
            if (matches.isEmpty()) return@forEach
            val text = raw.substring(matches.last().range.last + 1).trim()
            matches.forEach { m ->
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3]
                val ms = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100
                    2 -> frac.toLong() * 10
                    else -> frac.take(3).toLong()
                }
                lines += LyricLine(min * 60_000 + sec * 1000 + ms, text)
            }
        }
        return lines.sortedBy { it.timeMs }
    }

    /** Índice de la línea activa para la posición dada (−1 antes de la primera). */
    fun activeIndex(lines: List<LyricLine>, positionMs: Long): Int {
        var lo = 0
        var hi = lines.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                ans = mid; lo = mid + 1
            } else hi = mid - 1
        }
        return ans
    }
}

/**
 * Orden de búsqueda de la letra:
 *  1. Archivo junto a la canción descargada ("NN - Título.lrc" o ".txt").
 *  2. Copia guardada en Room.
 *  3. Internet (lrclib.net); el resultado se guarda en Room y, si la canción está descargada,
 *     también como archivo .lrc/.txt junto al audio para usarla sin conexión.
 */
class LyricsRepository(private val dao: LyricsDao, private val api: LrcLibApi) {

    suspend fun get(track: TrackEntity, refresh: Boolean = false): Lyrics {
        if (!refresh) {
            readSidecar(track)?.let { return it }
            dao.get(track.id)?.let { cached ->
                writeSidecar(track, cached)
                return cached.toLyrics()
            }
        }
        val entity = try {
            fetch(track)
        } catch (e: IOException) {
            return Lyrics.Unavailable(e.message ?: "Sin conexión")
        } ?: return Lyrics.NotFound
        return entity.toLyrics()
    }

    /** Se llama al terminar una descarga: guarda la letra en Room y en un archivo junto al audio. */
    suspend fun saveForOffline(track: TrackEntity) {
        val entity = dao.get(track.id) ?: runCatching { fetch(track) }.getOrNull() ?: return
        writeSidecar(track, entity)
    }

    private fun LyricsEntity.toLyrics(): Lyrics {
        synced?.let { lrc ->
            val lines = LrcParser.parse(lrc)
            if (lines.isNotEmpty()) return Lyrics.Synced(lines)
        }
        return plain?.let { Lyrics.Plain(it) } ?: Lyrics.NotFound
    }

    private suspend fun fetch(track: TrackEntity): LyricsEntity? {
        val result = api.find(
            track.primaryArtist.ifBlank { track.artists }, track.title, track.albumTitle, track.durationMs / 1000,
        ) ?: return null
        if (result.synced == null && result.plain == null) return null
        val entity = LyricsEntity(track.id, result.synced, result.plain, "lrclib")
        dao.upsert(entity)
        writeSidecar(track, entity)
        return entity
    }

    // ---- Archivos junto al audio ----

    private fun sidecar(track: TrackEntity, ext: String): File? =
        track.localPath?.let { File(it) }?.let { audio -> File(audio.parentFile, audio.nameWithoutExtension + ".$ext") }

    private suspend fun readSidecar(track: TrackEntity): Lyrics? = withContext(Dispatchers.IO) {
        sidecar(track, "lrc")?.takeIf { it.exists() }?.let { f ->
            val lines = LrcParser.parse(f.readText())
            if (lines.isNotEmpty()) return@withContext Lyrics.Synced(lines)
        }
        sidecar(track, "txt")?.takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }?.let { Lyrics.Plain(it) }
    }

    private suspend fun writeSidecar(track: TrackEntity, entity: LyricsEntity) = withContext(Dispatchers.IO) {
        runCatching {
            val synced = entity.synced
            if (synced != null) {
                val f = sidecar(track, "lrc") ?: return@runCatching
                if (!f.exists()) f.writeText(lrcHeader(track) + synced)
            } else if (entity.plain != null) {
                val f = sidecar(track, "txt") ?: return@runCatching
                if (!f.exists()) f.writeText(entity.plain)
            }
        }
    }

    private fun lrcHeader(t: TrackEntity) = buildString {
        appendLine("[ti:${t.title}]")
        appendLine("[ar:${t.artists}]")
        t.albumTitle?.let { appendLine("[al:$it]") }
        if (t.durationMs > 0) appendLine("[length:%d:%02d]".format(t.durationMs / 60000, (t.durationMs / 1000) % 60))
    }
}
