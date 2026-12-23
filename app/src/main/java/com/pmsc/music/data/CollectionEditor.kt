package com.pmsc.music.data

import com.pmsc.music.data.db.AlbumEntity
import com.pmsc.music.data.db.AlbumType
import com.pmsc.music.data.db.Source
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.data.model.CollectionKind
import com.pmsc.music.data.model.MusicCollection
import com.pmsc.music.data.remote.DeezerApi
import java.io.IOException

/**
 * Corrige los datos de una lista de YouTube subida por un usuario: artista real, nombre del disco
 * y orden. El audio sigue saliendo de los mismos videos; solo cambian los metadatos.
 */
class CollectionEditor(private val deezer: DeezerApi) {

    data class Suggestion(val artist: String, val album: String)

    /** Valores iniciales del formulario, deducidos del título de la lista ("Artista - Disco (Full Album)"). */
    fun suggest(col: MusicCollection): Suggestion {
        val (artist, album) = TitleParser.split(col.title)
        return Suggestion(
            artist = artist ?: col.subtitle,
            album = TitleParser.clean(if (artist != null) album else col.title),
        )
    }

    /** Aplica los datos escritos por el usuario sin consultar el catálogo. */
    fun applyManual(col: MusicCollection, artist: String, album: String, year: String?, asAlbum: Boolean): MusicCollection {
        val a = artist.trim()
        val title = album.trim()
        if (!asAlbum) {
            return col.copy(
                subtitle = a,
                tracks = col.tracks.map { t ->
                    t.copy(artists = keepFeatured(t.artists, a), primaryArtist = a)
                },
            )
        }
        val albumEntity = AlbumEntity(
            id = "yt:album:" + col.id.substringAfterLast(":"),
            title = title,
            artistId = null,
            artistName = a,
            coverUrl = col.coverUrl,
            releaseDate = year?.trim()?.takeIf { it.matches(Regex("\\d{4}")) },
            type = if (col.tracks.size <= 3) AlbumType.SINGLE else AlbumType.ALBUM,
            totalTracks = col.tracks.size,
            source = Source.YOUTUBE,
            sourceUrl = col.sourceUrl,
        )
        return col.copy(
            id = albumEntity.id,
            kind = CollectionKind.ALBUM,
            title = title,
            subtitle = a,
            albums = listOf(albumEntity),
            playlist = null,
            releaseDate = albumEntity.releaseDate,
            warning = null,
            tracks = col.tracks.mapIndexed { i, t ->
                t.copy(
                    artists = keepFeatured(t.artists, a),
                    primaryArtist = a,
                    albumId = albumEntity.id,
                    albumTitle = title,
                    trackNumber = i + 1,
                    discNumber = 1,
                    coverUrl = col.coverUrl ?: t.coverUrl,
                )
            },
        )
    }

    /**
     * Busca el disco oficial en el catálogo (Deezer) y copia título, nº de pista, portada, fecha e
     * ISRC a cada video que coincida por nombre. Devuelve la lista nueva y cuántas canciones se
     * emparejaron.
     */
    suspend fun matchCatalog(col: MusicCollection, artist: String, album: String): Pair<MusicCollection, Int> {
        val wantArtist = DeezerApi.normalize(artist)
        val wantAlbum = DeezerApi.normalize(album)
        val candidates = (
            runCatching { deezer.searchAlbums("artist:\"$artist\" album:\"$album\"", 10) }.getOrDefault(emptyList()) +
                runCatching { deezer.searchAlbums("$artist $album", 10) }.getOrDefault(emptyList())
            ).distinctBy { it.id }
            .filter { DeezerApi.normalize(it.artistName) == wantArtist }
        val best = candidates.minByOrNull {
            val t = DeezerApi.normalize(it.title)
            when {
                t == wantAlbum -> 0
                t.startsWith(wantAlbum) || wantAlbum.startsWith(t) -> 1
                t.contains(wantAlbum) || wantAlbum.contains(t) -> 2
                else -> 9
            }
        }?.takeIf {
            val t = DeezerApi.normalize(it.title)
            t.contains(wantAlbum) || wantAlbum.contains(t)
        } ?: throw IOException("No se encontró \"$album\" de $artist en el catálogo")

        val official = deezer.album(best.id)
        val officialAlbum = official.albums.first()
        val offTracks = official.tracks

        // Emparejar cada video con una pista oficial: nombre exacto, luego parcial y, si la
        // cantidad coincide, por posición para las que falten.
        val assignment = arrayOfNulls<TrackEntity>(col.tracks.size)
        val used = mutableSetOf<String>()
        val ytNames = col.tracks.map { DeezerApi.normalize(it.title) }
        fun pass(match: (String, String) -> Boolean) {
            col.tracks.indices.filter { assignment[it] == null }.forEach { i ->
                val hit = offTracks.firstOrNull { it.id !in used && match(ytNames[i], DeezerApi.normalize(it.title)) }
                if (hit != null) { assignment[i] = hit; used += hit.id }
            }
        }
        pass { a, b -> a == b }
        pass { a, b -> a.length >= 4 && b.length >= 4 && (a.contains(b) || b.contains(a)) }
        if (col.tracks.size == offTracks.size) {
            col.tracks.indices.filter { assignment[it] == null }.forEach { i ->
                val hit = offTracks[i]
                if (hit.id !in used) { assignment[i] = hit; used += hit.id }
            }
        }
        val matched = assignment.count { it != null }
        if (matched == 0) throw IOException("Ninguna canción coincidió con el disco oficial")

        val tracks = col.tracks.mapIndexed { i, t ->
            val o = assignment[i]
            if (o == null) {
                t.copy(primaryArtist = officialAlbum.artistName, albumId = officialAlbum.id, albumTitle = officialAlbum.title,
                    trackNumber = null, discNumber = null, coverUrl = officialAlbum.coverUrl ?: t.coverUrl)
            } else {
                t.copy(
                    title = o.title,
                    artists = o.artists,
                    primaryArtist = officialAlbum.artistName,
                    artistId = o.artistId,
                    albumId = officialAlbum.id,
                    albumTitle = officialAlbum.title,
                    trackNumber = o.trackNumber,
                    discNumber = o.discNumber,
                    coverUrl = officialAlbum.coverUrl ?: t.coverUrl,
                    isrc = o.isrc,
                )
            }
        }.sortedWith(compareBy({ it.trackNumber == null }, { it.discNumber ?: 1 }, { it.trackNumber ?: 0 }))

        val missing = offTracks.size - matched
        val unmatched = col.tracks.size - matched
        val warning = listOfNotNull(
            if (missing > 0) "Al disco oficial le faltan $missing canciones en esta lista." else null,
            if (unmatched > 0) "$unmatched videos no coincidieron con ninguna pista oficial y quedaron al final, sin número." else null,
        ).joinToString(" ").ifBlank { null }

        return col.copy(
            id = officialAlbum.id,
            kind = CollectionKind.ALBUM,
            title = officialAlbum.title,
            subtitle = officialAlbum.artistName,
            coverUrl = officialAlbum.coverUrl ?: col.coverUrl,
            tracks = tracks,
            albums = listOf(officialAlbum),
            artists = official.artists,
            playlist = null,
            releaseDate = officialAlbum.releaseDate,
            warning = warning,
        ) to matched
    }

    /** Conserva colaboraciones ("A, B") si ya incluyen al artista; si no, usa solo el artista nuevo. */
    private fun keepFeatured(current: String, artist: String): String =
        if (current.contains(artist, ignoreCase = true)) current else artist
}
