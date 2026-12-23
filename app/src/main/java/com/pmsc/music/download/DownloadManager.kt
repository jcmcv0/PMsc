package com.pmsc.music.download

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import androidx.core.content.ContextCompat
import com.pmsc.music.data.MetadataEnricher
import com.pmsc.music.data.MusicRepository
import com.pmsc.music.data.db.DownloadDao
import com.pmsc.music.data.db.DownloadEntity
import com.pmsc.music.data.db.DownloadStatus
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.data.model.MusicCollection
import com.pmsc.music.data.settings.AudioFormat
import com.pmsc.music.data.settings.SettingsRepository
import com.pmsc.music.engine.TagInfo
import com.pmsc.music.engine.YtDlpEngine
import com.pmsc.music.lyrics.LyricsRepository
import com.pmsc.music.util.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/** Cola de descargas persistida en Room; el trabajo lo ejecuta [DownloadService]. */
class DownloadManager(
    private val context: Context,
    private val repo: MusicRepository,
    private val dao: DownloadDao,
    private val engine: YtDlpEngine,
    private val enricher: MetadataEnricher,
    private val lyrics: LyricsRepository,
    private val settings: SettingsRepository,
    private val http: OkHttpClient,
) {
    /**
     * Registra el álbum/playlist en la base de datos y encola las canciones elegidas.
     * Las ya descargadas (con archivo existente) se omiten.
     */
    suspend fun enqueue(
        collection: MusicCollection,
        selectedIds: Set<String>,
        format: AudioFormat,
        bitrateKbps: Int?,
    ): Int {
        repo.saveCollection(collection, markDownloaded = true)
        settings.setAudioFormat(format, bitrateKbps)
        val stored = repo.tracksByIds(collection.tracks.map { it.id }.filter { it in selectedIds })
        val toQueue = stored.filter { t ->
            val alreadyHere = t.localPath?.let { File(it).exists() } == true
            !alreadyHere && dao.pendingForTrack(t.id) == 0
        }
        dao.insertAll(toQueue.map {
            DownloadEntity(
                trackId = it.id,
                collectionId = collection.id,
                format = format.name,
                bitrateKbps = if (format.hasBitrate) bitrateKbps else null,
            )
        })
        if (toQueue.isNotEmpty()) start()
        return toQueue.size
    }

    /**
     * Encola canciones sueltas (p. ej. al agregarlas a una playlist) con el formato y bitrate de
     * Configuración. Omite las ya descargadas o en cola. Devuelve cuántas se encolaron.
     */
    suspend fun enqueueTracks(trackIds: List<String>, collectionId: String?): Int {
        val s = settings.current()
        val stored = repo.tracksByIds(trackIds.distinct())
        val toQueue = stored.filter { t ->
            val alreadyHere = t.localPath?.let { File(it).exists() } == true
            !alreadyHere && dao.pendingForTrack(t.id) == 0
        }
        dao.insertAll(toQueue.map {
            DownloadEntity(
                trackId = it.id,
                collectionId = collectionId,
                format = s.audioFormat.name,
                bitrateKbps = if (s.audioFormat.hasBitrate) s.bitrateKbps else null,
            )
        })
        if (toQueue.isNotEmpty()) start()
        return toQueue.size
    }

    /**
     * Borra los archivos descargados (audio + letra .lrc/.txt) y los marca como solo en línea.
     * La canción sigue registrada en sus playlists y discos. Si la carpeta del disco queda sin
     * audio, se borra junto con su cover.jpg.
     */
    suspend fun deleteDownloads(tracks: List<TrackEntity>): Int = withContext(Dispatchers.IO) {
        var deleted = 0
        val touchedDirs = mutableSetOf<File>()
        tracks.filter { it.localPath != null }.forEach { t ->
            val audio = File(t.localPath!!)
            listOf("lrc", "txt").forEach { File(audio.parentFile, audio.nameWithoutExtension + ".$it").delete() }
            if (!audio.exists() || audio.delete()) {
                deleted++
                audio.parentFile?.let { touchedDirs += it }
                MediaScannerConnection.scanFile(context, arrayOf(audio.absolutePath), null, null)
            }
            repo.clearDownloaded(t.id)
        }
        touchedDirs.forEach { dir ->
            val remaining = dir.listFiles()?.filter { it.name != "cover.jpg" }.orEmpty()
            if (remaining.isEmpty()) {
                File(dir, "cover.jpg").delete()
                dir.delete()
                dir.parentFile?.let { artistDir -> if (artistDir.listFiles()?.isEmpty() == true) artistDir.delete() }
            }
        }
        deleted
    }

    fun start() {
        ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
    }

    suspend fun retryFailed() { dao.retryFailed(); start() }
    suspend fun cancelQueued() = dao.cancelQueued()
    fun observePending(): Flow<Int> = dao.observePendingCount()
    fun observeForTracks(ids: List<String>): Flow<List<DownloadEntity>> {
        val chunks = ids.chunked(500)
        if (chunks.isEmpty()) return flowOf(emptyList())
        return combine(chunks.map { dao.observeLatestForTracks(it) }) { parts -> parts.flatMap { it } }
    }

    /** Ejecuta una descarga completa. Lo llama [DownloadService]. */
    suspend fun process(task: DownloadEntity) {
        val workDir = File(context.cacheDir, "downloads")
        try {
            var track = repo.track(task.trackId) ?: throw IOException("Canción no encontrada en la base de datos")

            // 1) Álbum/sencillo al que pertenece y número de pista.
            track = enricher.ensureAlbum(track)
            val album = track.albumId?.let { repo.album(it) }

            // 2) Video de YouTube del que se sacará el audio.
            val videoId = track.youtubeId?.takeIf { YtDlpEngine.isVideoId(it) }
                ?: engine.findVideoId(track.primaryArtist.ifBlank { track.artists }, track.title, track.durationMs)
                    ?.also { repo.setYoutubeId(track.id, it) }
                ?: throw IOException("No se encontró la canción en YouTube")

            // 3) Descargar + convertir + etiquetar.
            val format = AudioFormat.valueOf(task.format)
            var lastSaved = 0f
            val tmp = engine.download(
                videoId = videoId,
                tags = TagInfo(
                    title = track.title,
                    artists = track.artists,
                    albumArtist = album?.artistName?.ifBlank { null } ?: track.primaryArtist,
                    album = track.albumTitle,
                    trackNumber = track.trackNumber,
                    discNumber = track.discNumber,
                    releaseDate = album?.releaseDate,
                    coverUrl = album?.coverUrl ?: track.coverUrl,
                ),
                format = format,
                bitrateKbps = task.bitrateKbps,
                workDir = workDir,
            ) { p ->
                if (p - lastSaved >= 2f || p >= 100f) {
                    lastSaved = p
                    kotlinx.coroutines.runBlocking { dao.setProgress(task.id, (p / 100f).coerceIn(0f, 1f)) }
                }
            }

            // 4) Mover a raíz/Artista/Álbum/NN - Título.ext
            val root = settings.current().downloadDir
            val target = Storage.targetFile(root, track, tmp.extension.lowercase())
            withContext(Dispatchers.IO) {
                target.parentFile?.mkdirs()
                if (target.exists()) target.delete()
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
                (album?.coverUrl ?: track.coverUrl)?.let { saveCover(it, File(target.parentFile, "cover.jpg")) }
            }
            MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), null, null)
            repo.markDownloaded(track.id, target, tmp.extension.lowercase(), task.bitrateKbps)
            dao.setProgress(task.id, 1f)
            dao.setStatus(task.id, DownloadStatus.DONE)

            // 5) Letra para uso sin conexión: Room + archivo .lrc/.txt junto al audio.
            runCatching { lyrics.saveForOffline(repo.track(track.id) ?: track) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            dao.setStatus(task.id, DownloadStatus.QUEUED)
            throw e
        } catch (e: Throwable) {
            dao.setStatus(task.id, DownloadStatus.FAILED, e.message?.take(300) ?: e.javaClass.simpleName)
        }
    }

    private fun saveCover(url: String, file: File) {
        if (file.exists() && file.length() > 0) return
        runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (resp.isSuccessful) file.outputStream().use { resp.body.byteStream().copyTo(it) }
            }
        }
    }
}
