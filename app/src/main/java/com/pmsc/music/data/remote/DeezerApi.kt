package com.pmsc.music.data.remote

import com.pmsc.music.data.db.AlbumEntity
import com.pmsc.music.data.db.AlbumType
import com.pmsc.music.data.db.ArtistEntity
import com.pmsc.music.data.db.Source
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.data.model.ArtistPage
import com.pmsc.music.data.model.CollectionKind
import com.pmsc.music.data.model.MusicCollection
import com.pmsc.music.data.model.SearchResults
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException

/**
 * Catálogo para búsqueda, páginas de artista y discos. La API pública de Deezer no requiere
 * cuenta ni clave y devuelve tipo de lanzamiento (álbum/sencillo/EP), fecha y orden oficial de pistas.
 */
class DeezerApi(private val http: OkHttpClient) {

    private val base = "https://api.deezer.com"

    private suspend fun call(path: String, params: Map<String, String> = emptyMap()): JsonObject {
        val url = "$base/$path".toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build().toString()
        val json = http.getJson(url)
        json.o("error")?.let { throw IOException("Deezer: ${it.s("message") ?: "error"}") }
        return json
    }

    suspend fun search(query: String, limitEach: Int = 20): SearchResults = coroutineScope {
        val artists = async { searchArtists(query, limitEach.coerceAtMost(15)) }
        val albums = async { searchAlbums(query, limitEach) }
        val tracks = async { searchTracks(query, limitEach) }
        SearchResults(artists.await(), albums.await(), tracks.await())
    }

    suspend fun searchTracks(query: String, limit: Int = 50): List<TrackEntity> =
        call("search/track", mapOf("q" to query, "limit" to "$limit")).a("data").objects().map { it.toTrack() }

    suspend fun searchArtists(query: String, limit: Int = 50): List<ArtistEntity> =
        call("search/artist", mapOf("q" to query, "limit" to "$limit")).a("data").objects().map { it.toArtist() }

    suspend fun searchAlbums(query: String, limit: Int = 50): List<AlbumEntity> =
        call("search/album", mapOf("q" to query, "limit" to "$limit")).a("data").objects().map { it.toAlbum(null) }

    suspend fun artistPage(artistId: String): ArtistPage = coroutineScope {
        val raw = artistId.removePrefix("dz:artist:")
        val info = async { call("artist/$raw") }
        val top = async { call("artist/$raw/top", mapOf("limit" to "10")).a("data").objects().map { it.toTrack() } }
        val releases = async { artistReleases(raw) }
        val artistJson = info.await()
        val artist = artistJson.toArtist()
        val all = releases.await().map { it.copy(artistId = artist.id, artistName = it.artistName.ifBlank { artist.name }) }
        val sorted = all.sortedByDescending { it.releaseDate.orEmpty() }
        ArtistPage(
            artist = artist,
            fans = artistJson.l("nb_fan"),
            topTracks = top.await(),
            albums = sorted.filterNot { AlbumType.isSingleLike(it.type) },
            singles = sorted.filter { AlbumType.isSingleLike(it.type) },
        )
    }

    private suspend fun artistReleases(rawId: String): List<AlbumEntity> {
        val result = mutableListOf<AlbumEntity>()
        var index = 0
        while (true) {
            val page = call("artist/$rawId/albums", mapOf("limit" to "100", "index" to "$index"))
            val items = page.a("data").objects()
            result += items.map { it.toAlbum(null) }
            if (page.s("next") == null || items.isEmpty()) break
            index += items.size
        }
        return result.distinctBy { it.id }
    }

    /** Disco completo en el orden oficial (disco, número de pista). */
    suspend fun album(albumId: String): MusicCollection = coroutineScope {
        val raw = albumId.removePrefix("dz:album:")
        val infoDeferred = async { call("album/$raw") }
        val tracksDeferred = async { albumTracksRaw(raw) }
        val info = infoDeferred.await()
        val artistJson = info.o("artist")
        val artist = artistJson?.toArtist()
        val album = info.toAlbum(artist)
        val tracks = tracksDeferred.await().map { it.toTrack(albumOverride = album) }
            .sortedWith(compareBy({ it.discNumber ?: 1 }, { it.trackNumber ?: 9999 }))
        MusicCollection(
            id = album.id,
            kind = CollectionKind.ALBUM,
            title = album.title,
            subtitle = album.artistName,
            coverUrl = album.coverUrl,
            sourceUrl = album.sourceUrl,
            tracks = tracks,
            albums = listOf(album),
            artists = listOfNotNull(artist),
            releaseDate = album.releaseDate,
        )
    }

