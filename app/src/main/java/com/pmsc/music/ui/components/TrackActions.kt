package com.pmsc.music.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pmsc.music.data.db.PlaylistEntity
import com.pmsc.music.data.db.Source
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.ui.LocalSnackbar
import com.pmsc.music.util.Storage
import kotlinx.coroutines.launch

/** Opción extra del menú (p. ej. "Quitar de esta playlist"). */
data class MenuAction(val label: String, val action: () -> Unit)

/**
 * Botón ⋮ de una canción: agregar/quitar de playlists y borrar la descarga.
 * Funciona igual para canciones descargadas o solo en línea.
 */
@Composable
fun TrackOptionsButton(track: TrackEntity, extra: List<MenuAction> = emptyList(), tint: Color? = null) {
    var menu by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    IconButton(onClick = { menu = true }) {
        Icon(Icons.Default.MoreVert, "Opciones", tint = tint ?: MaterialTheme.colorScheme.onSurfaceVariant)
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("Agregar a playlist…") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                onClick = { menu = false; picker = true },
            )
            extra.forEach { e ->
                DropdownMenuItem(
                    text = { Text(e.label) },
                    leadingIcon = { Icon(Icons.Default.RemoveCircleOutline, null) },
                    onClick = { menu = false; e.action() },
                )
            }
            if (track.isDownloaded) {
                DropdownMenuItem(
                    text = { Text("Borrar descarga") },
                    leadingIcon = { Icon(Icons.Default.Delete, null) },
                    onClick = { menu = false; delete = true },
                )
            }
        }
    }
    if (picker) PlaylistPickerDialog(listOf(track)) { picker = false }
    if (delete) DeleteDownloadsDialog(listOf(track), "\"${track.title}\"") { delete = false }
}

/**
 * Botón ⋮ de un disco o playlist (encabezado): aplica las mismas acciones a todas sus canciones.
 * [playlist] habilita "Eliminar playlist"; [onRemoved] se llama al borrar todo (para volver atrás).
 */
@Composable
fun CollectionOptionsButton(
    tracks: List<TrackEntity>,
    name: String,
    playlist: PlaylistEntity? = null,
    /** Enlace de origen (Spotify, Deezer o YouTube); null si no se conoce. */
    sourceUrl: String? = null,
    onRemoved: () -> Unit = {},
) {
    var menu by remember { mutableStateOf(false) }
    var showUrl by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var deletePlaylist by remember { mutableStateOf(false) }
    val downloaded = tracks.filter { it.isDownloaded }
    IconButton(onClick = { menu = true }, enabled = tracks.isNotEmpty() || playlist != null) {
        Icon(Icons.Default.MoreVert, "Opciones")
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (tracks.isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text("Agregar todo a playlist…") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                    onClick = { menu = false; picker = true },
                )
            }
            DropdownMenuItem(
                text = { Text("Ver enlace de origen") },
                leadingIcon = { Icon(Icons.Default.Link, null) },
                enabled = sourceUrl != null,
                onClick = { menu = false; showUrl = true },
            )
            if (downloaded.isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text("Borrar descargas (${downloaded.size})") },
                    leadingIcon = { Icon(Icons.Default.Delete, null) },
                    onClick = { menu = false; delete = true },
                )
            }
            if (playlist != null) {
                DropdownMenuItem(
                    text = { Text("Eliminar playlist") },
                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; deletePlaylist = true },
                )
            }
        }
    }
    if (showUrl && sourceUrl != null) SourceUrlDialog(name, sourceUrl) { showUrl = false }
    if (picker) PlaylistPickerDialog(tracks) { picker = false }
    if (delete) DeleteDownloadsDialog(downloaded, name) { deleted -> delete = false; if (deleted && downloaded.size == tracks.size && playlist == null) onRemoved() }
    if (deletePlaylist && playlist != null) DeletePlaylistDialog(playlist, tracks) { deleted -> deletePlaylist = false; if (deleted) onRemoved() }
}

