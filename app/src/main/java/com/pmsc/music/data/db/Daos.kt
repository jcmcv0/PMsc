package com.pmsc.music.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ArtistDao {
    @Upsert
    suspend fun upsertAll(items: List<ArtistEntity>)

    @Query("SELECT * FROM artists WHERE id = :id")
    suspend fun get(id: String): ArtistEntity?
}

@Dao
interface AlbumDao {
    @Upsert
    suspend fun upsertAll(items: List<AlbumEntity>)

    @Query("SELECT * FROM albums WHERE id = :id")
    suspend fun get(id: String): AlbumEntity?

    @Query("SELECT * FROM albums WHERE id = :id")
    fun observe(id: String): Flow<AlbumEntity?>

    @Query(
        """
        SELECT al.*, COUNT(t.id) AS downloadedCount FROM albums al
        JOIN tracks t ON t.albumId = al.id AND t.localPath IS NOT NULL
        GROUP BY al.id ORDER BY al.title COLLATE NOCASE
        """
    )
    fun observeLibraryAlbums(): Flow<List<LibraryAlbum>>

    @Query(
        """
        SELECT al.*, COUNT(t.id) AS downloadedCount FROM albums al
        JOIN tracks t ON t.albumId = al.id AND t.localPath IS NOT NULL
        WHERE t.primaryArtist = :artist COLLATE NOCASE
        GROUP BY al.id ORDER BY al.releaseDate DESC, al.title COLLATE NOCASE
        """
    )
    fun observeLibraryAlbumsByArtist(artist: String): Flow<List<LibraryAlbum>>

    @Query(
        """
        SELECT al.*, COUNT(t.id) AS downloadedCount FROM albums al
        JOIN tracks t ON t.albumId = al.id AND t.localPath IS NOT NULL
        GROUP BY al.id ORDER BY al.title COLLATE NOCASE
        """
    )
    suspend fun getLibraryAlbums(): List<LibraryAlbum>

    @Query(
        """
        SELECT al.*, COUNT(t.id) AS downloadedCount FROM albums al
        JOIN tracks t ON t.albumId = al.id AND t.localPath IS NOT NULL
        WHERE t.primaryArtist = :artist COLLATE NOCASE
        GROUP BY al.id ORDER BY al.releaseDate DESC, al.title COLLATE NOCASE
        """
    )
    suspend fun getLibraryAlbumsByArtist(artist: String): List<LibraryAlbum>
}

@Dao
interface TrackDao {
    @Upsert
    suspend fun upsertAll(items: List<TrackEntity>)

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun get(id: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE id = :id")
    fun observe(id: String): Flow<TrackEntity?>

    @Query("SELECT * FROM tracks WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE id IN (:ids)")
    fun observeByIds(ids: List<String>): Flow<List<TrackEntity>>

    @Query("UPDATE tracks SET youtubeId = :youtubeId WHERE id = :id")
    suspend fun setYoutubeId(id: String, youtubeId: String)

    @Query(
        """
        UPDATE tracks SET localPath = :path, fileFormat = :format, bitrateKbps = :bitrate,
        fileSize = :size, downloadedAt = :at WHERE id = :id
        """
    )
    suspend fun setDownloaded(id: String, path: String?, format: String?, bitrate: Int?, size: Long?, at: Long?)

    @Query(
        """
        SELECT * FROM tracks WHERE albumId = :albumId
        ORDER BY COALESCE(discNumber, 1), COALESCE(trackNumber, 9999), title COLLATE NOCASE
        """
    )
    fun observeAlbumTracks(albumId: String): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT * FROM tracks WHERE albumId = :albumId AND localPath IS NOT NULL
        ORDER BY COALESCE(discNumber, 1), COALESCE(trackNumber, 9999), title COLLATE NOCASE
        """
    )
    suspend fun getDownloadedAlbumTracks(albumId: String): List<TrackEntity>

    @Query(
        """
        SELECT * FROM tracks WHERE albumId = :albumId
        ORDER BY COALESCE(discNumber, 1), COALESCE(trackNumber, 9999), title COLLATE NOCASE
        """
    )
    suspend fun getAlbumTracks(albumId: String): List<TrackEntity>

    @Query(
        """
        SELECT t.* FROM playlist_tracks pt JOIN tracks t ON t.id = pt.trackId
        WHERE pt.playlistId = :playlistId ORDER BY pt.position
        """
    )
    fun observePlaylistTracks(playlistId: String): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT t.* FROM playlist_tracks pt JOIN tracks t ON t.id = pt.trackId
        WHERE pt.playlistId = :playlistId ORDER BY pt.position
        """
    )
    suspend fun getPlaylistTracks(playlistId: String): List<TrackEntity>

