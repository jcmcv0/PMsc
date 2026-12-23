package com.pmsc.music.ui.artist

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pmsc.music.AppContainer
import com.pmsc.music.data.db.AlbumEntity
import com.pmsc.music.data.db.AlbumType
import com.pmsc.music.data.model.ArtistPage
import com.pmsc.music.ui.ArtistRoute
import com.pmsc.music.ui.Navigator
import com.pmsc.music.ui.components.AlbumListRow
import com.pmsc.music.ui.components.Cover
import com.pmsc.music.ui.components.ErrorMessage
import com.pmsc.music.ui.components.Loading
import com.pmsc.music.ui.components.SectionHeader
import com.pmsc.music.ui.components.TrackRow
import com.pmsc.music.ui.components.appContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface Ui<out T> {
    data object Loading : Ui<Nothing>
    data class Error(val message: String) : Ui<Nothing>
    data class Ready<T>(val data: T) : Ui<T>
}

class ArtistViewModel(private val c: AppContainer, private val artistId: String) : ViewModel() {
    private val _state = MutableStateFlow<Ui<ArtistPage>>(Ui.Loading)
    val state = _state.asStateFlow()

    init { load() }

    fun load() {
        _state.value = Ui.Loading
        viewModelScope.launch {
            _state.value = runCatching { c.deezer.artistPage(artistId) }
                .fold({ Ui.Ready(it) }, { Ui.Error(it.message ?: "Error al cargar el artista") })
        }
    }
}

private const val COLLAPSED = 4

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistScreen(route: ArtistRoute, nav: Navigator) {
    val c = appContainer()
    val vm = viewModel(key = route.id) { ArtistViewModel(c, route.id) }
    val state by vm.state.collectAsStateWithLifecycle()
    val player by c.player.state.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(route.name) },
            navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } },
        )
        when (val s = state) {
            Ui.Loading -> Loading()
            is Ui.Error -> ErrorMessage(s.message, onRetry = vm::load)
            is Ui.Ready -> ArtistContent(s.data, player.mediaId, nav)
        }
    }
}

@Composable
private fun ArtistContent(page: ArtistPage, currentId: String?, nav: Navigator) {
    val c = appContainer()
    var albumsExpanded by rememberSaveable { mutableStateOf(false) }
    var singlesExpanded by rememberSaveable { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Cover(page.artist.pictureUrl, 160.dp, shape = CircleShape)
                Spacer(Modifier.height(12.dp))
                Text(page.artist.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                page.fans?.let {
                    Text("%,d seguidores".format(it), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { c.player.play(page.topTracks) }, enabled = page.topTracks.isNotEmpty()) {
                        Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Reproducir")
                    }
                    OutlinedButton(onClick = { c.player.play(page.topTracks, shuffle = true) }, enabled = page.topTracks.isNotEmpty()) {
                        Icon(Icons.Default.Shuffle, null); Spacer(Modifier.width(6.dp)); Text("Aleatorio")
                    }
                }
            }
        }

        // Lanzamiento más reciente (disco o sencillo), siempre arriba.
        page.latestRelease?.let { latest ->
            item { SectionHeader("Lanzamiento más reciente") }
            item {
                Card(onClick = { nav.album(latest.id) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Cover(latest.coverUrl, 96.dp)
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(latest.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(releaseLabel(latest), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        if (page.topTracks.isNotEmpty()) {
            item { SectionHeader("Populares") }
            itemsIndexed(page.topTracks.take(5), key = { _, t -> "top_" + t.id }) { i, t ->
                TrackRow(
                    t, onClick = { c.player.play(page.topTracks, i) }, isCurrent = t.id == currentId,
                    trailing = { com.pmsc.music.ui.components.TrackOptionsButton(t) },
                )
            }
        }

        releaseSection("Discografía", page.albums, albumsExpanded, { albumsExpanded = !albumsExpanded }, nav)
        releaseSection("Sencillos y EP", page.singles, singlesExpanded, { singlesExpanded = !singlesExpanded }, nav)
        item { Spacer(Modifier.height(24.dp)) }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.releaseSection(
    title: String,
    list: List<AlbumEntity>,
    expanded: Boolean,
    toggle: () -> Unit,
    nav: Navigator,
) {
    if (list.isEmpty()) return
    item(key = "hdr_$title") {
        SectionHeader(title, action = if (list.size > COLLAPSED) (if (expanded) "Ver menos" else "Ver todo (${list.size})") else null, onAction = toggle)
    }
    val visible = if (expanded) list else list.take(COLLAPSED)
    items(visible, key = { "$title${it.id}" }) { al ->
        AlbumListRow(al.coverUrl, al.title, releaseLabel(al), onClick = { nav.album(al.id) })
    }
    if (list.size > COLLAPSED) {
        item(key = "more_$title") {
            TextButton(onClick = toggle, modifier = Modifier.padding(horizontal = 8.dp)) {
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                Text(if (expanded) "Mostrar menos" else "Mostrar todo")
            }
        }
    }
}

fun releaseLabel(a: AlbumEntity): String {
    val type = when (a.type) {
        AlbumType.SINGLE -> "Sencillo"
        AlbumType.EP -> "EP"
        AlbumType.COMPILATION -> "Recopilatorio"
        else -> "Álbum"
    }
    return listOfNotNull(type, a.year).joinToString(" · ")
}
