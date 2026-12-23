package com.pmsc.music.playback

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.pmsc.music.data.MusicRepository
import com.pmsc.music.data.db.TrackEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class QueueEntry(val index: Int, val mediaId: String, val title: String, val artist: String, val artwork: String?)

data class PlayerState(
    val mediaId: String? = null,
    val title: String = "",
    val artist: String = "",
    val album: String? = null,
    val artworkUri: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val queue: List<QueueEntry> = emptyList(),
    val currentIndex: Int = -1,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
) {
    val hasMedia: Boolean get() = mediaId != null
}

/** Puente entre la UI (Compose) y el [PlaybackService] a través de un MediaController. */
class PlayerConnection(
    private val context: Context,
    private val scope: CoroutineScope,
    private val repo: MusicRepository,
) {
    private val mutex = Mutex()
    private var controller: MediaController? = null

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish(player)
        override fun onPlayerError(error: PlaybackException) {
            _errors.tryEmit("No se pudo reproducir: ${error.cause?.message ?: error.errorCodeName}")
        }
    }

    suspend fun controller(): MediaController = mutex.withLock {
        controller?.takeIf { it.isConnected }?.let { return it }
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val c = MediaController.Builder(context, token).buildAsync().await()
        c.addListener(listener)
        controller = c
        publish(c)
        c
    }

    fun connect() { scope.launch { runCatching { controller() } } }

    val positionMs: Long get() = controller?.currentPosition ?: 0L
    val bufferedMs: Long get() = controller?.bufferedPosition ?: 0L

    /** Reproduce una lista (las canciones se guardan antes en Room para poder resolverlas). */
    fun play(tracks: List<TrackEntity>, startIndex: Int = 0, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        scope.launch {
            repo.saveTracks(tracks)
            val c = controller()
            c.shuffleModeEnabled = shuffle
            val start = if (shuffle) tracks.indices.random() else startIndex.coerceIn(0, tracks.lastIndex)
            c.setMediaItems(tracks.map { it.toMediaItem() }, start, 0L)
            c.prepare()
            c.play()
        }
    }

    fun addNext(track: TrackEntity) = scope.launch {
        repo.saveTracks(listOf(track))
        val c = controller()
        val at = if (c.mediaItemCount == 0) 0 else c.currentMediaItemIndex + 1
        c.addMediaItem(at, track.toMediaItem())
        if (c.mediaItemCount == 1) { c.prepare(); c.play() }
    }

    private fun withController(block: (MediaController) -> Unit) {
        scope.launch { block(controller()) }
    }

    fun togglePlay() = withController { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() } }
    fun next() = withController { it.seekToNextMediaItem() }
    fun previous() = withController { it.seekToPrevious() }
    /** Siempre va a la canción anterior (sin reiniciar la actual); lo usa el gesto de la portada. */
    fun previousTrack() = withController { it.seekToPreviousMediaItem() }
    fun seekTo(ms: Long) = withController { it.seekTo(ms) }
    fun skipTo(index: Int) = withController { it.seekToDefaultPosition(index); it.play() }
    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    fun cycleRepeat() = withController { it.repeatMode = PlaybackService.nextRepeatMode(it.repeatMode) }

    private fun publish(p: Player) {
        val item: MediaItem? = p.currentMediaItem
        val md: MediaMetadata = item?.mediaMetadata ?: MediaMetadata.EMPTY
        // Cola en orden de reproducción (respeta el modo aleatorio).
        val tl = p.currentTimeline
        val order = mutableListOf<Int>()
        if (!tl.isEmpty) {
            var i = tl.getFirstWindowIndex(p.shuffleModeEnabled)
            while (i != C.INDEX_UNSET && order.size < tl.windowCount) {
                order += i
                i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled)
            }
        }
        if (order.size != p.mediaItemCount) { order.clear(); order += 0 until p.mediaItemCount }
        val queue = order.map { i ->
            val m = p.getMediaItemAt(i)
            QueueEntry(
                i, m.mediaId, m.mediaMetadata.title?.toString().orEmpty(),
                m.mediaMetadata.artist?.toString().orEmpty(), m.mediaMetadata.artworkUri?.toString(),
            )
        }
        _state.value = PlayerState(
            mediaId = item?.mediaId,
            title = md.title?.toString().orEmpty(),
            artist = md.artist?.toString().orEmpty(),
            album = md.albumTitle?.toString(),
            artworkUri = md.artworkUri?.toString(),
            isPlaying = p.isPlaying,
            isBuffering = p.playbackState == Player.STATE_BUFFERING,
            durationMs = p.duration.takeIf { it > 0 } ?: (md.durationMs ?: 0L),
            shuffle = p.shuffleModeEnabled,
            repeatMode = p.repeatMode,
            queue = queue,
            currentIndex = p.currentMediaItemIndex,
            hasNext = p.hasNextMediaItem(),
            hasPrevious = p.hasPreviousMediaItem(),
        )
    }
}
