package com.pmsc.music.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pmsc.music.AppContainer
import com.pmsc.music.data.CollectionLoader
import com.pmsc.music.data.db.AlbumType
import com.pmsc.music.data.model.SearchResults
import com.pmsc.music.ui.Navigator
import com.pmsc.music.ui.components.AlbumCard
import com.pmsc.music.ui.components.AlbumListRow
import com.pmsc.music.ui.components.ArtistAvatar
import com.pmsc.music.ui.components.Cover
import com.pmsc.music.ui.components.EmptyMessage
import com.pmsc.music.ui.components.ErrorMessage
import com.pmsc.music.ui.components.Loading
import com.pmsc.music.ui.components.SectionHeader
import com.pmsc.music.ui.components.TrackRow
import com.pmsc.music.ui.components.appContainer
import androidx.compose.foundation.shape.CircleShape
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SearchFilter(val label: String) { ALL("Todo"), TRACKS("Canciones"), ARTISTS("Artistas"), ALBUMS("Álbumes") }

data class HomeState(
    val query: String = "",
    val filter: SearchFilter = SearchFilter.ALL,
    val loading: Boolean = false,
    val results: SearchResults? = null,
    val error: String? = null,
) {
    /** Si el texto es un enlace de Spotify/YouTube, se ofrece abrir la pantalla de descarga. */
    val detectedUrl: String? get() = CollectionLoader.extractSupportedUrl(query)
}

@OptIn(FlowPreview::class)
class HomeViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state = _state.asStateFlow()
    private var job: Job? = null

    fun onQuery(q: String) {
        _state.update { it.copy(query = q) }
        schedule(debounce = true)
    }

    fun onFilter(f: SearchFilter) {
        _state.update { it.copy(filter = f) }
        schedule(debounce = false)
    }

    fun submit() = schedule(debounce = false)

    private fun schedule(debounce: Boolean) {
        job?.cancel()
        val s = _state.value
        val q = s.query.trim()
        if (q.length < 2 || s.detectedUrl != null) {
            _state.update { it.copy(results = null, loading = false, error = null) }
            return
        }
        job = viewModelScope.launch {
            if (debounce) delay(450)
            _state.update { it.copy(loading = true, error = null) }
            runCatching {
                when (s.filter) {
                    SearchFilter.ALL -> c.deezer.search(q)
                    SearchFilter.TRACKS -> SearchResults(tracks = c.deezer.searchTracks(q))
                    SearchFilter.ARTISTS -> SearchResults(artists = c.deezer.searchArtists(q))
                    SearchFilter.ALBUMS -> SearchResults(albums = c.deezer.searchAlbums(q))
                }
            }.onSuccess { r -> _state.update { it.copy(loading = false, results = r) } }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.message ?: "Error de búsqueda") } }
        }
    }
}

@Composable
fun HomeScreen(nav: Navigator) {
    val c = appContainer()
    val vm = viewModel { HomeViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val player by c.player.state.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current

    fun openUrl(url: String) { focus.clearFocus(); nav.download(url) }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = state.query,
            onValueChange = vm::onQuery,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
            placeholder = { Text("Canción, artista, disco o enlace de Spotify/YouTube") },
            shape = CircleShape,
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
            ),
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) IconButton(onClick = { vm.onQuery("") }) { Icon(Icons.Default.Clear, "Borrar") }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                val url = state.detectedUrl
                if (url != null) openUrl(url) else { focus.clearFocus(); vm.submit() }
            }),
        )
        LazyRow(Modifier.padding(vertical = 8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) {
            items(SearchFilter.entries) { f ->
                FilterChip(
                    selected = state.filter == f,
                    onClick = { vm.onFilter(f) },
                    label = { Text(f.label) },
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }

        val url = state.detectedUrl
        when {
            url != null -> Card(onClick = { openUrl(url) }, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                ListItem(
                    headlineContent = { Text("Abrir enlace") },
                    supportingContent = { Text(url, maxLines = 2) },
                    leadingContent = { Icon(Icons.Default.Link, null) },
                )
            }
            state.loading -> Loading()
            state.error != null -> ErrorMessage(state.error!!, onRetry = vm::submit)
            state.results == null -> EmptyMessage("Busca música o pega un enlace de una playlist, disco o canción.")
            state.results!!.isEmpty -> EmptyMessage("Sin resultados")
            else -> Results(state.results!!, state.filter, player.mediaId, nav, onFilter = vm::onFilter)
        }
    }
}

@Composable
private fun Results(r: SearchResults, filter: SearchFilter, currentId: String?, nav: Navigator, onFilter: (SearchFilter) -> Unit) {
    val c = appContainer()
    LazyColumn(Modifier.fillMaxSize()) {
        if (filter == SearchFilter.ALL) {
            if (r.artists.isNotEmpty()) {
                item { SectionHeader("Artistas", action = "Ver todo") { onFilter(SearchFilter.ARTISTS) } }
                item {
                    LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                        items(r.artists, key = { it.id }) { a -> ArtistAvatar(a.pictureUrl, a.name, 96.dp) { nav.artist(a.id, a.name) } }
                    }
                }
            }
            if (r.albums.isNotEmpty()) {
                item { SectionHeader("Álbumes", action = "Ver todo") { onFilter(SearchFilter.ALBUMS) } }
                item {
                    LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                        items(r.albums, key = { it.id }) { al ->
                            AlbumCard(al.coverUrl, al.title, al.artistName, onClick = { nav.album(al.id) })
                        }
                    }
                }
            }
            if (r.tracks.isNotEmpty()) {
                item { SectionHeader("Canciones", action = "Ver todo") { onFilter(SearchFilter.TRACKS) } }
            }
        }
        when (filter) {
            SearchFilter.ARTISTS -> items(r.artists, key = { it.id }) { a ->
                ListItem(
                    headlineContent = { Text(a.name) },
                    supportingContent = { Text("Artista") },
                    leadingContent = { Cover(a.pictureUrl, 56.dp, shape = CircleShape) },
                    modifier = Modifier.clickable { nav.artist(a.id, a.name) },
                )
            }
            SearchFilter.ALBUMS -> items(r.albums, key = { it.id }) { al ->
                AlbumListRow(
                    al.coverUrl, al.title,
                    listOfNotNull(if (AlbumType.isSingleLike(al.type)) "Sencillo" else "Álbum", al.artistName).joinToString(" · "),
                    onClick = { nav.album(al.id) },
                )
            }
            else -> itemsIndexed(r.tracks, key = { _, t -> t.id }) { i, t ->
                TrackRow(
                    t, onClick = { c.player.play(r.tracks, i) }, isCurrent = t.id == currentId,
                    trailing = {
                        IconButton(onClick = { nav.download(t.id) }) { Icon(Icons.Default.Download, "Descargar") }
                        com.pmsc.music.ui.components.TrackOptionsButton(t)
                    },
                )
            }
        }
    }
}
