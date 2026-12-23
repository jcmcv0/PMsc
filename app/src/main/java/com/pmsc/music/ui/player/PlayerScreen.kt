package com.pmsc.music.ui.player

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import com.pmsc.music.ui.theme.Motion
import androidx.compose.foundation.gestures.detectTapGestures
import kotlinx.coroutines.async
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.pmsc.music.ui.components.trackChangeTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.palette.graphics.Palette
import coil3.compose.AsyncImage
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.pmsc.music.lyrics.LrcParser
import com.pmsc.music.lyrics.Lyrics
import com.pmsc.music.ui.components.Cover
import com.pmsc.music.ui.components.appContainer
import com.pmsc.music.ui.components.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    onClose: () -> Unit,
    onOpenAlbum: (com.pmsc.music.data.db.TrackEntity) -> Unit = {},
    /** Busca el disco de la canción; devuelve la acción para abrirlo, o null si no se encontró. */
    onCoverOpen: suspend (com.pmsc.music.data.db.TrackEntity) -> (() -> Unit)? = { null },
    /** true al volver del disco abierto con la portada: la portada entra girando de regreso. */
    flipIn: Boolean = false,
    onFlipInDone: () -> Unit = {},
) {
    val c = appContainer()
    val state by c.player.state.collectAsStateWithLifecycle()
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Giro de la portada para abrir el disco: 0° = de frente, 90° = de canto (ya no se ve).
    // Al volver del disco empieza de canto y gira en sentido contrario hasta quedar de frente.
    val flip = remember { androidx.compose.animation.core.Animatable(if (flipIn) 90f else 0f) }
    var opening by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (flipIn) {
            flip.animateTo(0f, tween(Motion.LONG, easing = Motion.EmphasizedDecelerate))
            onFlipInDone()
        }
    }

    BackHandler(onBack = onClose)

    // Posición (cada 200 ms: suficiente para resaltar la letra con precisión).
    var position by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.mediaId) {
        while (true) {
            position = c.player.positionMs
            delay(200)
        }
    }

    // Color dominante de la portada para el fondo.
    val base = MaterialTheme.colorScheme.surface
    val dominant = rememberDominantColor(state.artworkUri, base)
    val animated by animateColorAsState(dominant, tween(600), label = "bg")
    // Se oscurecen los colores muy claros para que el texto blanco siempre sea legible.
    val top = if (animated.luminance() > 0.35f) darken(animated, 0.6f) else animated
    val onBg = Color.White

    // Letra de la canción actual.
    val track by produceState<com.pmsc.music.data.db.TrackEntity?>(null, state.mediaId) {
        value = state.mediaId?.let { c.repository.track(it) }
    }
    var lyricsAttempt by remember { mutableStateOf(0) }
    val lyrics by produceState<Lyrics?>(null, track?.id, lyricsAttempt) {
        value = null
        value = track?.let { c.lyrics.get(it, refresh = lyricsAttempt > 0) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Consume los toques para que no lleguen a la pantalla de debajo.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
    ) {
        // Fondo: portada desenfocada (Android 12+) bajo un degradado con el color dominante.
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            androidx.compose.animation.Crossfade(state.artworkUri, animationSpec = tween(Motion.LONG), label = "bg_art") { art ->
                AsyncImage(
                    model = art, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().blur(80.dp).graphicsLayer { alpha = 0.6f },
                )
            }
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(top.copy(alpha = 0.75f), darken(top, 0.45f).copy(alpha = 0.9f), Color.Black))
            )
        )
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Default.KeyboardArrowDown, "Cerrar", tint = onBg) }
                Text(
                    state.album ?: "", color = onBg.copy(alpha = 0.8f), textAlign = TextAlign.Center,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                )
                track?.let { com.pmsc.music.ui.components.TrackOptionsButton(it, tint = onBg) } ?: Spacer(Modifier.size(48.dp))
            }

            // Portada o letra
            // La portada se encoge un poco en pausa y vuelve con un rebote suave al reproducir.
            val artScale by animateFloatAsState(
                if (state.isPlaying || state.isBuffering) 1f else 0.86f,
                spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
                label = "art_scale",
            )
            androidx.compose.animation.AnimatedContent(
                targetState = showLyrics,
                transitionSpec = {
                    (fadeIn(tween(Motion.MEDIUM, delayMillis = 60)) + scaleIn(tween(Motion.MEDIUM, easing = Motion.EmphasizedDecelerate), initialScale = 0.92f))
                        .togetherWith(fadeOut(tween(Motion.SHORT)))
                },
                label = "art_or_lyrics",
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) { lyricsMode ->
                if (lyricsMode) {
                    LyricsView(lyrics, position, onBg, onRetry = { lyricsAttempt++ }) { c.player.seekTo(it) }
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        SwipeableArtwork(
                            art = state.artworkUri,
                            mediaId = state.mediaId,
                            scale = artScale,
                            flipDegrees = flip.value,
                            onTap = {
                                val t = track
                                if (t != null && !opening) {
                                    opening = true
                                    scope.launch {
                                        // El giro y la búsqueda del disco corren al mismo tiempo.
                                        val turn = async { flip.animateTo(90f, tween(Motion.MEDIUM, easing = Motion.EmphasizedAccelerate)) }
                                        val open = onCoverOpen(t)
                                        turn.await()
                                        if (open != null) open()
                                        else flip.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow))
                                        opening = false
                                    }
                                }
                            },
                            hasNext = state.hasNext,
                            hasPrevious = state.hasPrevious,
                            onNext = c.player::next,
                            onPrevious = c.player::previousTrack,
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            // Título con desplazamiento automático si no cabe.
            androidx.compose.animation.AnimatedContent(
                targetState = Triple(state.mediaId, state.title, state.artist),
                transitionSpec = { trackChangeTransition() },
                label = "player_titles",
                modifier = Modifier.fillMaxWidth(),
            ) { (_, title, artist) ->
                // Tocar el nombre lleva al disco de la canción.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = track != null) { track?.let(onOpenAlbum) },
                ) {
                    Text(
                        title, color = onBg, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        maxLines = 1, modifier = Modifier.fillMaxWidth().basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500),
                    )
                    Text(
                        artist, color = onBg.copy(alpha = 0.75f), style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            SeekBar(position, state.durationMs, onBg) { c.player.seekTo(it) }

            // Controles
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = c.player::toggleShuffle) {
                    Icon(Icons.Default.Shuffle, "Aleatorio", tint = if (state.shuffle) MaterialTheme.colorScheme.primary else onBg.copy(alpha = 0.6f))
                }
                IconButton(onClick = c.player::previous, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Default.SkipPrevious, "Anterior", tint = onBg, modifier = Modifier.size(40.dp))
                }
                FilledIconButton(
                    onClick = c.player::togglePlay, modifier = Modifier.size(72.dp), shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = onBg, contentColor = top),
                ) {
                    if (state.isBuffering) CircularProgressIndicator(Modifier.size(32.dp), color = top, strokeWidth = 3.dp)
                    else Icon(if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Reproducir/Pausa", Modifier.size(40.dp))
                }
                IconButton(onClick = c.player::next, enabled = state.hasNext, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Default.SkipNext, "Siguiente", tint = onBg.copy(alpha = if (state.hasNext) 1f else 0.4f), modifier = Modifier.size(40.dp))
                }
                IconButton(onClick = c.player::cycleRepeat) {
                    val (icon, active, label) = when (state.repeatMode) {
                        Player.REPEAT_MODE_ONE -> Triple(Icons.Default.RepeatOne, true, "Repetir canción")
                        Player.REPEAT_MODE_ALL -> Triple(Icons.Default.Repeat, true, "Repetir todo")
                        else -> Triple(Icons.Default.Repeat, false, "Reproducir una vez")
                    }
                    Icon(icon, label, tint = if (active) MaterialTheme.colorScheme.primary else onBg.copy(alpha = 0.6f))
                }
            }

            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton(onClick = { showLyrics = !showLyrics }) {
                    Icon(Icons.Default.Lyrics, "Letra", tint = if (showLyrics) MaterialTheme.colorScheme.primary else onBg)
                }
                IconButton(onClick = { showQueue = true }) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, "Fila de reproducción", tint = onBg)
                }
            }
        }
    }

    if (showQueue) {
        ModalBottomSheet(onDismissRequest = { showQueue = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            QueueList(state.queue, state.currentIndex) { c.player.skipTo(it) }
        }
    }
}

