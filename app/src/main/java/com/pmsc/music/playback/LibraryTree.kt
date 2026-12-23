package com.pmsc.music.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.pmsc.music.data.MusicRepository
import com.pmsc.music.data.db.AlbumType
import com.pmsc.music.data.db.TrackEntity

/**
 * Árbol de navegación para Android Auto: solo contenido descargado (Biblioteca).
 *
 * IDs de nodos:   root | playlists | artists | albums | songs
 *                 playlist|<id> | artist|<nombre> | album|<id>
 * IDs reproducibles con contexto (al tocar una canción se encola todo su álbum/playlist):
 *                 ctx|<tipo>|<id>|<trackId>
 */
class LibraryTree(private val repo: MusicRepository) {

    companion object {
        const val ROOT = "root"
        /** Pestaña 1 de Android Auto: todo lo descargado. */
        const val LIBRARY = "library"
        /** Pestaña 2 de Android Auto: fila de reproducción actual (la arma PlaybackService). */
        const val NOW_PLAYING = "nowplaying"
        const val QUEUE_PREFIX = "queue|"
        private const val PLAYLISTS = "playlists"
        private const val ARTISTS = "artists"
        private const val ALBUMS = "albums"
        private const val SONGS = "songs"
        private const val SEP = "|"

        fun ctxId(type: String, id: String, trackId: String) = listOf("ctx", type, id, trackId).joinToString(SEP)
    }

    fun root(): MediaItem = browsableItem(ROOT, "PMsc")

    suspend fun children(parentId: String): List<MediaItem> {
        val parts = parentId.split(SEP, limit = 2)
        return when (parts[0]) {
            // Android Auto muestra los hijos de la raíz como pestañas.
            ROOT -> listOf(
                browsableItem(LIBRARY, "Biblioteca", mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED),
                browsableItem(NOW_PLAYING, "Reproductor", "Fila de reproducción", mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST),
            )
            LIBRARY -> listOf(
                browsableItem(PLAYLISTS, "Playlists", mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
                browsableItem(ARTISTS, "Artistas", mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS),
                browsableItem(ALBUMS, "Álbumes", mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
                browsableItem(SONGS, "Canciones", mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED),
            )
            PLAYLISTS -> repo.getLibraryPlaylists().map {
                browsableItem(
                    "playlist$SEP${it.playlist.id}", it.playlist.name, "${it.downloadedCount} canciones",
                    it.playlist.coverUrl, MediaMetadata.MEDIA_TYPE_PLAYLIST,
                )
            }
            ARTISTS -> repo.getLibraryArtists().map {
                browsableItem(
                    "artist$SEP${it.name}", it.name, "${it.trackCount} canciones",
                    it.pictureUrl ?: it.coverUrl, MediaMetadata.MEDIA_TYPE_ARTIST,
                )
            }
            ALBUMS -> repo.getLibraryAlbums().map { albumNode(it.album.id, it.album.title, it.album.artistName, it.album.coverUrl, it.album.type) }
            SONGS -> repo.getAllDownloaded().map { it.toMediaItem(ctxId("all", "-", it.id)) }
            "playlist" -> repo.getPlaylistTracks(parts[1]).filter { it.isDownloaded }
                .map { it.toMediaItem(ctxId("playlist", parts[1], it.id)) }
            "artist" -> repo.getLibraryAlbumsByArtist(parts[1]).map {
                albumNode(it.album.id, it.album.title, it.album.year ?: it.album.artistName, it.album.coverUrl, it.album.type)
            }
            "album" -> repo.getDownloadedAlbumTracks(parts[1]).map { it.toMediaItem(ctxId("album", parts[1], it.id)) }
            else -> emptyList()
        }
    }

    private fun albumNode(id: String, title: String, subtitle: String, cover: String?, type: String) =
        browsableItem(
            "album$SEP$id",
            title,
            if (AlbumType.isSingleLike(type)) "Sencillo · $subtitle" else subtitle,
            cover,
            MediaMetadata.MEDIA_TYPE_ALBUM,
        )

    /** Para un mediaId reproducible devuelve la cola completa y el índice inicial. */
    suspend fun expand(mediaId: String): Pair<List<TrackEntity>, Int>? {
        val parts = mediaId.split(SEP)
        if (parts.size != 4 || parts[0] != "ctx") return null
        val (_, type, id, trackId) = parts
        val list = when (type) {
            "album" -> repo.getDownloadedAlbumTracks(id)
            "playlist" -> repo.getPlaylistTracks(id).filter { it.isDownloaded }
            "artist" -> repo.getDownloadedByArtist(id)
            else -> repo.getAllDownloaded()
        }
        val index = list.indexOfFirst { it.id == trackId }.coerceAtLeast(0)
        return list to index
    }

    /** Devuelve el id de canción de un mediaId (con o sin contexto). */
    fun trackIdOf(mediaId: String): String =
        if (mediaId.startsWith("ctx$SEP")) mediaId.substringAfterLast(SEP) else mediaId

    suspend fun item(mediaId: String): MediaItem? {
        if (mediaId == ROOT) return root()
        val trackId = trackIdOf(mediaId)
        repo.track(trackId)?.let { return it.toMediaItem(mediaId) }
        return null
    }

    suspend fun search(query: String): List<MediaItem> =
        repo.searchDownloaded(query).map { it.toMediaItem(ctxId("all", "-", it.id)) }
}