    private suspend fun albumTracksRaw(rawId: String): List<JsonObject> {
        val result = mutableListOf<JsonObject>()
        var index = 0
        while (true) {
            val page = call("album/$rawId/tracks", mapOf("limit" to "200", "index" to "$index"))
            val items = page.a("data").objects()
            result += items
            if (page.s("next") == null || items.isEmpty()) break
            index += items.size
        }
        return result
    }

    /** Detalle de una canción, con número de pista y disco. */
    suspend fun track(trackId: String): Pair<TrackEntity, AlbumEntity?> {
        val raw = trackId.removePrefix("dz:")
        val json = call("track/$raw")
        val albumRaw = json.o("album")?.l("id")
        val album = albumRaw?.let { runCatching { albumInfo(it.toString()) }.getOrNull() }
        return json.toTrack(albumOverride = album) to album
    }

    suspend fun albumInfo(rawId: String): AlbumEntity {
        val info = call("album/${rawId.removePrefix("dz:album:")}")
        return info.toAlbum(info.o("artist")?.toArtist())
    }

    /** Búsqueda estricta por artista + título, usada para completar álbum/número de pista. */
    suspend fun findTrack(artist: String, title: String, durationMs: Long?): TrackEntity? {
        val q = "artist:\"${artist.replace("\"", "")}\" track:\"${title.replace("\"", "")}\""
        val candidates = runCatching { searchTracks(q, 10) }.getOrDefault(emptyList())
            .ifEmpty { runCatching { searchTracks("$artist $title", 10) }.getOrDefault(emptyList()) }
        val wanted = normalize(title)
        return candidates
            .filter { durationMs == null || durationMs <= 0 || kotlin.math.abs(it.durationMs - durationMs) <= 8_000 }
            .sortedBy { if (normalize(it.title) == wanted) 0 else 1 }
            .firstOrNull()
    }

    // ---- Mapeo ----

    private fun JsonObject.toArtist() = ArtistEntity(
        id = "dz:artist:${l("id")}",
        name = s("name").orEmpty(),
        pictureUrl = s("picture_xl") ?: s("picture_big") ?: s("picture_medium"),
        source = Source.DEEZER,
    )

    private fun JsonObject.toAlbum(artist: ArtistEntity?): AlbumEntity {
        val artistObj = o("artist")
        val recordType = s("record_type") ?: s("type")
        return AlbumEntity(
            id = "dz:album:${l("id")}",
            title = s("title").orEmpty(),
            artistId = artist?.id ?: artistObj?.l("id")?.let { "dz:artist:$it" },
            artistName = artist?.name ?: artistObj.s("name").orEmpty(),
            coverUrl = s("cover_xl") ?: s("cover_big") ?: s("cover_medium"),
            releaseDate = s("release_date"),
            type = when (recordType) {
                "single" -> AlbumType.SINGLE
                "ep" -> AlbumType.EP
                "compile", "compilation" -> AlbumType.COMPILATION
                else -> AlbumType.ALBUM
            },
            totalTracks = i("nb_tracks") ?: 0,
            source = Source.DEEZER,
            sourceUrl = s("link"),
        )
    }

    private fun JsonObject.toTrack(albumOverride: AlbumEntity? = null): TrackEntity {
        val albumObj = o("album")
        val artistObj = o("artist")
        val contributors = a("contributors").objects().mapNotNull { it.s("name") }
        val primary = artistObj.s("name") ?: albumOverride?.artistName ?: ""
        val allArtists = (listOf(primary) + contributors).filter { it.isNotBlank() }.distinct()
        return TrackEntity(
            id = "dz:${l("id")}",
            title = s("title").orEmpty(),
            artists = allArtists.joinToString(", "),
            primaryArtist = albumOverride?.artistName?.takeIf { it.isNotBlank() } ?: primary,
            artistId = artistObj?.l("id")?.let { "dz:artist:$it" },
            albumId = albumOverride?.id ?: albumObj?.l("id")?.let { "dz:album:$it" },
            albumTitle = albumOverride?.title ?: albumObj.s("title"),
            trackNumber = i("track_position"),
            discNumber = i("disk_number"),
            durationMs = (l("duration") ?: 0L) * 1000L,
            coverUrl = albumOverride?.coverUrl ?: albumObj.s("cover_xl") ?: albumObj.s("cover_big"),
            isrc = s("isrc"),
            source = Source.DEEZER,
            youtubeId = null,
        )
    }

    companion object {
        fun normalize(s: String): String = s.lowercase()
            .replace(Regex("\\(.*?\\)|\\[.*?]"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
    }
}