/**
 * Portada que se arrastra a los lados para cambiar de canción. Al soltar pasado el 30 % del
 * ancho (o con un deslizamiento rápido) la portada gira en 3D sobre su borde, como la cara de un
 * cubo, y la de la canción nueva entra girando desde el lado contrario. Si no hay canción en esa
 * dirección, ofrece resistencia y regresa a su lugar.
 */
@Composable
private fun SwipeableArtwork(
    art: String?,
    mediaId: String?,
    scale: Float,
    flipDegrees: Float,
    onTap: () -> Unit,
    hasNext: Boolean,
    hasPrevious: Boolean,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val offset = remember { androidx.compose.animation.core.Animatable(0f) }
    var widthPx by remember { mutableFloatStateOf(1f) }
    var swiping by remember { mutableStateOf(false) }
    val currentId by androidx.compose.runtime.rememberUpdatedState(mediaId)
    val canNext by androidx.compose.runtime.rememberUpdatedState(hasNext)
    val canPrev by androidx.compose.runtime.rememberUpdatedState(hasPrevious)
    val settle = spring<Float>(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)
    val shape = RoundedCornerShape(20.dp)

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                detectHorizontalDragGestures(
                    onDragStart = { tracker.resetTracking() },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        val blocked = (amount < 0 && !canNext) || (amount > 0 && !canPrev)
                        scope.launch { offset.snapTo(offset.value + amount * if (blocked) 0.3f else 1f) }
                    },
                    onDragCancel = { scope.launch { offset.animateTo(0f, settle) } },
                    onDragEnd = {
                        val velocity = tracker.calculateVelocity().x
                        val o = offset.value
                        val goNext = canNext && (o < -widthPx * 0.3f || velocity < -1800f)
                        val goPrev = canPrev && (o > widthPx * 0.3f || velocity > 1800f)
                        scope.launch {
                            if (!goNext && !goPrev) {
                                offset.animateTo(0f, settle)
                                return@launch
                            }
                            val dir = if (goNext) -1f else 1f
                            val before = currentId
                            swiping = true
                            // Sale girando hacia el lado del gesto…
                            offset.animateTo(dir * widthPx, tween(220, easing = Motion.EmphasizedAccelerate))
                            if (goNext) onNext() else onPrevious()
                            // …y la nueva portada entra desde el lado contrario cuando ya cambió la canción.
                            offset.snapTo(-dir * widthPx)
                            kotlinx.coroutines.withTimeoutOrNull(800) {
                                androidx.compose.runtime.snapshotFlow { currentId }.first { it != before }
                            }
                            offset.animateTo(0f, settle)
                            swiping = false
                        }
                    },
                )
            }
            .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }
            // Capa 1: encogerse en pausa y girar de frente al abrir el disco, siempre desde el centro.
            // Mientras gira se acerca un poco al usuario.
            .graphicsLayer {
                val lift = 1f + (kotlin.math.abs(flipDegrees) / 90f) * 0.18f
                scaleX = scale * lift
                scaleY = scale * lift
                // Giro vertical (eje X): la parte de arriba rueda hacia el usuario y hacia abajo.
                rotationX = -flipDegrees
                cameraDistance = 10f * density
            }
            // Capa 2: giro del gesto. Su punto de giro cambia de borde, por eso va separado de la escala.
            .graphicsLayer {
                val f = (offset.value / widthPx).coerceIn(-1f, 1f)
                translationX = offset.value
                rotationY = f * 60f
                // Gira sobre el borde contrario al movimiento, como una cara de cubo.
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(
                    when { f < 0 -> 1f; f > 0 -> 0f; else -> 0.5f }, 0.5f,
                )
                cameraDistance = 14f * density
                alpha = 1f - kotlin.math.abs(f) * 0.35f
            }
            .shadow(32.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(Color.Black.copy(alpha = 0.2f)),
    ) {
        // Fundido cruzado si la canción cambia por botón; sin fundido si cambia por gesto.
        androidx.compose.animation.Crossfade(
            art,
            animationSpec = if (swiping) androidx.compose.animation.core.snap() else tween(Motion.LONG),
            label = "art",
        ) { a ->
            AsyncImage(model = a, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun SeekBar(position: Long, duration: Long, tint: Color, onSeek: (Long) -> Unit) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = if (dragging) dragValue else fraction,
            onValueChange = { dragging = true; dragValue = it },
            onValueChangeFinished = { onSeek((dragValue * duration).toLong()); dragging = false },
            colors = SliderDefaults.colors(thumbColor = tint, activeTrackColor = tint, inactiveTrackColor = tint.copy(alpha = 0.3f)),
        )
        Row(Modifier.fillMaxWidth()) {
            val shown = if (dragging) (dragValue * duration).toLong() else position
            Text(formatDuration(shown), color = tint.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.weight(1f))
            Text(formatDuration(duration), color = tint.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Letra sincronizada: la línea actual se resalta y se mantiene centrada. */
@Composable
private fun LyricsView(lyrics: Lyrics?, position: Long, tint: Color, onRetry: () -> Unit, onSeek: (Long) -> Unit) {
    when (lyrics) {
        null -> CircularProgressIndicator(color = tint)
        Lyrics.NotFound -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("No se encontró la letra de esta canción", color = tint.copy(alpha = 0.7f), textAlign = TextAlign.Center)
            TextButton(onClick = onRetry) { Text("Buscar de nuevo", color = tint) }
        }
        is Lyrics.Unavailable -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("No se pudo obtener la letra", color = tint, fontWeight = FontWeight.SemiBold)
            Text(lyrics.reason, color = tint.copy(alpha = 0.7f), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onRetry) { Text("Reintentar", color = tint) }
        }
        is Lyrics.Plain -> LazyColumn(Modifier.fillMaxSize()) {
            item { Text(lyrics.text, color = tint, style = MaterialTheme.typography.titleMedium) }
        }
        is Lyrics.Synced -> {
            val lines = lyrics.lines
            val active = LrcParser.activeIndex(lines, position + 300)
            val listState = rememberLazyListState()
            LaunchedEffect(active) {
                if (active >= 0) listState.animateScrollToItem((active - 2).coerceAtLeast(0))
            }
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                itemsIndexed(lines) { i, line ->
                    val color = when {
                        i == active -> MaterialTheme.colorScheme.primary
                        i < active -> tint.copy(alpha = 0.55f)
                        else -> tint.copy(alpha = 0.85f)
                    }
                    Text(
                        line.text.ifBlank { "♪" },
                        color = color,
                        style = if (i == active) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                        fontWeight = if (i == active) FontWeight.Bold else FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth().clickable { onSeek(line.timeMs) }.padding(vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QueueList(queue: List<com.pmsc.music.playback.QueueEntry>, currentIndex: Int, onSelect: (Int) -> Unit) {
    val listState = rememberLazyListState()
    val pos = queue.indexOfFirst { it.index == currentIndex }
    LaunchedEffect(pos) { if (pos > 0) listState.scrollToItem(pos) }
    Text(
        "Fila de reproducción · ${queue.size}", style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
    LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
        itemsIndexed(queue, key = { i, e -> "$i-${e.mediaId}" }) { _, e ->
            val current = e.index == currentIndex
            Row(
                Modifier.fillMaxWidth().clickable { onSelect(e.index) }.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(e.artwork, 44.dp)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(
                        e.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                    )
                    Text(e.artist, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (current) Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun rememberDominantColor(url: String?, fallback: Color): Color {
    val context = LocalContext.current
    val color by produceState(fallback, url) {
        if (url == null) { value = fallback; return@produceState }
        val bitmap: Bitmap? = withContext(Dispatchers.IO) {
            val req = ImageRequest.Builder(context).data(url).allowHardware(false).size(200).build()
            (context.imageLoader.execute(req) as? SuccessResult)?.image?.toBitmap()
        }
        value = bitmap?.let { bmp ->
            val palette = withContext(Dispatchers.Default) { Palette.from(bmp).generate() }
            val swatch = palette.dominantSwatch ?: palette.vibrantSwatch ?: palette.darkVibrantSwatch
            swatch?.let { Color(it.rgb) }
        } ?: fallback
    }
    return color
}

private fun darken(c: Color, factor: Float) = Color(c.red * factor, c.green * factor, c.blue * factor, c.alpha)