    @Query(
        """
        SELECT * FROM tracks WHERE localPath IS NOT NULL AND primaryArtist = :artist COLLATE NOCASE
        ORDER BY albumTitle COLLATE NOCASE, COALESCE(discNumber, 1), COALESCE(trackNumber, 9999)
        """
    )
    suspend fun getDownloadedByArtist(artist: String): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE localPath IS NOT NULL ORDER BY title COLLATE NOCASE")
    suspend fun getAllDownloaded(): List<TrackEntity>

    @Query(
        """
        SELECT * FROM tracks WHERE localPath IS NOT NULL AND (
            title LIKE '%' || :q || '%' OR artists LIKE '%' || :q || '%' OR albumTitle LIKE '%' || :q || '%'
        ) ORDER BY title COLLATE NOCASE LIMIT 200
        """
    )
    fun observeSearchDownloaded(q: String): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT * FROM tracks WHERE localPath IS NOT NULL AND (
            title LIKE '%' || :q || '%' OR artists LIKE '%' || :q || '%' OR albumTitle LIKE '%' || :q || '%'
        ) ORDER BY title COLLATE NOCASE LIMIT 100
        """
    )
    suspend fun searchDownloaded(q: String): List<TrackEntity>

    @Query(
        """
        SELECT primaryArtist AS name, COUNT(*) AS trackCount, COUNT(DISTINCT albumId) AS albumCount,
            (SELECT a.pictureUrl FROM artists a WHERE a.name = t.primaryArtist COLLATE NOCASE
                AND a.pictureUrl IS NOT NULL LIMIT 1) AS pictureUrl,
            MAX(coverUrl) AS coverUrl
        FROM tracks t WHERE localPath IS NOT NULL
        GROUP BY primaryArtist COLLATE NOCASE ORDER BY primaryArtist COLLATE NOCASE
        """
    )
    fun observeLibraryArtists(): Flow<List<LibraryArtist>>

    @Query(
        """
        SELECT primaryArtist AS name, COUNT(*) AS trackCount, COUNT(DISTINCT albumId) AS albumCount,
            (SELECT a.pictureUrl FROM artists a WHERE a.name = t.primaryArtist COLLATE NOCASE
                AND a.pictureUrl IS NOT NULL LIMIT 1) AS pictureUrl,
            MAX(coverUrl) AS coverUrl
        FROM tracks t WHERE localPath IS NOT NULL
        GROUP BY primaryArtist COLLATE NOCASE ORDER BY primaryArtist COLLATE NOCASE
        """
    )
    suspend fun getLibraryArtists(): List<LibraryArtist>
}

@Dao
interface PlaylistDao {
    @Upsert
    suspend fun upsert(item: PlaylistEntity)

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun get(id: String): PlaylistEntity?

    @Query("SELECT * FROM playlists WHERE id = :id")
    fun observe(id: String): Flow<PlaylistEntity?>

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun clearTracks(playlistId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTracks(items: List<PlaylistTrackEntity>)

    @Transaction
    suspend fun replaceTracks(playlistId: String, items: List<PlaylistTrackEntity>) {
        clearTracks(playlistId)
        insertTracks(items)
    }

    @Query(
        """
        SELECT p.*, (SELECT COUNT(*) FROM playlist_tracks pt JOIN tracks t ON t.id = pt.trackId
            WHERE pt.playlistId = p.id AND t.localPath IS NOT NULL) AS downloadedCount
        FROM playlists p WHERE p.downloadedAt IS NOT NULL ORDER BY p.name COLLATE NOCASE
        """
    )
    fun observeLibraryPlaylists(): Flow<List<LibraryPlaylist>>

    @Query(
        """
        SELECT p.*, (SELECT COUNT(*) FROM playlist_tracks pt JOIN tracks t ON t.id = pt.trackId
            WHERE pt.playlistId = p.id AND t.localPath IS NOT NULL) AS downloadedCount
        FROM playlists p WHERE p.downloadedAt IS NOT NULL ORDER BY p.name COLLATE NOCASE
        """
    )
    suspend fun getLibraryPlaylists(): List<LibraryPlaylist>

    // ---- Edición manual de playlists ----

    @Query(
        """
        SELECT playlistId, COUNT(DISTINCT trackId) AS count FROM playlist_tracks
        WHERE trackId IN (:trackIds) GROUP BY playlistId
        """
    )
    suspend fun membership(trackIds: List<String>): List<PlaylistMembership>

    @Query("SELECT trackId FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun trackIds(playlistId: String): List<String>

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun maxPosition(playlistId: String): Int

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackId IN (:trackIds)")
    suspend fun removeTracks(playlistId: String, trackIds: List<String>)

    @Query("UPDATE playlists SET trackCount = (SELECT COUNT(*) FROM playlist_tracks WHERE playlistId = :playlistId) WHERE id = :playlistId")
    suspend fun refreshCount(playlistId: String)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylistRow(playlistId: String)

    @Transaction
    suspend fun deletePlaylist(playlistId: String) {
        clearTracks(playlistId)
        deletePlaylistRow(playlistId)
    }

    /** Agrega al final las canciones que aún no estén en la playlist. Devuelve cuántas se agregaron. */
    @Transaction
    suspend fun appendTracks(playlistId: String, ids: List<String>): Int {
        val existing = trackIds(playlistId).toSet()
        val toAdd = ids.distinct().filter { it !in existing }
        var pos = maxPosition(playlistId)
        insertTracks(toAdd.map { PlaylistTrackEntity(playlistId, ++pos, it) })
        refreshCount(playlistId)
        return toAdd.size
    }
}

@Dao
interface LyricsDao {
    @Upsert
    suspend fun upsert(item: LyricsEntity)

    @Query("SELECT * FROM lyrics WHERE trackId = :trackId")
    suspend fun get(trackId: String): LyricsEntity?
}

@Dao
interface DownloadDao {
    @Insert
    suspend fun insertAll(items: List<DownloadEntity>)

    @Query("SELECT * FROM downloads WHERE status = :status ORDER BY id LIMIT 1")
    suspend fun firstWithStatus(status: String): DownloadEntity?

    @Query("UPDATE downloads SET status = :status, message = :message, updatedAt = :now WHERE id = :id")
    suspend fun setStatus(id: Long, status: String, message: String? = null, now: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET progress = :progress, updatedAt = :now WHERE id = :id")
    suspend fun setProgress(id: Long, progress: Float, now: Long = System.currentTimeMillis())

    /** Toma la siguiente descarga en cola y la marca como en curso (atómico). */
    @Transaction
    suspend fun claimNext(): DownloadEntity? {
        val next = firstWithStatus(DownloadStatus.QUEUED) ?: return null
        setStatus(next.id, DownloadStatus.RUNNING)
        return next.copy(status = DownloadStatus.RUNNING)
    }

    @Query("SELECT COUNT(*) FROM downloads WHERE status IN ('queued', 'running')")
    suspend fun pendingCount(): Int

    @Query("SELECT COUNT(*) FROM downloads WHERE status IN ('queued', 'running')")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM downloads WHERE trackId = :trackId AND status IN ('queued', 'running')")
    suspend fun pendingForTrack(trackId: String): Int

    /** Al reiniciar la app, lo que quedó "en curso" se vuelve a encolar. */
    @Query("UPDATE downloads SET status = 'queued', progress = 0 WHERE status = 'running'")
    suspend fun requeueInterrupted()

    @Query("UPDATE downloads SET status = 'queued', progress = 0, message = NULL WHERE status = 'failed'")
    suspend fun retryFailed()

    @Query("UPDATE downloads SET status = 'canceled' WHERE status = 'queued'")
    suspend fun cancelQueued()

    // ---- Pestaña Descargas ----

    /** Último registro de cada canción dentro de cada disco/playlist (sin las canceladas). */
    @Query(
        """
        SELECT d.id, d.trackId, d.collectionId, d.status, d.progress, d.message, d.createdAt,
            t.title AS title, t.artists AS artists, t.coverUrl AS coverUrl
        FROM downloads d LEFT JOIN tracks t ON t.id = d.trackId
        WHERE d.id IN (
            SELECT MAX(id) FROM downloads WHERE status != 'canceled' GROUP BY trackId, collectionId
        )
        ORDER BY d.id
        """
    )
    fun observeQueueItems(): Flow<List<DownloadItem>>

    @Query("UPDATE downloads SET status = 'canceled' WHERE status = 'queued' AND collectionId IS :collectionId")
    suspend fun cancelQueuedFor(collectionId: String?)

    @Query("UPDATE downloads SET status = 'queued', progress = 0, message = NULL WHERE status = 'failed' AND collectionId IS :collectionId")
    suspend fun retryFailedFor(collectionId: String?)

    /** Borra el historial de los grupos que ya no tienen nada pendiente. */
    @Query(
        """
        DELETE FROM downloads WHERE status IN ('done', 'canceled', 'failed')
        AND COALESCE(collectionId, '') NOT IN (
            SELECT COALESCE(collectionId, '') FROM downloads WHERE status IN ('queued', 'running')
        )
        """
    )
    suspend fun clearFinished()

    /** Último estado de descarga por canción. */
    @Query(
        """
        SELECT * FROM downloads WHERE id IN (
            SELECT MAX(id) FROM downloads WHERE trackId IN (:trackIds) GROUP BY trackId
        )
        """
    )
    fun observeLatestForTracks(trackIds: List<String>): Flow<List<DownloadEntity>>
}
