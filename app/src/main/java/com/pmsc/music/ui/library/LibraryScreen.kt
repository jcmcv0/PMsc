package com.pmsc.music.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pmsc.music.AppContainer
import com.pmsc.music.data.db.AlbumType
import com.pmsc.music.ui.Navigator
import com.pmsc.music.ui.components.AlbumListRow
import com.pmsc.music.ui.components.Cover
import com.pmsc.music.ui.components.EmptyMessage
import com.pmsc.music.ui.components.TrackRow
import com.pmsc.music.ui.components.appContainer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class LibraryViewModel(c: AppContainer) : ViewModel() {
    val query = MutableStateFlow("")
    val playlists = c.repository.libraryPlaylists().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val artists = c.repository.libraryArtists().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val albums = c.repository.libraryAlbums().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val searchResults = query.debounce(250).flatMapLatest { q ->
        if (q.isBlank()) flowOf(emptyList()) else c.repository.searchLibrary(q.trim())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(nav: Navigator) {
    val c = appContainer()
    val vm = viewModel { LibraryViewModel(c) }
    val query by vm.query.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { vm.query.value = it },
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            placeholder = { Text("Buscar en lo descargado") },
            shape = CircleShape,
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedContainerColor = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
            ),
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { vm.query.value = "" }) { Icon(Icons.Default.Clear, "Borrar") } },
            singleLine = true,
        )
        if (query.isNotBlank()) {
            SearchList(vm, nav)
            return@Column
        }
        PrimaryTabRow(selectedTabIndex = tab) {
            listOf("Playlists", "Artistas", "Álbumes").forEachIndexed { i, label ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
            }
        }
        when (tab) {
            0 -> PlaylistsTab(vm, nav)
            1 -> ArtistsTab(vm, nav)
            else -> AlbumsTab(vm, nav)
        }
    }
}

@Composable
private fun SearchList(vm: LibraryViewModel, nav: Navigator) {
    val c = appContainer()
    val results by vm.searchResults.collectAsStateWithLifecycle()
    if (results.isEmpty()) { EmptyMessage("Sin coincidencias en la biblioteca"); return }
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(results, key = { _, t -> t.id }) { i, t ->
            TrackRow(t, onClick = { c.player.play(results, i); nav.openPlayer() }, trailing = { com.pmsc.music.ui.components.TrackOptionsButton(t) })
        }
    }
}

@Composable
private fun PlaylistsTab(vm: LibraryViewModel, nav: Navigator) {
    val list by vm.playlists.collectAsStateWithLifecycle()
    if (list.isEmpty()) { EmptyMessage("Aún no has descargado playlists"); return }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list, key = { it.playlist.id }) { p ->
            AlbumListRow(
                p.playlist.coverUrl, p.playlist.name,
                "${p.downloadedCount} de ${p.playlist.trackCount} descargadas · ${p.playlist.source}",
                onClick = { nav.libraryPlaylist(p.playlist.id) }, modifier = Modifier.animateItem(),
            )
        }
    }
}

@Composable
private fun ArtistsTab(vm: LibraryViewModel, nav: Navigator) {
    val list by vm.artists.collectAsStateWithLifecycle()
    if (list.isEmpty()) { EmptyMessage("Aún no hay artistas descargados"); return }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list, key = { it.name }) { a ->
            ListItem(
                headlineContent = { Text(a.name) },
                supportingContent = { Text("${a.albumCount} discos · ${a.trackCount} canciones") },
                leadingContent = { Cover(a.pictureUrl ?: a.coverUrl, 56.dp, shape = CircleShape) },
                modifier = Modifier.animateItem().clickable { nav.libraryArtist(a.name) },
            )
        }
    }
}

@Composable
private fun AlbumsTab(vm: LibraryViewModel, nav: Navigator) {
    val list by vm.albums.collectAsStateWithLifecycle()
    if (list.isEmpty()) { EmptyMessage("Aún no hay discos descargados"); return }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list, key = { it.album.id }) { a ->
            val type = if (AlbumType.isSingleLike(a.album.type)) "Sencillo" else "Álbum"
            AlbumListRow(
                a.album.coverUrl, a.album.title,
                listOfNotNull(type, a.album.artistName, a.album.year).joinToString(" · "),
                onClick = { nav.libraryAlbum(a.album.id) }, modifier = Modifier.animateItem(),
            )
        }
    }
}
