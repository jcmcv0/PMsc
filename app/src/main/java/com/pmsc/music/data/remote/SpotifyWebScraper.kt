package com.pmsc.music.data.remote

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Datos crudos de una canción leída de la página web de Spotify. */
data class WebTrack(
    val id: String,
    val title: String,
    val artists: List<String>,
    val albumId: String?,
    val albumTitle: String?,
    val albumArtists: List<String>,
    val coverUrl: String?,
    val releaseDate: String?,
    val discNumber: Int?,
    val trackNumber: Int?,
    val durationMs: Long,
)

data class WebPlaylist(
    val name: String,
    val owner: String?,
    val description: String?,
    val coverUrl: String?,
    val totalCount: Int,
    val tracks: List<WebTrack>,
)

/**
 * Lee una playlist completa de Spotify sin credenciales, como lo haría un navegador.
 *
 * Carga open.spotify.com en un WebView oculto (modo escritorio). Un script inyectado al inicio de
 * la página intercepta la primera petición que la propia página hace a su API interna
 * ("pathfinder") y reutiliza sus cabeceras (token anónimo) para pedir el resto de páginas,
 * de 100 en 100. El resultado se devuelve a Kotlin por un puente JavaScript.
 *
 * Depende de la web de Spotify: si cambian su API interna, esto deja de funcionar y se usa el
 * respaldo (página embed, máx. ~100 canciones).
 */
class SpotifyWebScraper(private val context: Context) {

    suspend fun playlist(playlistId: String, timeoutMs: Long = 90_000): WebPlaylist {
        val json = withTimeout(timeoutMs) {
            withContext(Dispatchers.Main) { load("https://open.spotify.com/playlist/$playlistId", playlistId) }
        }
        return withContext(Dispatchers.Default) { parse(json) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun load(url: String, playlistId: String): String = suspendCancellableCoroutine { cont ->
        val web = WebView(context.applicationContext)
        val main = Handler(Looper.getMainLooper())
        var finished = false

        fun finish(block: (CancellableContinuation<String>) -> Unit) {
            main.post {
                if (finished) return@post
                finished = true
                runCatching {
                    web.stopLoading()
                    web.removeJavascriptInterface(BRIDGE)
                    web.destroy()
                }
                if (cont.isActive) block(cont)
            }
        }

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString = DESKTOP_UA
            loadsImagesAutomatically = false
            blockNetworkImage = true
            mediaPlaybackRequiresUserGesture = true
        }
        // Tamaño de escritorio aunque no se muestre en pantalla.
        web.measure(
            View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
        )
        web.layout(0, 0, 1280, 900)

        web.addJavascriptInterface(object {
            @JavascriptInterface
            fun onResult(json: String) = finish { it.resume(json) }

            @JavascriptInterface
            fun onError(message: String) = finish { it.resumeWithException(IOException("Spotify web: $message")) }

            @JavascriptInterface
            fun log(message: String) { Log.d(TAG, message) }
        }, BRIDGE)

        val script = hookScript(playlistId)
        val earlyInjection = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (earlyInjection) {
            WebViewCompat.addDocumentStartJavaScript(web, script, setOf("https://open.spotify.com"))
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                if (!earlyInjection) view.evaluateJavascript(script, null)
            }
        }

        cont.invokeOnCancellation { finish { } }
        web.loadUrl(url)
    }

