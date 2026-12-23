package com.pmsc.music.data.db

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Identificadores (prefijo = origen):
 *  - Canciones:  "dz:<id>" (Deezer), "sp:<id>" (Spotify), "yt:<videoId>" (YouTube)
 *  - Álbumes:    "dz:album:<id>", "sp:album:<id>", "yt:album:<playlistId>", "single:<trackId>"
 *  - Artistas:   "dz:artist:<id>", "sp:artist:<id>"
 *  - Playlists:  "sp:playlist:<id>", "yt:playlist:<id>"
 */
object Source {
    const val DEEZER = "deezer"
    const val SPOTIFY = "spotify"
    const val YOUTUBE = "youtube"
    const val LOCAL = "local"
}

object AlbumType {
    const val ALBUM = "album"
    const val SINGLE = "single"
    const val EP = "ep"
    const val COMPILATION = "compilation"

    fun isSingleLike(type: String) = type == SINGLE || type == EP
}

@Entity(tableName = "artists", indices = [Index("name")])
data class ArtistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val pictureUrl: String?,
    val source: String,
)

@Entity(tableName = "albums", indices = [Index("artistName")])
data class AlbumEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artistId: String?,
    val artistName: String,
    val coverUrl: String?,
    /** yyyy-MM-dd, yyyy-MM o yyyy */
    val releaseDate: String?,
    val type: String,
    val totalTracks: Int,
    val source: String,
    val sourceUrl: String?,
) {
    val year: String? get() = releaseDate?.take(4)
}

@Entity(
    tableName = "tracks",
    indices = [Index("albumId"), Index("primaryArtist"), Index("localPath"), Index("youtubeId")],
)
data class TrackEntity(
    @PrimaryKey val id: String,
    val title: String,
    /** Todos los artistas para mostrar: "A, B" */
    val artists: String,
    /** Artista principal: se usa para carpetas y la pestaña Artistas */
    val primaryArtist: String,
    val artistId: String?,
    val albumId: String?,
    val albumTitle: String?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val durationMs: Long,
    val coverUrl: String?,
    val isrc: String?,
    val source: String,
    /** Video de YouTube/YouTube Music del que se obtiene el audio */
    val youtubeId: String?,
    /** Ruta absoluta del archivo descargado; null = solo en línea */
    val localPath: String? = null,
    val fileFormat: String? = null,
    val bitrateKbps: Int? = null,
    val fileSize: Long? = null,
    val downloadedAt: Long? = null,
    val addedAt: Long = System.currentTimeMillis(),
) {
    val isDownloaded: Boolean get() = localPath != null
}

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String?,
    val owner: String?,
    val coverUrl: String?,
    val source: String,
    val sourceUrl: String?,
    val trackCount: Int,
    val savedAt: Long = System.currentTimeMillis(),
    /** No nulo cuando el usuario descargó (total o parcialmente) la playlist */
    val downloadedAt: Long? = null,
)

/** Orden y contenido completo de la playlist, aunque no todas las canciones estén descargadas. */
@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "position"],
    indices = [Index("trackId")],
)
data class PlaylistTrackEntity(
    val playlistId: String,
    val position: Int,
    val trackId: String,
)

@Entity(tableName = "lyrics")
data class LyricsEntity(
    @PrimaryKey val trackId: String,
    /** Formato LRC: "[mm:ss.xx] línea" */
    val synced: String?,
    val plain: String?,
    val source: String,
    val fetchedAt: Long = System.currentTimeMillis(),
)

object DownloadStatus {
    const val QUEUED = "queued"
    const val RUNNING = "running"
    const val DONE = "done"
    const val FAILED = "failed"
    const val CANCELED = "canceled"
}

@Entity(tableName = "downloads", indices = [Index("trackId"), Index("status")])
data class DownloadEntity(
    @androidx.room.PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: String,
    /** Álbum/playlist desde la que se pidió la descarga */
    val collectionId: String?,
    val format: String,
    val bitrateKbps: Int?,
    val status: String = DownloadStatus.QUEUED,
    val progress: Float = 0f,
    val message: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

// ---- Resultados de consultas ----

data class LibraryArtist(
    val name: String,
    val trackCount: Int,
    val albumCount: Int,
    val pictureUrl: String?,
    val coverUrl: String?,
)

data class LibraryAlbum(
    @Embedded val album: AlbumEntity,
    val downloadedCount: Int,
)

/** Una descarga con los datos de su canción, para la pestaña Descargas. */
data class DownloadItem(
    val id: Long,
    val trackId: String,
    val collectionId: String?,
    val status: String,
    val progress: Float,
    val message: String?,
    val createdAt: Long,
    val title: String?,
    val artists: String?,
    val coverUrl: String?,
)

/** Cuántas de las canciones consultadas contiene cada playlist. */
data class PlaylistMembership(val playlistId: String, val count: Int)

data class LibraryPlaylist(
    @Embedded val playlist: PlaylistEntity,
    val downloadedCount: Int,
)
