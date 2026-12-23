package com.pmsc.music.export

import android.content.Context
import android.net.Uri
import androidx.sqlite.db.SimpleSQLiteQuery
import com.pmsc.music.data.MusicRepository
import com.pmsc.music.data.db.AppDatabase
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.data.settings.SettingsRepository
import com.pmsc.music.util.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant

class Exporter(
    private val context: Context,
    private val repo: MusicRepository,
    private val settings: SettingsRepository,
) {
    private val pretty = Json { prettyPrint = true }

    /** Exporta una playlist a <carpeta>/data/<nombre>.json y devuelve el archivo. */
    suspend fun exportPlaylist(playlistId: String): File {
        val p = repo.playlist(playlistId) ?: error("Playlist no encontrada")
        val tracks = repo.getPlaylistTracks(playlistId)
        val json = buildJsonObject {
            put("type", "playlist")
            put("id", p.id)
            put("name", p.name)
            p.description?.let { put("description", it) }
            p.owner?.let { put("owner", it) }
            put("source", p.source)
            p.sourceUrl?.let { put("sourceUrl", it) }
            p.coverUrl?.let { put("coverUrl", it) }
            put("trackCount", tracks.size)
            put("exportedAt", Instant.now().toString())
            put("tracks", tracksJson(tracks))
        }
        return write("playlist_${p.name}", json)
    }

    /** Exporta un álbum/sencillo (orden oficial) a <carpeta>/data/<artista - álbum>.json */
    suspend fun exportAlbum(albumId: String): File {
        val a = repo.album(albumId) ?: error("Álbum no encontrado")
        val tracks = repo.getAlbumTracks(albumId)
        val json = buildJsonObject {
            put("type", a.type)
            put("id", a.id)
            put("title", a.title)
            put("artist", a.artistName)
            a.releaseDate?.let { put("releaseDate", it) }
            put("source", a.source)
            a.sourceUrl?.let { put("sourceUrl", it) }
            a.coverUrl?.let { put("coverUrl", it) }
            put("totalTracks", a.totalTracks)
            put("exportedAt", Instant.now().toString())
            put("tracks", tracksJson(tracks))
        }
        return write("album_${a.artistName} - ${a.title}", json)
    }

    private fun tracksJson(tracks: List<TrackEntity>): JsonArray = buildJsonArray {
        tracks.forEachIndexed { i, t ->
            add(buildJsonObject {
                put("position", i + 1)
                put("id", t.id)
                put("title", t.title)
                put("artists", t.artists)
                put("albumArtist", t.primaryArtist)
                t.albumId?.let { put("albumId", it) }
                t.albumTitle?.let { put("album", it) }
                t.trackNumber?.let { put("trackNumber", it) }
                t.discNumber?.let { put("discNumber", it) }
                put("durationMs", t.durationMs)
                t.isrc?.let { put("isrc", it) }
                t.youtubeId?.let { put("youtubeId", it) }
                put("downloaded", t.isDownloaded)
                t.localPath?.let { put("file", it) }
                t.fileFormat?.let { put("format", it) }
                t.bitrateKbps?.let { put("bitrateKbps", it) }
            })
        }
    }

    private suspend fun write(name: String, json: JsonObject): File = withContext(Dispatchers.IO) {
        val dir = settings.current().dataDir.apply { mkdirs() }
        val file = File(dir, Storage.sanitize(name) + ".json")
        file.writeText(pretty.encodeToString(JsonObject.serializer(), json))
        file
    }

    /** Copia la base de datos (.sqlite) al destino elegido por el usuario. */
    suspend fun exportDatabase(target: Uri) = withContext(Dispatchers.IO) {
        // Volcar el WAL al archivo principal para que la copia esté completa.
        repo.db.openHelper.writableDatabase.query(SimpleSQLiteQuery("PRAGMA wal_checkpoint(FULL)")).use { it.moveToFirst() }
        val dbFile = context.getDatabasePath(AppDatabase.NAME)
        context.contentResolver.openOutputStream(target, "w")?.use { out ->
            dbFile.inputStream().use { it.copyTo(out) }
        } ?: error("No se pudo abrir el destino")
    }
}
