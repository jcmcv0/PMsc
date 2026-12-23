package com.pmsc.music.engine

import android.content.Context
import android.net.Uri
import android.util.Log
import com.pmsc.music.data.remote.AppJson
import com.pmsc.music.data.remote.a
import com.pmsc.music.data.remote.l
import com.pmsc.music.data.remote.o
import com.pmsc.music.data.remote.objects
import com.pmsc.music.data.remote.s
import com.pmsc.music.data.settings.AudioFormat
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.net.URLEncoder
import java.util.UUID

data class StreamInfo(val url: String, val headers: Map<String, String>, val expiresAt: Long) {
    val isValid: Boolean get() = System.currentTimeMillis() < expiresAt - 60_000
}

data class YtEntry(
    val id: String,
    val title: String,
    /** Artista según los metadatos de YouTube Music; null si el video no los trae. */
    val artist: String?,
    val album: String?,
    val durationMs: Long?,
    val thumbnail: String?,
    /** Canal que subió el video (puede ser un usuario cualquiera, no el artista). */
    val channel: String? = null,
)

/** Metadatos que se escriben en las etiquetas del archivo descargado. */
data class TagInfo(
    val title: String,
    val artists: String,
    val albumArtist: String,
    val album: String?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val releaseDate: String?,
    val coverUrl: String?,
)

/**
 * Envoltorio de yt-dlp (youtubedl-android). Es el "motor de descarga": se usa para leer enlaces de
 * YouTube, buscar la versión de audio de una canción, obtener el stream para reproducir en línea y
 * descargar/convertir con ffmpeg. yt-dlp se puede actualizar desde Configuración sin recompilar la app.
 */
class YtDlpEngine(private val context: Context, scope: CoroutineScope) {

    private val ready = CompletableDeferred<Unit>()
    private val ytdl get() = YoutubeDL.getInstance()

    init {
        scope.launch(Dispatchers.IO) {
            try {
                ytdl.init(context)
                FFmpeg.getInstance().init(context)
                ready.complete(Unit)
            } catch (e: Throwable) {
                Log.e(TAG, "No se pudo inicializar yt-dlp", e)
                ready.completeExceptionally(e)
            }
        }
    }

    suspend fun awaitReady() = ready.await()

    private suspend fun run(
        request: YoutubeDLRequest,
        onProgress: ((Float) -> Unit)? = null,
    ): String {
        awaitReady()
        val processId = UUID.randomUUID().toString()
        try {
            val response = runInterruptible(Dispatchers.IO) {
                ytdl.execute(request, processId) { progress, _, _ -> onProgress?.invoke(progress) }
            }
            return response.out
        } catch (e: CancellationException) {
            ytdl.destroyProcessById(processId)
            throw e
        }
    }

    private suspend fun dumpJson(url: String, vararg options: Pair<String, String?>): JsonObject {
        val req = YoutubeDLRequest(url).apply {
            addOption("-J")
            addOption("--no-warnings")
            options.forEach { (k, v) -> if (v == null) addOption(k) else addOption(k, v) }
        }
        val out = run(req)
        return AppJson.parseToJsonElement(out) as JsonObject
    }

    // ---------------- Lectura de enlaces de YouTube ----------------

    data class YtCollection(
        val id: String,
        val isPlaylist: Boolean,
        val title: String,
        val uploader: String?,
        val thumbnail: String?,
        val entries: List<YtEntry>,
    )

    suspend fun readUrl(url: String): YtCollection {
        val json = dumpJson(url, "--flat-playlist" to null)
        return if (json.s("_type") == "playlist") {
            // Se omiten videos privados o eliminados que siguen listados en la playlist.
            val entries = json.a("entries").objects().mapNotNull { it.toEntry() }
                .filterNot { it.title.matches(Regex("""\[(Private|Deleted) video]|\[Video (privado|eliminado)]""", RegexOption.IGNORE_CASE)) }
            YtCollection(
                id = json.s("id").orEmpty(),
                isPlaylist = true,
                title = json.s("title").orEmpty(),
                uploader = cleanArtist(json.s("channel") ?: json.s("uploader")),
                thumbnail = bestThumbnail(json),
                entries = entries,
            )
        } else {
            // Video suelto: pedir info completa para obtener artista/álbum de YouTube Music.
            val full = runCatching { dumpJson(url, "--no-playlist" to null) }.getOrDefault(json)
            val entry = full.toEntry() ?: throw YoutubeDLException("No se pudo leer el video")
            YtCollection(entry.id, false, entry.title, entry.artist ?: entry.channel, entry.thumbnail, listOf(entry))
        }
    }

