package com.pmsc.music.data

import com.pmsc.music.data.db.AlbumEntity
import com.pmsc.music.data.db.AlbumType
import com.pmsc.music.data.db.Source
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.data.remote.DeezerApi

/**
 * Antes de descargar, se asegura de que la canción sepa a qué álbum/sencillo pertenece y su número
 * de pista. Así las canciones de playlists quedan enlazadas a su disco y se pueden encontrar luego
 * desde Biblioteca > Álbumes.
 */
class MetadataEnricher(
    private val deezer: DeezerApi,
    private val repo: MusicRepository,
) {
    suspend fun ensureAlbum(track: TrackEntity): TrackEntity {
        val currentAlbum = track.albumId?.let { repo.album(it) }
        if (currentAlbum != null && track.trackNumber != null) return track

        val enriched = runCatching { lookup(track) }.getOrNull()
        val result = enriched ?: fallbackSingle(track, currentAlbum)
        repo.saveTracks(listOf(result))
        return repo.track(track.id) ?: result
    }

    private suspend fun lookup(track: TrackEntity): TrackEntity? {
        // Canción de Deezer: pedir el detalle (trae número de pista y disco).
        if (track.source == Source.DEEZER) {
            val (full, album) = deezer.track(track.id)
            album?.let { repo.saveAlbums(listOf(it)) }
            return track.copy(
                albumId = full.albumId ?: track.albumId,
                albumTitle = full.albumTitle ?: track.albumTitle,
                trackNumber = full.trackNumber,
                discNumber = full.discNumber,
                coverUrl = full.coverUrl ?: track.coverUrl,
                isrc = full.isrc ?: track.isrc,
                primaryArtist = album?.artistName?.takeIf { it.isNotBlank() } ?: track.primaryArtist,
            )
        }
        // Álbum ya conocido (Spotify/YouTube) pero sin número de pista: no se busca más.
        if (track.albumId != null && repo.album(track.albumId) != null) return track

        val match = deezer.findTrack(track.primaryArtist, track.title, track.durationMs) ?: return null
        val (full, album) = deezer.track(match.id)
        album ?: return null
        repo.saveAlbums(listOf(album))
        return track.copy(
            albumId = album.id,
            albumTitle = album.title,
            trackNumber = full.trackNumber,
            discNumber = full.discNumber,
            coverUrl = track.coverUrl?.takeIf { track.source != Source.YOUTUBE } ?: album.coverUrl,
            isrc = track.isrc ?: full.isrc,
            primaryArtist = album.artistName.ifBlank { track.primaryArtist },
        )
    }

    /** Sin datos de álbum: se registra como sencillo propio (carpeta Artista/Título). */
    private suspend fun fallbackSingle(track: TrackEntity, currentAlbum: AlbumEntity?): TrackEntity {
        if (currentAlbum != null) return track
        val album = AlbumEntity(
            id = "single:${track.id}",
            title = track.albumTitle ?: track.title,
            artistId = track.artistId,
            artistName = track.primaryArtist,
            coverUrl = track.coverUrl,
            releaseDate = null,
            type = AlbumType.SINGLE,
            totalTracks = 1,
            source = track.source,
            sourceUrl = null,
        )
        repo.saveAlbums(listOf(album))
        return track.copy(albumId = album.id, albumTitle = album.title, trackNumber = 1, discNumber = 1)
    }
}
