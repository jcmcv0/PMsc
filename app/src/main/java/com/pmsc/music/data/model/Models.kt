package com.pmsc.music.data.model

import com.pmsc.music.data.db.AlbumEntity
import com.pmsc.music.data.db.ArtistEntity
import com.pmsc.music.data.db.PlaylistEntity
import com.pmsc.music.data.db.TrackEntity

enum class CollectionKind { ALBUM, PLAYLIST, TRACK }

/**
 * Lo que se obtiene al abrir un enlace o un álbum: metadatos + lista de canciones en su orden
 * (orden oficial del disco o el de la playlist).
 */
data class MusicCollection(
    val id: String,
    val kind: CollectionKind,
    val title: String,
    val subtitle: String,
    val coverUrl: String?,
    val sourceUrl: String?,
    val tracks: List<TrackEntity>,
    val albums: List<AlbumEntity> = emptyList(),
    val artists: List<ArtistEntity> = emptyList(),
    val playlist: PlaylistEntity? = null,
    val releaseDate: String? = null,
    /** Aviso para el usuario (p. ej. lista incompleta). */
    val warning: String? = null,
)

data class SearchResults(
    val artists: List<ArtistEntity> = emptyList(),
    val albums: List<AlbumEntity> = emptyList(),
    val tracks: List<TrackEntity> = emptyList(),
) {
    val isEmpty: Boolean get() = artists.isEmpty() && albums.isEmpty() && tracks.isEmpty()
}

data class ArtistPage(
    val artist: ArtistEntity,
    val fans: Long?,
    val topTracks: List<TrackEntity>,
    /** Discos (álbumes y recopilatorios), del más reciente al más antiguo */
    val albums: List<AlbumEntity>,
    /** Sencillos y EP, del más reciente al más antiguo */
    val singles: List<AlbumEntity>,
) {
    val latestRelease: AlbumEntity?
        get() = (albums + singles).maxByOrNull { it.releaseDate.orEmpty() }
}