    private fun JsonObject.toEntry(): YtEntry? {
        val id = s("id") ?: return null
        val artist = s("artist") ?: a("artists")?.firstOrNull()?.let { (it as? JsonPrimitive)?.content }
        return YtEntry(
            id = id,
            title = s("track") ?: s("title").orEmpty(),
            artist = artist,
            album = s("album"),
            durationMs = l("duration")?.times(1000),
            thumbnail = bestThumbnail(this),
            channel = cleanArtist(s("channel") ?: s("uploader")),
        )
    }

    private fun bestThumbnail(json: JsonObject): String? =
        json.s("thumbnail") ?: json.a("thumbnails").objects().maxByOrNull { (it.l("width") ?: 0L) }.s("url")

    // ---------------- Búsqueda de la versión de audio ----------------

    /**
     * Busca la canción en YouTube Music (sección Canciones) y elige el resultado con duración más
     * parecida. Si falla, recurre a la búsqueda normal de YouTube.
     */
    suspend fun findVideoId(artist: String, title: String, durationMs: Long?): String? {
        val query = "$artist $title".trim()
        val musicUrl = "https://music.youtube.com/search?q=${URLEncoder.encode(query, "UTF-8")}#songs"
        val candidates = runCatching { searchEntries(musicUrl) }.getOrDefault(emptyList())
            .ifEmpty { runCatching { searchEntries("ytsearch5:$query audio") }.getOrDefault(emptyList()) }
        if (candidates.isEmpty()) return null
        if (durationMs == null || durationMs <= 0) return candidates.first().id
        val close = candidates.filter { it.durationMs != null && kotlin.math.abs(it.durationMs - durationMs) <= 15_000 }
        return (close.minByOrNull { kotlin.math.abs(it.durationMs!! - durationMs) } ?: candidates.first()).id
    }

    /** Solo videos: se descartan radios/mixes ("RDAMVM…"), playlists y canales de los resultados. */
    private suspend fun searchEntries(url: String): List<YtEntry> =
        dumpJson(url, "--flat-playlist" to null, "--playlist-end" to "10")
            .a("entries").objects().mapNotNull { it.toEntry() }
            .filter { isVideoId(it.id) }
            .take(5)

    // ---------------- Stream en línea ----------------

