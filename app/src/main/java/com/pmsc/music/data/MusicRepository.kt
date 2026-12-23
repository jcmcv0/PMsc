package com.pmsc.music.data

import androidx.room.withTransaction
import com.pmsc.music.data.db.AlbumEntity
import com.pmsc.music.data.db.AppDatabase
import com.pmsc.music.data.db.ArtistEntity
import com.pmsc.music.data.db.LibraryAlbum
import com.pmsc.music.data.db.LibraryArtist
import com.pmsc.music.data.db.LibraryPlaylist
import com.pmsc.music.data.db.PlaylistEntity
import com.pmsc.music.data.db.PlaylistTrackEntity
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.data.model.MusicCollection
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import java.io.File

/** Punto único de acceso a la base de datos Room. */
class MusicRepository(val db: AppDatabase) {

    private val tracks = db.trackDao()
    private val albums = db.albumDao()
    private val artists = db.artistDao()
    private val playlists = db.playlistDao()

    /**
     * Guarda metadatos de canciones sin perder lo que ya se sabía localmente
     * (archivo descargado, video de YouTube asociado, álbum ya resuelto).
     */
    suspend fun saveTracks(items: List<TrackEntity>) {
        if (items.isEmpty()) return
        val existing = items.map { it.id }.chunked(500).flatMap { tracks.getByIds(it) }.associateBy { it.id }
        val merged = items.map { new ->
            val old = existing[new.id] ?: return@map new
            new.copy(
                youtubeId = new.youtubeId ?: old.youtubeId,
                localPath = old.localPath,
                fileFormat = old.fileFormat,
                bitrateKbps = old.bitrateKbps,
                fileSize = old.fileSize,
                downloadedAt = old.downloadedAt,
                addedAt = old.addedAt,
                albumId = new.albumId ?: old.albumId,
                albumTitle = new.albumTitle ?: old.albumTitle,
                trackNumber = new.trackNumber ?: old.trackNumber,
                discNumber = new.discNumber ?: old.discNumber,
                coverUrl = new.coverUrl ?: old.coverUrl,
                isrc = new.isrc ?: old.isrc,
                artistId = new.artistId ?: old.artistId,
            )
        }
        tracks.upsertAll(merged)
    }

    suspend fun saveAlbums(items: List<AlbumEntity>) {
        if (items.isNotEmpty()) albums.upsertAll(items)
    }

    suspend fun saveArtists(items: List<ArtistEntity>) {
        if (items.isNotEmpty()) artists.upsertAll(items.filter { it.name.isNotBlank() })
    }

    /**
     * Registra un álbum/playlist completo. Para playlists se guarda la lista entera con su orden,
     * aunque solo se descarguen algunas canciones.
     */
    suspend fun saveCollection(collection: MusicCollection, markDownloaded: Boolean) = db.withTransaction {
        saveArtists(collection.artists)
        saveAlbums(collection.albums)
        saveTracks(collection.tracks)
        collection.playlist?.let { p ->
            val old = playlists.get(p.id)
            playlists.upsert(
                p.copy(
                    trackCount = collection.tracks.size,
                    savedAt = old?.savedAt ?: p.savedAt,
                    downloadedAt = if (markDownloaded) System.currentTimeMillis() else old?.downloadedAt,
                )
            )
            playlists.replaceTracks(
                p.id,
                collection.tracks.mapIndexed { i, t -> PlaylistTrackEntity(p.id, i, t.id) },
            )
        }
    }

    suspend fun track(id: String): TrackEntity? = tracks.get(id)
    fun observeTrack(id: String): Flow<TrackEntity?> = tracks.observe(id)
    suspend fun tracksByIds(ids: List<String>): List<TrackEntity> {
        val map = ids.chunked(500).flatMap { tracks.getByIds(it) }.associateBy { it.id }
        return ids.mapNotNull { map[it] }
    }
    /** En bloques de 500: Android 8-10 limita a 999 parámetros por consulta SQLite. */
    fun observeTracksByIds(ids: List<String>): Flow<List<TrackEntity>> {
        val chunks = ids.chunked(500)
        if (chunks.isEmpty()) return flowOf(emptyList())
        return combine(chunks.map { tracks.observeByIds(it) }) { parts -> parts.flatMap { it } }
    }