/**
 * Lista de playlists con casillas. Marcada = la(s) canción(es) ya están ligadas; a medias =
 * solo algunas (al elegir un disco completo). Al confirmar se agregan o quitan según los cambios,
 * y las canciones agregadas que no estén descargadas se ponen en cola de descarga.
 */
@Composable
fun PlaylistPickerDialog(tracks: List<TrackEntity>, onDismiss: () -> Unit) {
    val c = appContainer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val ids = remember(tracks) { tracks.map { it.id }.distinct() }

    var playlists by remember { mutableStateOf<List<PlaylistEntity>?>(null) }
    val initial = remember { mutableStateMapOf<String, ToggleableState>() }
    val current = remember { mutableStateMapOf<String, ToggleableState>() }
    var newName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(ids) {
        val membership = c.repository.playlistMembership(ids)
        val list = c.repository.getLibraryPlaylists().map { it.playlist }
        list.forEach { p ->
            val n = membership[p.id] ?: 0
            val st = when {
                n == 0 -> ToggleableState.Off
                n >= ids.size -> ToggleableState.On
                else -> ToggleableState.Indeterminate
            }
            initial[p.id] = st
            current[p.id] = st
        }
        // Las playlists donde ya está la canción van primero.
        playlists = list.sortedBy { if (initial[it.id] == ToggleableState.Off) 1 else 0 }
    }

    val toAdd = current.filter { (id, st) -> st == ToggleableState.On && initial[id] != ToggleableState.On }.keys
    val toRemove = current.filter { (id, st) -> st == ToggleableState.Off && initial[id] != ToggleableState.Off }.keys
    val confirmLabel = when {
        toAdd.isNotEmpty() && toRemove.isNotEmpty() -> "Guardar cambios"
        toRemove.isNotEmpty() -> "Quitar de la(s) playlist"
        else -> "Agregar a la(s) playlist"
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (tracks.size == 1) "Playlists de \"${tracks.first().title}\"" else "Agregar ${tracks.size} canciones a playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val list = playlists
                if (list == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (list.isEmpty()) {
                    Text("Aún no tienes playlists. Crea una abajo.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(list, key = { it.id }) { p ->
                            val st = current[p.id] ?: ToggleableState.Off
                            val toggle = {
                                current[p.id] = if (st == ToggleableState.On) ToggleableState.Off else ToggleableState.On
                            }
                            Row(
                                Modifier.fillMaxWidth().clickable(onClick = toggle).padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TriStateCheckbox(state = st, onClick = toggle)
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, fontWeight = if (initial[p.id] != ToggleableState.Off) FontWeight.SemiBold else FontWeight.Normal)
                                    val origin = when (p.source) {
                                        Source.LOCAL -> null
                                        Source.SPOTIFY -> "Spotify"
                                        Source.YOUTUBE -> "YouTube"
                                        else -> p.source
                                    }
                                    Text(
                                        listOfNotNull("${p.trackCount} canciones", origin).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    if (list.any { it.source != Source.LOCAL }) {
                        Text(
                            "Las playlists de Spotify/YouTube vuelven a su contenido original si abres de nuevo su enlace.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        newName, { newName = it }, label = { Text("Nueva playlist") }, singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(enabled = newName.isNotBlank() && !busy, onClick = {
                        scope.launch {
                            val p = c.repository.createPlaylist(newName)
                            newName = ""
                            initial[p.id] = ToggleableState.Off
                            current[p.id] = ToggleableState.On
                            playlists = listOf(p) + playlists.orEmpty()
                        }
                    }) { Text("Crear") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && (toAdd.isNotEmpty() || toRemove.isNotEmpty()), onClick = {
                busy = true
                val adds = toAdd.toList()
                val removes = toRemove.toList()
                scope.launch {
                    // Las canciones vistas en línea se registran antes de ligarlas.
                    c.repository.saveTracks(tracks)
                    adds.forEach { c.repository.addToPlaylist(it, ids) }
                    removes.forEach { c.repository.removeFromPlaylist(it, ids) }
                    val queued = if (adds.isNotEmpty()) c.downloads.enqueueTracks(ids, adds.first()) else 0
                    val parts = buildList {
                        if (adds.isNotEmpty()) add("Agregada(s) a ${adds.size} playlist")
                        if (removes.isNotEmpty()) add("quitada(s) de ${removes.size} playlist")
                        if (queued > 0) add(
                            if (Storage.hasWriteAccess(context)) "$queued en cola de descarga"
                            else "$queued en cola; falta el permiso de almacenamiento (Configuración)"
                        )
                    }
                    busy = false
                    onDismiss()
                    snackbar.showSnackbar(parts.joinToString(", ").replaceFirstChar { it.uppercase() })
                }
            }) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Muestra el enlace de origen con botones para copiarlo o abrirlo. */
@Composable
private fun SourceUrlDialog(name: String, url: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val origin = when {
        "spotify.com" in url -> "Spotify"
        "deezer.com" in url -> "Deezer"
        "youtube.com" in url || "youtu.be" in url -> "YouTube"
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Link, null) },
        title = { Text("Enlace de origen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(listOfNotNull(name, origin).joinToString(" · "), fontWeight = FontWeight.SemiBold)
                // Seleccionable para copiar solo una parte si se quiere.
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(url, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                context.getSystemService(android.content.ClipboardManager::class.java)
                    ?.setPrimaryClip(android.content.ClipData.newPlainText("Enlace", url))
                onDismiss()
                scope.launch { snackbar.showSnackbar("Enlace copiado") }
            }) {
                Icon(Icons.Default.ContentCopy, null)
                Spacer(Modifier.width(6.dp))
                Text("Copiar")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                    onDismiss()
                }) { Text("Abrir") }
                TextButton(onClick = onDismiss) { Text("Cerrar") }
            }
        },
    )
}

@Composable
fun DeleteDownloadsDialog(tracks: List<TrackEntity>, name: String, onDone: (deleted: Boolean) -> Unit) {
    val c = appContainer()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDone(false) },
        title = { Text("Borrar descarga") },
        text = {
            Text(
                if (tracks.size == 1) "Se borrará el archivo de $name del teléfono. Seguirá en tus playlists y podrás escucharla en línea."
                else "Se borrarán ${tracks.size} archivos de $name del teléfono. Seguirán en tus playlists y podrás escucharlos en línea."
            )
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    val n = c.downloads.deleteDownloads(tracks)
                    onDone(true)
                    snackbar.showSnackbar("$n archivo(s) borrado(s)")
                }
            }) { Text("Borrar", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { onDone(false) }) { Text("Cancelar") } },
    )
}