    private fun parse(raw: String): WebPlaylist {
        val root = AppJson.parseToJsonElement(raw) as JsonObject
        val tracks = root.a("tracks").objects().map { t ->
            WebTrack(
                id = t.s("id").orEmpty(),
                title = t.s("title").orEmpty(),
                artists = t.a("artists").orEmpty().mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content },
                albumId = t.s("albumId"),
                albumTitle = t.s("album"),
                albumArtists = t.a("albumArtists").orEmpty().mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content },
                coverUrl = t.s("cover"),
                releaseDate = t.s("date"),
                discNumber = t.i("disc"),
                trackNumber = t.i("number"),
                durationMs = t.l("duration") ?: 0L,
            )
        }.filter { it.id.isNotBlank() }
        return WebPlaylist(
            name = root.s("name") ?: "Playlist",
            owner = root.s("owner"),
            description = root.s("description"),
            coverUrl = root.s("cover"),
            totalCount = root.i("total") ?: tracks.size,
            tracks = tracks,
        )
    }

    companion object {
        private const val TAG = "SpotifyWebScraper"
        private const val BRIDGE = "PMscBridge"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

        /** JavaScript que se ejecuta antes que los scripts de Spotify. */
        private fun hookScript(playlistId: String): String = """
(function () {
  if (window.__pmscHooked) return;
  window.__pmscHooked = true;
  var B = window.PMscBridge;
  var URI = 'spotify:playlist:' + '$playlistId';
  var started = false;
  var origFetch = window.fetch;

  function headersToObject(h) {
    var o = {};
    if (!h) return o;
    if (typeof Headers !== 'undefined' && h instanceof Headers) { h.forEach(function (v, k) { o[k] = v; }); }
    else if (Array.isArray(h)) { h.forEach(function (p) { o[p[0]] = p[1]; }); }
    else { for (var k in h) o[k] = h[k]; }
    return o;
  }
  function biggest(sources) {
    if (!sources || !sources.length) return null;
    var best = sources[0];
    sources.forEach(function (s) { if ((s.width || 0) > (best.width || 0)) best = s; });
    return best.url;
  }
  function idOf(uri) { return uri ? uri.split(':').pop() : null; }
  function mapItem(it) {
    var d = it && it.itemV2 && it.itemV2.data;
    if (!d || d.__typename !== 'Track') return null;
    var al = d.albumOfTrack || {};
    return {
      id: idOf(d.uri),
      title: d.name,
      artists: ((d.artists && d.artists.items) || []).map(function (a) { return a.profile && a.profile.name; }).filter(Boolean),
      albumId: idOf(al.uri),
      album: al.name || null,
      albumArtists: ((al.artists && al.artists.items) || []).map(function (a) { return a.profile && a.profile.name; }).filter(Boolean),
      cover: biggest(al.coverArt && al.coverArt.sources),
      date: al.date && al.date.isoString ? al.date.isoString.substring(0, 10) : null,
      disc: d.discNumber || null,
      number: d.trackNumber || null,
      duration: (d.trackDuration && d.trackDuration.totalMilliseconds) || 0
    };
  }

  async function paginate(url, headers, bodyText) {
    var base = JSON.parse(bodyText);
    var out = { tracks: [] };
    var offset = 0, total = null, guard = 0;
    while ((total === null || offset < total) && guard++ < 200) {
      var body = JSON.parse(JSON.stringify(base));
      body.variables.offset = offset;
      body.variables.limit = 100;
      var r = await origFetch.call(window, url, { method: 'POST', headers: headers, body: JSON.stringify(body), credentials: 'include' });
      if (!r.ok) throw new Error('HTTP ' + r.status);
      var j = await r.json();
      var pl = j && j.data && j.data.playlistV2;
      if (!pl || !pl.content) throw new Error('respuesta sin playlist');
      if (offset === 0 || out.name === undefined) {
        if (pl.name) out.name = pl.name;
        if (pl.description) out.description = pl.description;
        if (pl.ownerV2 && pl.ownerV2.data) out.owner = pl.ownerV2.data.name;
        if (pl.images && pl.images.items && pl.images.items[0]) out.cover = biggest(pl.images.items[0].sources);
      }
      total = pl.content.totalCount || 0;
      out.total = total;
      var items = pl.content.items || [];
      items.forEach(function (it) { var t = mapItem(it); if (t) out.tracks.push(t); });
      if (!items.length) break;
      offset += items.length;
      B.log('página ' + offset + '/' + total);
    }
    return out;
  }

  window.fetch = function () {
    var args = arguments;
    var p = origFetch.apply(this, args);
    try {
      var req = args[0];
      var url = (req && req.url) || String(req);
      var init = args[1] || {};
      var body = typeof init.body === 'string' ? init.body : null;
      if (!started && url.indexOf('pathfinder') >= 0 && body && body.indexOf(URI) >= 0 &&
          (body.indexOf('"fetchPlaylist"') >= 0 || body.indexOf('"fetchPlaylistContents"') >= 0)) {
        started = true;
        var headers = Object.assign(headersToObject(req && req.headers), headersToObject(init.headers));
        paginate(url, headers, body)
          .then(function (res) { B.onResult(JSON.stringify(res)); })
          .catch(function (e) { B.onError(String(e && e.message || e)); });
      }
    } catch (e) { B.log('hook: ' + e); }
    return p;
  };
})();
""".trimIndent()
    }
}