    suspend fun resolveStream(videoId: String): StreamInfo {
        val json = dumpJson(watchUrl(videoId), "-f" to "bestaudio/best", "--no-playlist" to null)
        val url = json.s("url") ?: json.a("requested_formats").objects().firstOrNull().s("url")
            ?: throw YoutubeDLException("Sin URL de audio")
        val headers = json.o("http_headers")?.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.content?.let { k to it }
        }?.toMap().orEmpty()
        val expire = Uri.parse(url).getQueryParameter("expire")?.toLongOrNull()?.times(1000)
            ?: (System.currentTimeMillis() + 5 * 3600_000L)
        return StreamInfo(url, headers, expire)
    }

    // ---------------- Descarga ----------------

    /**
     * Descarga el audio del video, lo convierte al formato pedido y escribe etiquetas + portada.
     * Truco: se obtiene el info.json del video, se reemplazan los metadatos por los del catálogo
     * (título, artista, álbum, nº de pista, portada del disco) y se descarga con --load-info-json.
     * Devuelve el archivo resultante dentro de [workDir].
     */
    suspend fun download(
        videoId: String,
        tags: TagInfo,
        format: AudioFormat,
        bitrateKbps: Int?,
        workDir: File,
        onProgress: (Float) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        workDir.mkdirs()
        val base = "dl_${videoId}_${System.nanoTime()}"
        val info = dumpJson(watchUrl(videoId), "--no-playlist" to null)
        val patched = patchInfo(info, tags)
        val infoFile = File(workDir, "$base.info.json").apply { writeText(patched.toString()) }

        val req = YoutubeDLRequest(emptyList<String>()).apply {
            addOption("--load-info-json", infoFile.absolutePath)
            addOption("-f", "bestaudio/best")
            addOption("-x")
            if (format.extension != null) addOption("--audio-format", format.extension)
            addOption("--audio-quality", if (format.hasBitrate && bitrateKbps != null) "${bitrateKbps}K" else "0")
            addOption("--embed-metadata")
            if (tags.coverUrl != null) {
                addOption("--embed-thumbnail")
                addOption("--convert-thumbnails", "jpg")
            }
            addOption("--no-mtime")
            addOption("--no-warnings")
            addOption("-o", File(workDir, "$base.%(ext)s").absolutePath)
        }

        val error = try {
            run(req, onProgress)
            null
        } catch (e: YoutubeDLException) {
            e
        }
        infoFile.delete()
        val result = workDir.listFiles { f ->
            f.name.startsWith("$base.") && f.extension.lowercase() !in setOf("json", "jpg", "webp", "png", "part", "ytdl")
        }?.maxByOrNull { it.length() }
        workDir.listFiles { f -> f.name.startsWith("$base.") && f != result }?.forEach { it.delete() }
        when {
            // Si falló solo la incrustación de portada, el audio igual quedó listo.
            result != null && result.length() > 0 -> result
            error != null -> throw error
            else -> throw YoutubeDLException("yt-dlp no generó el archivo")
        }
    }

    private fun patchInfo(info: JsonObject, tags: TagInfo): JsonObject {
        val dateCompact = tags.releaseDate?.replace("-", "")?.let {
            when (it.length) {
                8 -> it
                6 -> it + "01"
                4 -> it + "0101"
                else -> null
            }
        }
        val artistList = tags.artists.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val override = buildJsonObject {
            put("title", tags.title)
            put("track", tags.title)
            put("artist", tags.artists)
            put("artists", JsonArray(artistList.map { JsonPrimitive(it) }))
            put("album_artist", tags.albumArtist)
            put("album_artists", JsonArray(listOf(JsonPrimitive(tags.albumArtist))))
            put("creator", tags.artists)
            put("uploader", tags.albumArtist)
            tags.album?.let { put("album", it) }
            tags.trackNumber?.let { put("track_number", it) }
            tags.discNumber?.let { put("disc_number", it) }
            tags.releaseDate?.take(4)?.toIntOrNull()?.let { put("release_year", it) }
            dateCompact?.let { put("release_date", it); put("upload_date", it) }
            put("description", "")
            tags.coverUrl?.let { cover ->
                put("thumbnail", cover)
                put("thumbnails", JsonArray(listOf(buildJsonObject {
                    put("url", cover)
                    put("id", "cover")
                    put("preference", 100)
                })))
            }
        }
        val drop = setOf("chapters", "requested_downloads", "comments", "subtitles", "automatic_captions")
        return JsonObject(info.filterKeys { it !in drop } + override)
    }

    // ---------------- Mantenimiento ----------------

    suspend fun version(): String? = runCatching {
        awaitReady()
        ytdl.versionName(context) ?: ytdl.version(context)
    }.getOrNull()

    /** Actualiza el binario de yt-dlp. Devuelve true si se instaló una versión nueva. */
    suspend fun update(nightly: Boolean): Boolean = withContext(Dispatchers.IO) {
        awaitReady()
        val channel = if (nightly) YoutubeDL.UpdateChannel.NIGHTLY else YoutubeDL.UpdateChannel.STABLE
        ytdl.updateYoutubeDL(context, channel) == YoutubeDL.UpdateStatus.DONE
    }

    companion object {
        private const val TAG = "YtDlpEngine"

        fun watchUrl(videoId: String) = "https://music.youtube.com/watch?v=$videoId"

        fun cleanArtist(name: String?): String? =
            name?.removeSuffix(" - Topic")?.removeSuffix(" - Tema")?.removeSuffix("VEVO")?.trim()?.takeIf { it.isNotBlank() }

        private val videoIdRegex = Regex("^[A-Za-z0-9_-]{11}$")

        /** Los IDs de video de YouTube tienen 11 caracteres; los de radios/playlists no. */
        fun isVideoId(id: String?): Boolean = id != null && videoIdRegex.matches(id)

        private val ytRegex = Regex("""(youtube\.com|youtu\.be|music\.youtube\.com)/""")
        fun isYoutubeUrl(text: String) = ytRegex.containsMatchIn(text)
    }
}
