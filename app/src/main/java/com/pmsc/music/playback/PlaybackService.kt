@file:OptIn(UnstableApi::class)

package com.pmsc.music.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.pmsc.music.MainActivity
import com.pmsc.music.PMscApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Servicio de reproducción (Media3). Lo usan la app, la notificación y Android Auto.
 */
class PlaybackService : MediaLibraryService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var player: ExoPlayer
    private var session: MediaLibrarySession? = null

    private val container get() = (application as PMscApp).container
    private val tree by lazy { LibraryTree(container.repository) }

    override fun onCreate() {
        super.onCreate()
        val c = container

        // pmsc://track/<id> -> archivo local o stream de YouTube (resuelto al cargar).
        val upstream = DefaultDataSource.Factory(this, OkHttpDataSource.Factory(c.http))
        val resolving = ResolvingDataSource.Factory(upstream) { spec ->
            val trackId = StreamResolver.trackIdOf(spec.uri) ?: return@Factory spec
            when (val src = runBlocking { c.streamResolver.resolve(trackId) }) {
                is ResolvedSource.Local -> spec.withUri(Uri.fromFile(src.file))
                is ResolvedSource.Remote -> spec.withUri(Uri.parse(src.stream.url))
                    .withAdditionalHeaders(src.stream.headers)
            }
        }

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolving))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                // Cada vez que se activa aleatorio: orden nuevo, empezando por la canción actual.
                if (shuffleModeEnabled) reshuffle()
                refreshButtons()
            }
            override fun onRepeatModeChanged(repeatMode: Int) = refreshButtons()
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // "Repetir todo" + aleatorio: al terminar la vuelta completa se baraja de nuevo,
                // para que la siguiente vuelta no repita el mismo orden.
                val tl = player.currentTimeline
                if (player.shuffleModeEnabled && player.repeatMode == Player.REPEAT_MODE_ALL &&
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && !tl.isEmpty &&
                    lastIndex == tl.getLastWindowIndex(true) && player.currentMediaItemIndex == tl.getFirstWindowIndex(true)
                ) reshuffle()
                lastIndex = player.currentMediaItemIndex
                prefetchNext()
                refreshQueueTab()
            }
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                // Lista nueva con aleatorio ya activo: también se baraja de nuevo.
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED && player.shuffleModeEnabled &&
                    playlistSignature() != shuffledSignature
                ) reshuffle()
                refreshQueueTab()
            }
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                    )
                ) pushWidget()
            }
        })

        val activityIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_PLAYER, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        session = MediaLibrarySession.Builder(this, player, Callback())
            .setSessionActivity(activityIntent)
            .setMediaButtonPreferences(buttons())
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    /** Envía la canción actual al widget de la pantalla principal. */
    private fun pushWidget(forcePaused: Boolean = false) {
        val md = player.currentMediaItem?.mediaMetadata
        com.pmsc.music.widget.PlayerWidget.update(
            this,
            title = md?.title?.toString(),
            artist = md?.artist?.toString(),
            artworkUri = md?.artworkUri?.toString(),
            // playWhenReady: muestra "pausa" también mientras carga el stream.
            playing = !forcePaused && player.playWhenReady && player.mediaItemCount > 0,
        )
    }

    override fun onDestroy() {
        // El widget conserva la última canción, en pausa.
        if (::player.isInitialized) pushWidget(forcePaused = true)
        session?.release()
        session = null
        player.release()
        scope.cancel()
        super.onDestroy()
    }

    // ---- Aleatorio ----

    private val shuffleRandom = java.security.SecureRandom()
    private var lastIndex = C.INDEX_UNSET
    private var shuffledSignature = 0

    /** Identifica la lista cargada, para no volver a barajar la misma lista por eventos repetidos. */
    private fun playlistSignature(): Int =
        (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.hashCode()

    /**
     * Orden aleatorio nuevo (Fisher-Yates con semilla nueva cada vez). La canción actual queda
     * primera para que no se interrumpa; el resto se baraja completo.
     */
    private fun reshuffle() {
        val n = player.mediaItemCount
        if (n < 2) return
        val current = player.currentMediaItemIndex.coerceIn(0, n - 1)
        val rest = (0 until n).filter { it != current }.toMutableList()
        for (i in rest.lastIndex downTo 1) {
            val j = shuffleRandom.nextInt(i + 1)
            val tmp = rest[i]; rest[i] = rest[j]; rest[j] = tmp
        }
        val order = (listOf(current) + rest).toIntArray()
        shuffledSignature = playlistSignature()
        player.setShuffleOrder(
            androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(order, shuffleRandom.nextLong())
        )
        lastIndex = current
    }

    private fun prefetchNext() {
        val next = player.nextMediaItemIndex
        if (next == C.INDEX_UNSET) return
        val id = tree.trackIdOf(player.getMediaItemAt(next).mediaId)
        scope.launch(Dispatchers.IO) { container.streamResolver.prefetch(id) }
    }

    // ---- Botones de aleatorio / repetición (notificación y Android Auto) ----

    private fun buttons(): List<CommandButton> {
        val shuffleOn = ::player.isInitialized && player.shuffleModeEnabled
        val repeat = if (::player.isInitialized) player.repeatMode else Player.REPEAT_MODE_OFF
        val shuffle = CommandButton.Builder(if (shuffleOn) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
            .setDisplayName(if (shuffleOn) "Aleatorio activado" else "Aleatorio")
            .setSessionCommand(SessionCommand(CMD_SHUFFLE, Bundle.EMPTY))
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()
        val repeatBtn = CommandButton.Builder(
            when (repeat) {
                Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL
                Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE
                else -> CommandButton.ICON_REPEAT_OFF
            }
        )
            .setDisplayName(
                when (repeat) {
                    Player.REPEAT_MODE_ALL -> "Repetir todo"
                    Player.REPEAT_MODE_ONE -> "Repetir canción"
                    else -> "Sin repetición"
                }
            )
            .setSessionCommand(SessionCommand(CMD_REPEAT, Bundle.EMPTY))
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()
        return listOf(shuffle, repeatBtn)
    }

    private fun refreshButtons() {
        session?.setMediaButtonPreferences(buttons())
        refreshQueueTab()
    }

    /** Avisa a Android Auto que la pestaña Reproductor cambió (otra canción, otra fila, aleatorio). */
    private fun refreshQueueTab() {
        val count = if (::player.isInitialized) player.mediaItemCount.coerceAtLeast(1) else 1
        session?.notifyChildrenChanged(LibraryTree.NOW_PLAYING, count, null)
    }

    private inner class Callback : MediaLibrarySession.Callback {

        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(SessionCommand(CMD_SHUFFLE, Bundle.EMPTY))
                .add(SessionCommand(CMD_REPEAT, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .setMediaButtonPreferences(buttons())
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                CMD_SHUFFLE -> player.shuffleModeEnabled = !player.shuffleModeEnabled
                CMD_REPEAT -> player.repeatMode = nextRepeatMode(player.repeatMode)
                else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val extras = Bundle().apply {
                putBoolean("android.media.browse.SEARCH_SUPPORTED", true)
                // Listas (no cuadrícula) para carpetas y canciones: más legibles en la pantalla del auto.
                putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
                putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1)
                putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
            }
            return Futures.immediateFuture(
                LibraryResult.ofItem(tree.root(), LibraryParams.Builder().setExtras(extras).build())
            )
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val all = if (parentId == LibraryTree.NOW_PLAYING) queueItems() else tree.children(parentId)
            val from = (page * pageSize).coerceAtMost(all.size)
            val to = (from + pageSize).coerceAtMost(all.size)
            LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, to)), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            tree.item(mediaId)?.let { LibraryResult.ofItem(it, null) }
                ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = scope.future {
            val count = tree.search(query).size
            session.notifySearchResultChanged(browser, query, count, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val all = tree.search(query)
            val from = (page * pageSize).coerceAtMost(all.size)
            val to = (from + pageSize).coerceAtMost(all.size)
            LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, to)), params)
        }

        /** Reconstruye los MediaItem (con URI) a partir del id; necesario para controladores externos. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = scope.future {
            resolveItems(mediaItems).toMutableList()
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val single = mediaItems.singleOrNull()
            // Pestaña Reproductor: tocar una canción de la fila salta a ella sin cambiar la fila.
            val queueIndex = single?.mediaId?.takeIf { it.startsWith(LibraryTree.QUEUE_PREFIX) }
                ?.removePrefix(LibraryTree.QUEUE_PREFIX)?.toIntOrNull()
            if (queueIndex != null && queueIndex in 0 until player.mediaItemCount) {
                val current = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
                return@future MediaSession.MediaItemsWithStartPosition(current, queueIndex, 0L)
            }
            // Desde Android Auto: tocar una canción encola su álbum/playlist completo.
            val expanded = single?.let { tree.expand(it.mediaId) }
            if (expanded != null && expanded.first.isNotEmpty()) {
                MediaSession.MediaItemsWithStartPosition(
                    expanded.first.map { it.toMediaItem() }, expanded.second, C.TIME_UNSET,
                )
            } else {
                MediaSession.MediaItemsWithStartPosition(resolveItems(mediaItems), startIndex, startPositionMs)
            }
        }

        /** Fila actual en orden de reproducción (respeta aleatorio); la canción en curso lleva "▶". */
        private fun queueItems(): List<MediaItem> {
            val tl = player.currentTimeline
            if (tl.isEmpty) {
                return listOf(
                    browsableItem("nowplaying|empty", "No hay nada en reproducción", "Elige algo en Biblioteca")
                )
            }
            val order = mutableListOf<Int>()
            var i = tl.getFirstWindowIndex(player.shuffleModeEnabled)
            while (i != C.INDEX_UNSET && order.size < tl.windowCount) {
                order += i
                i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
            }
            val current = player.currentMediaItemIndex
            return order.map { idx ->
                val item = player.getMediaItemAt(idx)
                val md = item.mediaMetadata
                item.buildUpon()
                    .setMediaId(LibraryTree.QUEUE_PREFIX + idx)
                    .setMediaMetadata(
                        md.buildUpon()
                            .setTitle(if (idx == current) "▶ ${md.title ?: ""}" else md.title)
                            .setIsPlayable(true)
                            .setIsBrowsable(false)
                            .build()
                    )
                    .build()
            }
        }

        private suspend fun resolveItems(items: List<MediaItem>): List<MediaItem> {
            val ids = items.map { tree.trackIdOf(it.mediaId) }
            val tracks = container.repository.tracksByIds(ids).associateBy { it.id }
            return items.mapIndexed { i, item -> tracks[ids[i]]?.toMediaItem() ?: item }
        }
    }

    companion object {
        const val CMD_SHUFFLE = "pmsc.shuffle"
        const val CMD_REPEAT = "pmsc.repeat"

        /** Orden: sin repetición -> repetir todo (disco/lista) -> repetir una canción. */
        fun nextRepeatMode(mode: Int) = when (mode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }
}
