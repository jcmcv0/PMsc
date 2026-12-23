package com.pmsc.music.ui.album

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pmsc.music.AppContainer
import com.pmsc.music.data.model.MusicCollection
import com.pmsc.music.ui.Navigator
import com.pmsc.music.ui.artist.Ui
import com.pmsc.music.ui.artist.releaseLabel
import com.pmsc.music.ui.components.CollectionOptionsButton
import com.pmsc.music.ui.components.Cover
import com.pmsc.music.ui.components.TrackOptionsButton
import com.pmsc.music.ui.components.ErrorMessage
import com.pmsc.music.ui.components.Loading
import com.pmsc.music.ui.components.TrackRow
import com.pmsc.music.ui.components.appContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class OnlineAlbumViewModel(private val c: AppContainer, private val id: String) : ViewModel() {
    private val _state = MutableStateFlow<Ui<MusicCollection>>(Ui.Loading)
    val state = _state.asStateFlow()

    init { load() }

    fun load() {
        _state.value = Ui.Loading
        viewModelScope.launch {
            _state.value = runCatching { c.loader.load(id) }
                .onSuccess { c.repository.saveCollection(it, markDownloaded = false) }
                .fold({ Ui.Ready(it) }, { Ui.Error(it.message ?: "Error al cargar el disco") })
        }
    }
}

/** Disco del catálogo, reproducible en línea; el botón Descargar abre la pantalla de descarga. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlineAlbumScreen(id: String, nav: Navigator) {
    val c = appContainer()
    val vm = viewModel(key = id) { OnlineAlbumViewModel(c, id) }
    val state by vm.state.collectAsStateWithLifecycle()
    val player by c.player.state.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        // Estado guardado en Room (para saber qué canciones ya están descargadas).
        val readyTracks = (state as? Ui.Ready)?.data?.tracks.orEmpty()
        val stored by remember(readyTracks) { c.repository.observeTracksByIds(readyTracks.map { it.id }) }
            .collectAsStateWithLifecycle(emptyList())
        val storedById = stored.associateBy { it.id }
        val current = readyTracks.map { storedById[it.id] ?: it }
        TopAppBar(
            title = { },
            navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } },
            actions = {
                (state as? Ui.Ready)?.data?.let { CollectionOptionsButton(current, it.title, sourceUrl = it.albums.firstOrNull()?.sourceUrl ?: it.sourceUrl) }
            },
        )
        when (val s = state) {
            Ui.Loading -> Loading()
            is Ui.Error -> ErrorMessage(s.message, onRetry = vm::load)
            is Ui.Ready -> {
                val col = s.data
                val album = col.albums.firstOrNull()
                LazyColumn(Modifier.fillMaxSize()) {
                    item {
                        com.pmsc.music.ui.components.HeroHeader(col.coverUrl) {
                            Text(col.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                            Text(
                                col.subtitle, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            val meta = listOfNotNull(album?.let { releaseLabel(it) }, "${col.tracks.size} canciones", com.pmsc.music.ui.components.formatTotalDuration(col.tracks)).joinToString(" · ")
                            Text(meta, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(12.dp))
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Button(onClick = { c.player.play(col.tracks) }, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Reproducir")
                                }
                                FilledTonalButton(onClick = { c.player.play(col.tracks, shuffle = true) }, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.Shuffle, null); Spacer(Modifier.width(6.dp)); Text("Aleatorio")
                                }
                                androidx.compose.material3.FilledTonalIconButton(onClick = { nav.download(col.id) }) {
                                    Icon(Icons.Default.Download, "Descargar")
                                }
                            }
                        }
                    }
                    itemsIndexed(col.tracks, key = { _, t -> t.id }) { i, t ->
                        val shown = storedById[t.id] ?: t
                        TrackRow(
                            shown, onClick = { c.player.play(col.tracks, i) }, number = t.trackNumber ?: (i + 1),
                            isCurrent = t.id == player.mediaId, subtitle = t.artists,
                            trailing = { TrackOptionsButton(shown) },
                        )
                    }
                }
            }
        }
    }
}
