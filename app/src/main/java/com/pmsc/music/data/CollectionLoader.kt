package com.pmsc.music.data

import com.pmsc.music.data.db.AlbumEntity
import com.pmsc.music.data.db.AlbumType
import com.pmsc.music.data.db.PlaylistEntity
import com.pmsc.music.data.db.Source
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.data.model.CollectionKind
import com.pmsc.music.data.model.MusicCollection
import com.pmsc.music.data.remote.DeezerApi
import com.pmsc.music.data.remote.SpotifyApi
import com.pmsc.music.engine.YtDlpEngine
import java.io.IOException

/**
 * Convierte lo que el usuario abre (enlace de Spotify/YouTube, o un disco del catálogo)
 * en una [MusicCollection] lista para reproducir o descargar.
 */
class CollectionLoader(
    private val deezer: DeezerApi,
    private val spotify: SpotifyApi,
    private val engine: YtDlpEngine,
) {
    companion object {
        private val urlInText = Regex("""(https?://\S+|spotify:(playlist|album|track):[A-Za-z0-9]+)""")

        /** Devuelve el enlace de Spotify/YouTube contenido en un texto, o null. */
        fun extractSupportedUrl(text: String): String? {
            val url = urlInText.find(text.trim())?.value ?: return null
            return url.takeIf { SpotifyApi.parse(it) != null || YtDlpEngine.isYoutubeUrl(it) }
        }
    }

    suspend fun load(source: String): MusicCollection = when {
        source.startsWith("dz:album:") -> deezer.album(source)
        source.startsWith("dz:") -> deezerTrack(source)
        SpotifyApi.parse(source) != null -> spotify.load(SpotifyApi.parse(source)!!)
        YtDlpEngine.isYoutubeUrl(source) -> youtube(source)
        else -> throw IOException("Enlace no soportado")
    }

    private suspend fun deezerTrack(id: String): MusicCollection {
        val (track, album) = deezer.track(id)
        return MusicCollection(
            id = track.id,
            kind = CollectionKind.TRACK,
            title = track.title,
            subtitle = track.artists,
            coverUrl = track.coverUrl,
            sourceUrl = null,
            tracks = listOf(track),
            albums = listOfNotNull(album),
            releaseDate = album?.releaseDate,
        )
    }

    private suspend fun youtube(url: String): MusicCollection {
        val yt = engine.readUrl(url)
        // Las listas "OLAK5uy_..." de YouTube Music son discos oficiales: se respeta su orden.
        val isAlbum = yt.isPlaylist && yt.id.startsWith("OLAK5uy_")
        // Videos sin metadatos de YouTube Music: el artista se saca del título ("Artista - Canción"),
        // no del canal que los subió.
        val parsed = yt.entries.map { e -> if (e.artist != null) e.artist to e.title else TitleParser.split(e.title) }
        val dominant = TitleParser.dominantArtist(parsed.map { it.first })
        val albumArtist = when {
            isAlbum -> yt.uploader ?: dominant
            else -> dominant ?: yt.entries.firstOrNull()?.artist ?: yt.uploader
        }.orEmpty()
        val album = if (isAlbum) AlbumEntity(
            id = "yt:album:${yt.id}",
            title = yt.title.removePrefix("Album - ").removePrefix("Álbum - ").trim(),
            artistId = null,
            artistName = albumArtist,
            coverUrl = yt.thumbnail ?: yt.entries.firstOrNull()?.thumbnail,
            releaseDate = null,
            type = if (yt.entries.size <= 3) AlbumType.SINGLE else AlbumType.ALBUM,
            totalTracks = yt.entries.size,
            source = Source.YOUTUBE,
            sourceUrl = url,
        ) else null

        val tracks = yt.entries.mapIndexed { index, e ->
            val (parsedArtist, parsedTitle) = parsed[index]
            val artist = parsedArtist ?: albumArtist.ifBlank { e.channel.orEmpty() }
            TrackEntity(
                id = "yt:${e.id}",
                title = parsedTitle,
                artists = artist,
                primaryArtist = album?.artistName?.takeIf { it.isNotBlank() } ?: artist,
                artistId = null,
                albumId = album?.id,
                albumTitle = album?.title ?: e.album,
                trackNumber = if (album != null) index + 1 else null,
                discNumber = if (album != null) 1 else null,
                durationMs = e.durationMs ?: 0L,
                coverUrl = album?.coverUrl ?: e.thumbnail,
                isrc = null,
                source = Source.YOUTUBE,
                youtubeId = e.id,
            )
        }

        val kind = when {
            !yt.isPlaylist -> CollectionKind.TRACK
            isAlbum -> CollectionKind.ALBUM
            else -> CollectionKind.PLAYLIST
        }
        val playlist = if (kind == CollectionKind.PLAYLIST) PlaylistEntity(
            id = "yt:playlist:${yt.id}",
            name = yt.title,
            description = null,
            owner = yt.uploader,
            coverUrl = yt.thumbnail ?: tracks.firstOrNull()?.coverUrl,
            source = Source.YOUTUBE,
            sourceUrl = url,
            trackCount = tracks.size,
        ) else null

        return MusicCollection(
            id = playlist?.id ?: album?.id ?: tracks.first().id,
            kind = kind,
            title = album?.title ?: yt.title,
            subtitle = albumArtist,
            coverUrl = album?.coverUrl ?: playlist?.coverUrl ?: tracks.firstOrNull()?.coverUrl,
            sourceUrl = url,
            tracks = tracks,
            albums = listOfNotNull(album),
            playlist = playlist,
        )
    }
}
