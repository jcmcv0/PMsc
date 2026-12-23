package com.pmsc.music.data.remote

import android.util.Base64
import android.util.Log
import com.pmsc.music.data.db.AlbumEntity
import com.pmsc.music.data.db.AlbumType
import com.pmsc.music.data.db.ArtistEntity
import com.pmsc.music.data.db.PlaylistEntity
import com.pmsc.music.data.db.Source
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.data.model.CollectionKind
import com.pmsc.music.data.model.MusicCollection
import com.pmsc.music.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

data class SpotifyRef(val type: String, val id: String) {
    val url: String get() = "https://open.spotify.com/$type/$id"
}

/**
 * Lectura de playlists/álbumes/canciones de Spotify.
 *
 * - Con Client ID/Secret (configuración): Web API oficial, playlists completas y álbum de cada canción.
 *   Desde feb-2026 el dueño de la app de desarrollador necesita Spotify Premium.
 * - Sin credenciales (playlists): página web de Spotify en un WebView oculto, lista completa
 *   con álbum, nº de pista y duración ([SpotifyWebScraper]).
 * - Último recurso: página "embed" pública. Solo título/artista/duración y máx. ~100 canciones;
 *   el álbum se completa después con Deezer.
 */
class SpotifyApi(
    private val http: OkHttpClient,
    private val settings: SettingsRepository,
    private val web: SpotifyWebScraper,
) {
    private val tokenMutex = Mutex()
    private var token: String? = null
    private var tokenExpiresAt = 0L
    private var tokenOwner: String? = null

    companion object {
        private val urlRegex =
            Regex("""open\.spotify\.com/(?:intl-[a-z-]+/)?(?:embed/)?(playlist|album|track)/([A-Za-z0-9]+)""")
        private val uriRegex = Regex("""spotify:(playlist|album|track):([A-Za-z0-9]+)""")

        fun parse(text: String): SpotifyRef? {
            val m = urlRegex.find(text) ?: uriRegex.find(text) ?: return null
            return SpotifyRef(m.groupValues[1], m.groupValues[2])
        }
    }

    suspend fun load(ref: SpotifyRef): MusicCollection {
        val s = settings.current()
        return if (s.hasSpotifyCredentials) {
            when (ref.type) {
                "playlist" -> playlist(ref)
                "album" -> album(ref)
                else -> track(ref)
            }
        } else if (ref.type == "playlist") {
            try {
                webPlaylist(ref)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "WebView falló, se usa embed", e)
                embed(ref, webError = e.message)
            }
        } else {
            embed(ref)
        }
    }

    // ---------------- Página web (WebView, sin credenciales) ----------------

    private suspend fun webPlaylist(ref: SpotifyRef): MusicCollection {
        val pl = try {
            web.playlist(ref.id)
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw IOException("tiempo de espera agotado", e)
        }
        if (pl.tracks.isEmpty()) throw IOException("la página no devolvió canciones")

        val albums = linkedMapOf<String, AlbumEntity>()
        val tracks = pl.tracks.map { t ->
            val albumArtist = t.albumArtists.firstOrNull() ?: t.artists.firstOrNull().orEmpty()
            val album = t.albumId?.let { aid ->
                albums.getOrPut(aid) {
                    AlbumEntity(
                        id = "sp:album:$aid",
                        title = t.albumTitle.orEmpty(),
                        artistId = null,
                        artistName = albumArtist,
                        coverUrl = t.coverUrl,
                        releaseDate = t.releaseDate,
                        // La web no indica el tipo; un disco con el mismo nombre que la canción suele ser un sencillo.
                        type = if (t.albumTitle.equals(t.title, ignoreCase = true)) AlbumType.SINGLE else AlbumType.ALBUM,
                        totalTracks = 0,
                        source = Source.SPOTIFY,
                        sourceUrl = "https://open.spotify.com/album/$aid",
                    )
                }
            }
            TrackEntity(
                id = "sp:${t.id}",
                title = t.title,
                artists = t.artists.joinToString(", "),
                primaryArtist = albumArtist,
                artistId = null,
                albumId = album?.id,
                albumTitle = album?.title,
                trackNumber = t.trackNumber,
                discNumber = t.discNumber,
                durationMs = t.durationMs,
                coverUrl = t.coverUrl,
                isrc = null,
                source = Source.SPOTIFY,
                youtubeId = null,
            )
        }.distinctBy { it.id }

        val playlistId = "sp:playlist:${ref.id}"
        val playlist = PlaylistEntity(
            id = playlistId,
            name = pl.name,
            description = pl.description,
            owner = pl.owner,
            coverUrl = pl.coverUrl,
            source = Source.SPOTIFY,
            sourceUrl = ref.url,
            trackCount = tracks.size,
        )
        // Canciones no disponibles/podcasts se omiten: avisar si faltan muchas.
        val missing = pl.totalCount - tracks.size
        return MusicCollection(
            id = playlistId,
            kind = CollectionKind.PLAYLIST,
            title = pl.name,
            subtitle = pl.owner ?: "Spotify",
            coverUrl = pl.coverUrl,
            sourceUrl = ref.url,
            tracks = tracks,
            albums = albums.values.toList(),
            playlist = playlist,
            warning = if (missing > 0) "$missing elementos de la playlist no son canciones disponibles y se omitieron." else null,
        )
    }

    /** Comprueba credenciales (pantalla de configuración). */
    suspend fun testCredentials(): Result<Unit> = runCatching { accessToken(force = true); Unit }

    // ---------------- Web API ----------------

    private suspend fun accessToken(force: Boolean = false): String = tokenMutex.withLock {
        val s = settings.current()
        if (!s.hasSpotifyCredentials) throw IOException("Faltan credenciales de Spotify en Configuración")
        val owner = s.spotifyClientId
        val cached = token
        if (!force && cached != null && owner == tokenOwner && System.currentTimeMillis() < tokenExpiresAt) {
            return cached
        }
        val basic = Base64.encodeToString("${s.spotifyClientId}:${s.spotifyClientSecret}".toByteArray(), Base64.NO_WRAP)
        val json = withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("https://accounts.spotify.com/api/token")
                .header("Authorization", "Basic $basic")
                .post(FormBody.Builder().add("grant_type", "client_credentials").build())
                .build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) throw HttpException(resp.code, "Spotify token: HTTP ${resp.code} ${body.take(200)}")
                AppJson.parseToJsonElement(body) as JsonObject
            }
        }
        val t = json.s("access_token") ?: throw IOException("Spotify: respuesta de token inválida")
        token = t
        tokenOwner = owner
        tokenExpiresAt = System.currentTimeMillis() + ((json.l("expires_in") ?: 3600L) - 60L) * 1000L
        t
    }

    private suspend fun api(urlOrPath: String): JsonObject {
        val url = if (urlOrPath.startsWith("http")) urlOrPath else "https://api.spotify.com/v1/$urlOrPath"
        return http.getJson(url, mapOf("Authorization" to "Bearer ${accessToken()}"))
    }

    private suspend fun playlist(ref: SpotifyRef): MusicCollection {
        val info = api("playlists/${ref.id}?fields=name,description,owner(display_name),images,external_urls")
        val items = mutableListOf<JsonObject>()
        // Endpoint renombrado a /items en 2026; /tracks como respaldo para apps antiguas.
        var next: String? = "https://api.spotify.com/v1/playlists/${ref.id}/items?limit=50&offset=0"
        var usedFallback = false
        while (next != null) {
            val page = try {
                api(next)
            } catch (e: HttpException) {
                if (!usedFallback && (e.code == 404 || e.code == 403)) {
                    usedFallback = true
                    next = "https://api.spotify.com/v1/playlists/${ref.id}/tracks?limit=50&offset=0"
                    continue
                } else throw e
            }
            items += page.a("items").objects()
            next = page.s("next")
        }

        val albums = linkedMapOf<String, AlbumEntity>()
        val artists = linkedMapOf<String, ArtistEntity>()
        val tracks = items.mapNotNull { item ->
            val t = item.o("item") ?: item.o("track") ?: return@mapNotNull null
            if (t.s("type") != null && t.s("type") != "track") return@mapNotNull null
            if (t.b("is_local") == true || t.s("id") == null) return@mapNotNull null
            val album = t.o("album")?.let { parseAlbum(it) }
            album?.let { albums[it.id] = it }
            parseArtists(t).forEach { artists[it.id] = it }
            parseTrack(t, album)
        }.distinctBy { it.id }

        val playlistId = "sp:playlist:${ref.id}"
        val playlist = PlaylistEntity(
            id = playlistId,
            name = info.s("name") ?: "Playlist",
            description = info.s("description"),
            owner = info.o("owner").s("display_name"),
            coverUrl = info.a("images").objects().firstOrNull().s("url"),
            source = Source.SPOTIFY,
            sourceUrl = ref.url,
            trackCount = tracks.size,
        )
        return MusicCollection(
            id = playlistId,
            kind = CollectionKind.PLAYLIST,
            title = playlist.name,
            subtitle = playlist.owner ?: "Spotify",
            coverUrl = playlist.coverUrl,
            sourceUrl = ref.url,
            tracks = tracks,
            albums = albums.values.toList(),
            artists = artists.values.toList(),
            playlist = playlist,
        )
    }

    private suspend fun album(ref: SpotifyRef): MusicCollection {
        val info = api("albums/${ref.id}")
        val album = parseAlbum(info)
        val rawTracks = mutableListOf<JsonObject>()
        rawTracks += info.o("tracks").a("items").objects()
        var next = info.o("tracks").s("next")
        while (next != null) {
            val page = api(next)
            rawTracks += page.a("items").objects()
            next = page.s("next")
        }
        val tracks = rawTracks.map { parseTrack(it, album) }
            .sortedWith(compareBy({ it.discNumber ?: 1 }, { it.trackNumber ?: 9999 }))
        return MusicCollection(
            id = album.id,
            kind = CollectionKind.ALBUM,
            title = album.title,
            subtitle = album.artistName,
            coverUrl = album.coverUrl,
            sourceUrl = ref.url,
            tracks = tracks,
            albums = listOf(album),
            artists = parseArtists(info),
            releaseDate = album.releaseDate,
        )
    }

    private suspend fun track(ref: SpotifyRef): MusicCollection {
        val t = api("tracks/${ref.id}")
        val album = t.o("album")?.let { parseAlbum(it) }
        val track = parseTrack(t, album)
        return MusicCollection(
            id = track.id,
            kind = CollectionKind.TRACK,
            title = track.title,
            subtitle = track.artists,
            coverUrl = track.coverUrl,
            sourceUrl = ref.url,
            tracks = listOf(track),
            albums = listOfNotNull(album),
            artists = parseArtists(t),
            releaseDate = album?.releaseDate,
        )
    }

    private fun parseArtists(json: JsonObject): List<ArtistEntity> =
        json.a("artists").objects().mapNotNull { a ->
            val id = a.s("id") ?: return@mapNotNull null
            ArtistEntity("sp:artist:$id", a.s("name").orEmpty(), a.a("images").objects().firstOrNull().s("url"), Source.SPOTIFY)
        }

    private fun parseAlbum(json: JsonObject): AlbumEntity {
        val artists = json.a("artists").objects()
        return AlbumEntity(
            id = "sp:album:${json.s("id")}",
            title = json.s("name").orEmpty(),
            artistId = artists.firstOrNull().s("id")?.let { "sp:artist:$it" },
            artistName = artists.firstOrNull().s("name").orEmpty(),
            coverUrl = json.a("images").objects().firstOrNull().s("url"),
            releaseDate = json.s("release_date"),
            type = when (json.s("album_type")) {
                "single" -> AlbumType.SINGLE
                "compilation" -> AlbumType.COMPILATION
                else -> AlbumType.ALBUM
            },
            totalTracks = json.i("total_tracks") ?: 0,
            source = Source.SPOTIFY,
            sourceUrl = json.o("external_urls").s("spotify"),
        )
    }

    private fun parseTrack(t: JsonObject, album: AlbumEntity?): TrackEntity {
        val names = t.a("artists").objects().mapNotNull { it.s("name") }
        return TrackEntity(
            id = "sp:${t.s("id")}",
            title = t.s("name").orEmpty(),
            artists = names.joinToString(", "),
            primaryArtist = album?.artistName?.takeIf { it.isNotBlank() } ?: names.firstOrNull().orEmpty(),
            artistId = t.a("artists").objects().firstOrNull().s("id")?.let { "sp:artist:$it" },
            albumId = album?.id,
            albumTitle = album?.title,
            trackNumber = t.i("track_number"),
            discNumber = t.i("disc_number"),
            durationMs = t.l("duration_ms") ?: 0L,
            coverUrl = album?.coverUrl,
            isrc = t.o("external_ids").s("isrc"),
            source = Source.SPOTIFY,
            youtubeId = null,
        )
    }

    // ---------------- Embed (sin credenciales) ----------------

    private suspend fun embed(ref: SpotifyRef, webError: String? = null): MusicCollection {
        val html = http.getText(
            "https://open.spotify.com/embed/${ref.type}/${ref.id}",
            mapOf("User-Agent" to BROWSER_UA, "Accept-Language" to "es-419,es;q=0.9,en;q=0.8"),
        )
        val raw = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1)
            ?: throw IOException("No se pudo leer Spotify sin credenciales. Configura Client ID/Secret en Configuración.")
        val root = AppJson.parseToJsonElement(raw) as JsonObject
        val entity = root.o("props").o("pageProps").o("state").o("data").o("entity")
            ?: throw IOException("Formato de Spotify no reconocido. Configura credenciales en Configuración.")

        val title = entity.s("name") ?: entity.s("title") ?: "Spotify"
        val subtitle = entity.s("subtitle")
            ?: entity.a("artists").objects().mapNotNull { it.s("name") }.joinToString(", ")
        val cover = entity.o("visualIdentity").a("image").objects().maxByOrNull { it.i("maxWidth") ?: 0 }.s("url")
            ?: entity.o("coverArt").a("sources").objects().maxByOrNull { it.i("width") ?: 0 }.s("url")
        val releaseDate = entity.o("releaseDate").s("isoString")?.take(10)

        val albumForAll: AlbumEntity? = if (ref.type == "album") AlbumEntity(
            id = "sp:album:${ref.id}",
            title = title,
            artistId = null,
            artistName = subtitle.split(",").first().trim(),
            coverUrl = cover,
            releaseDate = releaseDate,
            type = AlbumType.ALBUM,
            totalTracks = entity.a("trackList")?.size ?: 0,
            source = Source.SPOTIFY,
            sourceUrl = ref.url,
        ) else null

        val list = entity.a("trackList").objects().ifEmpty {
            if (ref.type == "track") listOf(entity) else emptyList()
        }
        val tracks = list.mapIndexedNotNull { index, t ->
            val uri = t.s("uri") ?: return@mapIndexedNotNull null
            val id = uri.substringAfterLast(":")
            val artistLine = t.s("subtitle")
                ?: t.a("artists").objects().mapNotNull { it.s("name") }.joinToString(", ")
            val artists = artistLine.replace('\u00a0', ' ')
            TrackEntity(
                id = "sp:$id",
                title = t.s("title") ?: t.s("name").orEmpty(),
                artists = artists,
                primaryArtist = albumForAll?.artistName ?: artists.split(",").first().trim(),
                artistId = null,
                albumId = albumForAll?.id,
                albumTitle = albumForAll?.title,
                trackNumber = if (albumForAll != null) index + 1 else null,
                discNumber = if (albumForAll != null) 1 else null,
                durationMs = t.l("duration") ?: 0L,
                coverUrl = albumForAll?.coverUrl ?: if (ref.type == "track") cover else null,
                isrc = null,
                source = Source.SPOTIFY,
                youtubeId = null,
            )
        }

        val kind = when (ref.type) {
            "playlist" -> CollectionKind.PLAYLIST
            "album" -> CollectionKind.ALBUM
            else -> CollectionKind.TRACK
        }
        val playlist = if (kind == CollectionKind.PLAYLIST) PlaylistEntity(
            id = "sp:playlist:${ref.id}",
            name = title,
            description = null,
            owner = subtitle,
            coverUrl = cover,
            source = Source.SPOTIFY,
            sourceUrl = ref.url,
            trackCount = tracks.size,
        ) else null

        return MusicCollection(
            id = playlist?.id ?: albumForAll?.id ?: tracks.firstOrNull()?.id ?: "sp:${ref.id}",
            kind = kind,
            title = title,
            subtitle = subtitle,
            coverUrl = cover,
            sourceUrl = ref.url,
            tracks = tracks,
            albums = listOfNotNull(albumForAll),
            playlist = playlist,
            releaseDate = releaseDate,
            warning = if (kind == CollectionKind.PLAYLIST && tracks.size >= EMBED_LIMIT) {
                "Puede que la lista esté incompleta: el modo de respaldo de Spotify solo entrega las primeras " +
                    "${tracks.size} canciones" + (webError?.let { " (falló la lectura completa: $it)" } ?: "") +
                    ". Configura Client ID/Secret de Spotify en Configuración para leerla entera."
            } else null,
        )
    }
}

private const val TAG = "SpotifyApi"
private const val EMBED_LIMIT = 100
