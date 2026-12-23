package com.pmsc.music.ui.components

import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.pmsc.music.AppContainer
import com.pmsc.music.PMscApp
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.playback.PlayerState

@Composable
fun appContainer(): AppContainer = (LocalContext.current.applicationContext as PMscApp).container

fun formatDuration(ms: Long): String {
    if (ms <= 0) return "0:00"
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Duración total de un disco o playlist: "2 hrs 05 min"; si es menos de una hora, "45 min". */
fun formatTotalDuration(tracks: List<com.pmsc.music.data.db.TrackEntity>): String? {
    val totalMin = ((tracks.sumOf { it.durationMs.coerceAtLeast(0) } + 30_000) / 60_000)
    if (totalMin <= 0) return null
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "$h hrs ${m.toString().padStart(2, '0')} min" else "$m min"
}

@Composable
fun Cover(url: String?, size: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(8.dp)) {
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.MusicNote, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
fun TrackRow(
    track: TrackEntity,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
    showCover: Boolean = number == null,
    isCurrent: Boolean = false,
    subtitle: String = listOfNotNull(track.artists.ifBlank { null }, track.albumTitle).joinToString(" · "),
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val accent = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        if (number != null) {
            Text(
                "$number", modifier = Modifier.width(32.dp), color = accent.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (showCover) {
            Cover(track.coverUrl, 48.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(track.title, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (track.isDownloaded) {
                    Icon(
                        Icons.Default.DownloadDone, "Descargada", Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (track.durationMs > 0) {
            Text(
                formatDuration(track.durationMs), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        trailing?.invoke()
    }
}

@Composable
fun OnlineBadge() {
    Icon(Icons.Default.CloudQueue, "En línea", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * Mini reproductor flotante: tarjeta redondeada sobre la barra inferior. Al cambiar de canción,
 * portada y textos entran deslizándose; el botón de play/pausa cambia con un fundido.
 */
@Composable
fun MiniPlayer(state: PlayerState, positionFraction: Float, onOpen: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit) {
    val progress by androidx.compose.animation.core.animateFloatAsState(
        positionFraction, androidx.compose.animation.core.tween(500), label = "mini_progress",
    )
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Column(Modifier.clickable(onClick = onOpen)) {
            Row(Modifier.padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.animation.AnimatedContent(
                    targetState = state.mediaId to state.artworkUri,
                    transitionSpec = { trackChangeTransition() },
                    label = "mini_track",
                    modifier = Modifier.weight(1f),
                ) { (_, art) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Cover(art, 44.dp, shape = MaterialTheme.shapes.small)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(state.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            Text(
                                state.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                androidx.compose.animation.Crossfade(state.isBuffering to state.isPlaying, label = "mini_play") { (buffering, playing) ->
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        if (buffering) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        else IconButton(onClick = onToggle) {
                            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Reproducir/Pausa")
                        }
                    }
                }
                IconButton(onClick = onNext, enabled = state.hasNext) { Icon(Icons.Default.SkipNext, "Siguiente") }
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 6.dp).height(3.dp),
                trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                drawStopIndicator = {},
            )
        }
    }
}

/** Entrada/salida al cambiar de canción: el nuevo contenido sube con fundido. */
fun <S> androidx.compose.animation.AnimatedContentTransitionScope<S>.trackChangeTransition(): androidx.compose.animation.ContentTransform {
    val spec = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(
        com.pmsc.music.ui.theme.Motion.MEDIUM, easing = com.pmsc.music.ui.theme.Motion.EmphasizedDecelerate,
    )
    return (androidx.compose.animation.slideInVertically(spec) { it / 2 } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(250)))
        .togetherWith(androidx.compose.animation.slideOutVertically(spec) { -it / 2 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)))
}

/**
 * Encabezado de disco/playlist/artista: la portada en grande con sombra, sobre una copia
 * desenfocada de la misma portada que se funde con el fondo. La portada aparece con un leve zoom.
 */
@Composable
fun HeroHeader(
    cover: String?,
    modifier: Modifier = Modifier,
    coverSize: Dp = 220.dp,
    coverShape: Shape = MaterialTheme.shapes.large,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val surface = MaterialTheme.colorScheme.surface
    var shown by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) { shown = true }
    val scale by androidx.compose.animation.core.animateFloatAsState(
        if (shown) 1f else 0.9f,
        androidx.compose.animation.core.tween(com.pmsc.music.ui.theme.Motion.LONG, easing = com.pmsc.music.ui.theme.Motion.EmphasizedDecelerate),
        label = "hero_scale",
    )
    Box(modifier.fillMaxWidth()) {
        if (cover != null) {
            AsyncImage(
                model = cover, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
                    .then(if (android.os.Build.VERSION.SDK_INT >= 31) Modifier.blur(48.dp) else Modifier)
                    .graphicsLayer { alpha = 0.55f },
            )
        }
        // Degradado hacia el color de fondo para que el contenido de abajo se lea bien.
        Box(
            Modifier.matchParentSize().background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to surface.copy(alpha = 0.25f), 0.55f to surface.copy(alpha = 0.75f), 1f to surface,
                )
            )
        )
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Cover(
                cover, coverSize, shape = coverShape,
                modifier = Modifier
                    .graphicsLayer { scaleX = scale; scaleY = scale }
                    .shadow(24.dp, coverShape, ambientColor = Color.Black, spotColor = Color.Black),
            )
            Spacer(Modifier.height(20.dp))
            content()
        }
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
fun ErrorMessage(message: String, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
        if (onRetry != null) {
            Spacer(Modifier.height(12.dp))
            Button(onClick = onRetry) { Text("Reintentar") }
        }
    }
}

@Composable
fun EmptyMessage(message: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun ArtistAvatar(url: String?, name: String, size: Dp, onClick: () -> Unit) {
    Column(
        Modifier.width(size + 16.dp).clickable(onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Cover(url, size, shape = CircleShape)
        Spacer(Modifier.height(6.dp))
        Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun AlbumCard(cover: String?, title: String, subtitle: String, onClick: () -> Unit, width: Dp = 150.dp) {
    Column(Modifier.width(width + 16.dp).clickable(onClick = onClick).padding(8.dp)) {
        Cover(cover, width)
        Spacer(Modifier.height(6.dp))
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun AlbumListRow(cover: String?, title: String, subtitle: String, onClick: () -> Unit, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(cover, 64.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
    }
}