    suspend fun album(id: String): AlbumEntity? = albums.get(id)
    fun observeAlbum(id: String) = albums.observe(id)
    suspend fun playlist(id: String): PlaylistEntity? = playlists.get(id)
    fun observePlaylist(id: String) = playlists.observe(id)

    suspend fun setYoutubeId(trackId: String, videoId: String) = tracks.setYoutubeId(trackId, videoId)

    suspend fun markDownloaded(trackId: String, file: File, format: String, bitrate: Int?) =
        tracks.setDownloaded(trackId, file.absolutePath, format, bitrate, file.length(), System.currentTimeMillis())

    suspend fun clearDownloaded(trackId: String) = tracks.setDownloaded(trackId, null, null, null, null, null)

    // ---- Edición de playlists ----

    /** Playlist creada en la app: aparece directo en Biblioteca. */
    suspend fun createPlaylist(name: String): PlaylistEntity {
        val p = PlaylistEntity(
            id = "local:playlist:" + java.util.UUID.randomUUID().toString(),
            name = name.trim(),
            description = null,
            owner = null,
            coverUrl = null,
            source = com.pmsc.music.data.db.Source.LOCAL,
            sourceUrl = null,
            trackCount = 0,
            downloadedAt = System.currentTimeMillis(),
        )
        playlists.upsert(p)
        return p
    }

    /** playlistId -> cuántas de [trackIds] contiene. */
    suspend fun playlistMembership(trackIds: List<String>): Map<String, Int> =
        trackIds.distinct().chunked(500).flatMap { playlists.membership(it) }
            .groupBy { it.playlistId }.mapValues { (_, v) -> v.sumOf { it.count } }

    suspend fun addToPlaylist(playlistId: String, trackIds: List<String>): Int = playlists.appendTracks(playlistId, trackIds)

    suspend fun removeFromPlaylist(playlistId: String, trackIds: List<String>) = db.withTransaction {
        trackIds.distinct().chunked(500).forEach { playlists.removeTracks(playlistId, it) }
        playlists.refreshCount(playlistId)
    }

    suspend fun deletePlaylist(playlistId: String) = playlists.deletePlaylist(playlistId)

    // ---- Biblioteca (solo lo descargado) ----
    fun libraryPlaylists(): Flow<List<LibraryPlaylist>> = playlists.observeLibraryPlaylists()
    fun libraryArtists(): Flow<List<LibraryArtist>> = tracks.observeLibraryArtists()
    fun libraryAlbums(): Flow<List<LibraryAlbum>> = albums.observeLibraryAlbums()
    fun libraryAlbumsByArtist(name: String) = albums.observeLibraryAlbumsByArtist(name)
    fun searchLibrary(q: String) = tracks.observeSearchDownloaded(q)
    fun albumTracks(albumId: String) = tracks.observeAlbumTracks(albumId)
    fun playlistTracks(playlistId: String) = tracks.observePlaylistTracks(playlistId)

    suspend fun getLibraryPlaylists() = playlists.getLibraryPlaylists()
    suspend fun getLibraryArtists() = tracks.getLibraryArtists()
    suspend fun getLibraryAlbums() = albums.getLibraryAlbums()
    suspend fun getLibraryAlbumsByArtist(name: String) = albums.getLibraryAlbumsByArtist(name)
    suspend fun getAlbumTracks(albumId: String) = tracks.getAlbumTracks(albumId)
    suspend fun getDownloadedAlbumTracks(albumId: String) = tracks.getDownloadedAlbumTracks(albumId)
    suspend fun getPlaylistTracks(playlistId: String) = tracks.getPlaylistTracks(playlistId)
    suspend fun getDownloadedByArtist(name: String) = tracks.getDownloadedByArtist(name)
    suspend fun getAllDownloaded() = tracks.getAllDownloaded()
    suspend fun searchDownloaded(q: String) = tracks.searchDownloaded(q)
}
