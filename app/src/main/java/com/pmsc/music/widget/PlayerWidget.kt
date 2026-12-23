package com.pmsc.music.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import androidx.core.content.edit
import androidx.media3.common.Player
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.pmsc.music.MainActivity
import com.pmsc.music.PMscApp
import com.pmsc.music.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Widget de reproductor para la pantalla principal.
 *
 * PlaybackService llama a [update] cada vez que cambia la canción o el estado de reproducción;
 * el último estado se guarda para poder redibujar el widget aunque la app no esté abierta.
 * Los botones envían una acción a este receptor, que la ejecuta a través del MediaController.
 */
class PlayerWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = render(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        if (action !in setOf(ACTION_TOGGLE, ACTION_NEXT, ACTION_PREV)) return
        val c = (context.applicationContext as PMscApp).container
        val pending = goAsync()
        c.appScope.launch {
            try {
                val player = c.player.controller()
                when (action) {
                    ACTION_TOGGLE -> if (player.isPlaying) player.pause() else {
                        if (player.playbackState == Player.STATE_IDLE) player.prepare()
                        player.play()
                    }
                    ACTION_NEXT -> player.seekToNextMediaItem()
                    ACTION_PREV -> player.seekToPrevious()
                }
            } catch (_: Throwable) {
                // Sin sesión de reproducción disponible: no hay nada que controlar.
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val ACTION_TOGGLE = "com.pmsc.music.widget.TOGGLE"
        private const val ACTION_NEXT = "com.pmsc.music.widget.NEXT"
        private const val ACTION_PREV = "com.pmsc.music.widget.PREV"
        private const val PREFS = "player_widget"

        private var cachedUri: String? = null
        private var cachedBitmap: Bitmap? = null

        /** Guarda el estado actual y redibuja todos los widgets. */
        fun update(context: Context, title: String?, artist: String?, artworkUri: String?, playing: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
                putString("title", title)
                putString("artist", artist)
                putString("art", artworkUri)
                putBoolean("playing", playing)
            }
            render(context)
        }

        fun render(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app)
            val component = ComponentName(app, PlayerWidget::class.java)
            if (manager.getAppWidgetIds(component).isEmpty()) return
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val title = prefs.getString("title", null)
            val artist = prefs.getString("artist", null)
            val art = prefs.getString("art", null)
            val playing = prefs.getBoolean("playing", false)

            (app as PMscApp).container.appScope.launch {
                val bitmap = if (art == cachedUri) cachedBitmap else withContext(Dispatchers.IO) { loadBitmap(app, art) }
                    .also { cachedUri = art; cachedBitmap = it }
                manager.updateAppWidget(component, build(app, title, artist, bitmap, playing))
            }
        }

        private fun build(context: Context, title: String?, artist: String?, art: Bitmap?, playing: Boolean): RemoteViews {
            val v = RemoteViews(context.packageName, R.layout.widget_player)
            v.setTextViewText(R.id.widget_title, title?.takeIf { it.isNotBlank() } ?: "PMsc")
            v.setTextViewText(R.id.widget_artist, artist?.takeIf { it.isNotBlank() } ?: "Toca para abrir la app")
            if (art != null) {
                v.setImageViewBitmap(R.id.widget_art, art)
                v.setImageViewBitmap(R.id.widget_cover, art)
            } else {
                v.setImageViewResource(R.id.widget_art, android.R.color.transparent)
                v.setImageViewResource(R.id.widget_cover, R.drawable.ic_notification)
            }
            v.setImageViewResource(R.id.widget_play, if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)

            v.setOnClickPendingIntent(R.id.widget_prev, action(context, ACTION_PREV, 1))
            v.setOnClickPendingIntent(R.id.widget_play, action(context, ACTION_TOGGLE, 2))
            v.setOnClickPendingIntent(R.id.widget_next, action(context, ACTION_NEXT, 3))
            // Tocar el resto del widget abre el reproductor completo.
            val open = PendingIntent.getActivity(
                context, 4,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_PLAYER, title != null)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            v.setOnClickPendingIntent(R.id.widget_root, open)
            v.setOnClickPendingIntent(R.id.widget_info, open)
            v.setOnClickPendingIntent(R.id.widget_cover, open)
            return v
        }

        private fun action(context: Context, action: String, code: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context, code,
                Intent(context, PlayerWidget::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        /** Portada reducida (los widgets tienen un límite de memoria para imágenes). */
        private suspend fun loadBitmap(context: Context, uri: String?): Bitmap? {
            uri ?: return null
            return runCatching {
                val req = ImageRequest.Builder(context).data(uri).size(512).allowHardware(false).build()
                (context.imageLoader.execute(req) as? SuccessResult)?.image?.toBitmap()
            }.getOrNull()
        }
    }
}