@Composable
private fun DeletePlaylistDialog(playlist: PlaylistEntity, tracks: List<TrackEntity>, onDone: (deleted: Boolean) -> Unit) {
    val c = appContainer()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    var alsoFiles by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDone(false) },
        title = { Text("Eliminar \"${playlist.name}\"") },
        text = {
            Column {
                Text("Se elimina la lista. Las canciones siguen en sus discos.")
                Row(Modifier.clickable { alsoFiles = !alsoFiles }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = alsoFiles, onCheckedChange = { alsoFiles = it })
                    Text("Borrar también los archivos descargados que no estén en otra playlist")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    var files = 0
                    if (alsoFiles) {
                        // Una canción está "solo aquí" si ninguna otra playlist la contiene.
                        val onlyHere = tracks.filter { t ->
                            t.isDownloaded && c.repository.playlistMembership(listOf(t.id)).keys.all { it == playlist.id }
                        }
                        files = c.downloads.deleteDownloads(onlyHere)
                    }
                    c.repository.deletePlaylist(playlist.id)
                    onDone(true)
                    snackbar.showSnackbar(if (files > 0) "Playlist eliminada y $files archivo(s) borrado(s)" else "Playlist eliminada")
                }
            }) { Text("Eliminar", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { onDone(false) }) { Text("Cancelar") } },
    )
}
