package com.pmsc.music.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pmsc.music.data.db.AlbumType
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.ui.LocalSnackbar
import com.pmsc.music.ui.Navigator
import com.pmsc.music.ui.artist.releaseLabel
import com.pmsc.music.ui.components.AlbumListRow
import com.pmsc.music.ui.components.CollectionOptionsButton
import com.pmsc.music.ui.components.Cover
import com.pmsc.music.ui.components.MenuAction
import com.pmsc.music.ui.components.TrackOptionsButton
import com.pmsc.music.ui.components.OnlineBadge
import com.pmsc.music.ui.components.SectionHeader
import com.pmsc.music.ui.components.TrackRow
import com.pmsc.music.ui.components.appContainer
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailScaffold(nav: Navigator, title: String, actions: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(title, maxLines = 1) },
            navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } },
            actions = { actions() },
        )
        LazyColumn(Modifier.fillMaxSize(), content = content)
    }
}

private fun LazyListScope.header(
    cover: String?,
    title: String,
    subtitle: String,
    meta: String,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onExport: (() -> Unit)?,
) {
    item {
        com.pmsc.music.ui.components.HeroHeader(cover) {
            Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(subtitle, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
            Text(meta, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
            Spacer(Modifier.height(16.dp))
            // Ambos abren el reproductor; "en aleatorio" arranca en una canción al azar con orden barajado.
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPlay, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Reproducir")
                }
                androidx.compose.material3.FilledTonalButton(onClick = onShuffle, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Shuffle, null); Spacer(Modifier.width(6.dp)); Text("Reproducir en aleatorio")
                }
                if (onExport != null) {
                    OutlinedButton(onClick = onExport, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.FileDownload, null); Spacer(Modifier.width(6.dp)); Text("Exportar JSON")
                    }
                }
            }
        }
    }
}

/** Al reproducir desde la biblioteca se abre el reproductor completo. */
private fun playAndOpen(nav: Navigator, start: () -> Unit) { start(); nav.openPlayer() }

@Composable
fun LibraryPlaylistScreen(id: String, nav: Navigator) {
    val c = appContainer()
    val playlist by c.repository.observePlaylist(id).collectAsStateWithLifecycle(null)
    val tracks by c.repository.playlistTracks(id).collectAsStateWithLifecycle(emptyList())
    val player by c.player.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val p = playlist ?: return
    val downloaded = tracks.count { it.isDownloaded }

    DetailScaffold(nav, p.name, actions = {
        p.sourceUrl?.let { url -> IconButton(onClick = { nav.download(url) }) { Icon(Icons.Default.Sync, "Actualizar / descargar más") } }
        CollectionOptionsButton(tracks, p.name, playlist = p, sourceUrl = p.sourceUrl, onRemoved = { nav.back() })
    }) {
        header(
            p.coverUrl, p.name, p.owner ?: p.source, listOfNotNull("$downloaded de ${tracks.size} descargadas", com.pmsc.music.ui.components.formatTotalDuration(tracks)).joinToString(" · "),
            onPlay = { playAndOpen(nav) { c.player.play(tracks) } },
            onShuffle = { playAndOpen(nav) { c.player.play(tracks, shuffle = true) } },
            onExport = {
                scope.launch {
                    val msg = runCatching { c.exporter.exportPlaylist(id) }.fold({ "Exportado: ${it.absolutePath}" }, { "Error: ${it.message}" })
                    snackbar.showSnackbar(msg)
                }
            },
        )
        trackList(
            tracks, player.mediaId, numbered = false,
            extraActions = { t ->
                listOf(MenuAction("Quitar de esta playlist") {
                    scope.launch {
                        c.repository.removeFromPlaylist(id, listOf(t.id))
                        snackbar.showSnackbar("\"${t.title}\" se quitó de ${p.name}")
                    }
                })
            },
        ) { i -> playAndOpen(nav) { c.player.play(tracks, i) } }
    }
}

@Composable
fun LibraryAlbumScreen(id: String, nav: Navigator) {
    val c = appContainer()
    val album by c.repository.observeAlbum(id).collectAsStateWithLifecycle(null)
    val all by c.repository.albumTracks(id).collectAsStateWithLifecycle(emptyList())
    val player by c.player.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val a = album ?: return
    val tracks = all.filter { it.isDownloaded }

    DetailScaffold(nav, a.title, actions = {
        CollectionOptionsButton(tracks, a.title, sourceUrl = a.sourceUrl, onRemoved = { nav.back() })
    }) {
        header(
            a.coverUrl, a.title, a.artistName, listOfNotNull("${releaseLabel(a)} · ${tracks.size} de ${maxOf(a.totalTracks, all.size)} canciones", com.pmsc.music.ui.components.formatTotalDuration(tracks)).joinToString(" · "),
            onPlay = { playAndOpen(nav) { c.player.play(tracks) } },
            onShuffle = { playAndOpen(nav) { c.player.play(tracks, shuffle = true) } },
            onExport = {
                scope.launch {
                    val msg = runCatching { c.exporter.exportAlbum(id) }.fold({ "Exportado: ${it.absolutePath}" }, { "Error: ${it.message}" })
                    snackbar.showSnackbar(msg)
                }
            },
        )
        trackList(tracks, player.mediaId, numbered = true) { i -> playAndOpen(nav) { c.player.play(tracks, i) } }
    }
}

@Composable
fun LibraryArtistScreen(name: String, nav: Navigator) {
    val c = appContainer()
    val albums by c.repository.libraryAlbumsByArtist(name).collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    val (full, singles) = albums.partition { !AlbumType.isSingleLike(it.album.type) }

    fun playAll(shuffle: Boolean) = scope.launch {
        val tracks = c.repository.getDownloadedByArtist(name)
        playAndOpen(nav) { c.player.play(tracks, shuffle = shuffle) }
    }

    DetailScaffold(nav, name) {
        header(
            albums.firstOrNull()?.album?.coverUrl, name, "Artista",
            "${albums.size} lanzamientos · ${albums.sumOf { it.downloadedCount }} canciones",
            onPlay = { playAll(false) }, onShuffle = { playAll(true) }, onExport = null,
        )
        if (full.isNotEmpty()) {
            item { SectionHeader("Discos") }
            items(full, key = { "a" + it.album.id }) { a ->
                AlbumListRow(a.album.coverUrl, a.album.title, "${releaseLabel(a.album)} · ${a.downloadedCount} canciones", onClick = { nav.libraryAlbum(a.album.id) })
            }
        }
        if (singles.isNotEmpty()) {
            item { SectionHeader("Sencillos y EP") }
            items(singles, key = { "s" + it.album.id }) { a ->
                AlbumListRow(a.album.coverUrl, a.album.title, releaseLabel(a.album), onClick = { nav.libraryAlbum(a.album.id) })
            }
        }
    }
}

private fun LazyListScope.trackList(
    tracks: List<TrackEntity>,
    currentId: String?,
    numbered: Boolean,
    extraActions: (TrackEntity) -> List<MenuAction> = { emptyList() },
    onPlay: (Int) -> Unit,
) {
    itemsIndexed(tracks, key = { i, t -> "$i${t.id}" }) { i, t ->
        TrackRow(
            t, onClick = { onPlay(i) },
            number = if (numbered) (t.trackNumber ?: i + 1) else null,
            isCurrent = t.id == currentId,
            trailing = {
                if (!t.isDownloaded) OnlineBadge()
                TrackOptionsButton(t, extraActions(t))
            },
        )
    }
}
