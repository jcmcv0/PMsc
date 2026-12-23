package com.pmsc.music.data.remote

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException

data class LrcLibResult(val synced: String?, val plain: String?)

/**
 * Letras sincronizadas (formato LRC) desde https://lrclib.net, sin clave.
 *
 * Devuelve null si la canción no tiene letra registrada. Lanza [IOException] si no se pudo
 * consultar el servicio (sin conexión, o una red que bloquea el sitio), para que la UI pueda
 * distinguir "no hay letra" de "no se pudo buscar".
 */
class LrcLibApi(private val http: OkHttpClient) {

    private val headers = mapOf("User-Agent" to "PMsc/0.1 (Android)")

    suspend fun find(artist: String, title: String, album: String?, durationSec: Long?): LrcLibResult? {
        // 1) Coincidencia exacta (artista + título + álbum + duración ±2 s).
        val exactUrl = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
            .addQueryParameter("artist_name", artist)
            .addQueryParameter("track_name", title)
            .apply {
                if (!album.isNullOrBlank()) addQueryParameter("album_name", album)
                if (durationSec != null && durationSec > 0) addQueryParameter("duration", durationSec.toString())
            }.build().toString()
        try {
            val it = http.getJson(exactUrl, headers)
            val r = LrcLibResult(it.s("syncedLyrics"), it.s("plainLyrics"))
            if (r.synced != null || r.plain != null) return r
        } catch (e: HttpException) {
            if (e.code != 404) throw blocked(e)
        } catch (e: kotlinx.serialization.SerializationException) {
            // Una página HTML en lugar de JSON: típico de filtros de red.
            throw IOException("Respuesta inválida del servicio de letras", e)
        }

        // 2) Búsqueda aproximada: se prefiere la letra sincronizada con la duración más parecida.
        val searchUrl = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", title)
            .addQueryParameter("artist_name", artist)
            .build().toString()
        val list = try {
            AppJson.parseToJsonElement(http.getText(searchUrl, headers)).arr().objects()
        } catch (e: HttpException) {
            throw blocked(e)
        } catch (e: kotlinx.serialization.SerializationException) {
            throw IOException("Respuesta inválida del servicio de letras", e)
        }
        val best = list
            .filter { it.s("syncedLyrics") != null || it.s("plainLyrics") != null }
            .sortedWith(compareBy({ if (it.s("syncedLyrics") != null) 0 else 1 }, {
                val d = it.l("duration") ?: 0L
                if (durationSec == null) 0L else kotlin.math.abs(d - durationSec)
            }))
            .firstOrNull() ?: return null
        return LrcLibResult(best.s("syncedLyrics"), best.s("plainLyrics"))
    }

    private fun blocked(e: HttpException) =
        if (e.code == 403) IOException("La red bloqueó el servicio de letras (lrclib.net)", e)
        else IOException("Servicio de letras no disponible (HTTP ${e.code})", e)
}
