package com.pmsc.music.ui.download

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pmsc.music.AppContainer
import com.pmsc.music.data.db.DownloadEntity
import com.pmsc.music.data.db.DownloadStatus
import com.pmsc.music.data.db.Source
import com.pmsc.music.data.db.TrackEntity
import com.pmsc.music.data.model.CollectionKind
import com.pmsc.music.data.model.MusicCollection
import com.pmsc.music.data.settings.AudioFormat
import com.pmsc.music.ui.LocalSnackbar
import com.pmsc.music.ui.Navigator
import com.pmsc.music.ui.artist.Ui
import com.pmsc.music.ui.components.Cover
import com.pmsc.music.ui.components.ErrorMessage
import com.pmsc.music.ui.components.Loading
import com.pmsc.music.ui.components.TrackRow
import com.pmsc.music.ui.components.appContainer
import com.pmsc.music.util.NetworkPolicy
import com.pmsc.music.util.Storage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadViewModel(private val c: AppContainer, private val source: String) : ViewModel() {
    private val _collection = MutableStateFlow<Ui<MusicCollection>>(Ui.Loading)
    val collection = _collection.asStateFlow()

    /** Ids seleccionados (por defecto: todas las canciones). */
    private val _selected = MutableStateFlow<Set<String>>(emptySet())
    val selected = _selected.asStateFlow()

    val format = MutableStateFlow(AudioFormat.MP3)
    val bitrate = MutableStateFlow<Int?>(320)

    /** Estado actualizado desde Room (para saber qué ya está descargado). */
    val storedTracks = _collection.flatMapLatest { ui ->
        if (ui is Ui.Ready) c.repository.observeTracksByIds(ui.data.tracks.map { it.id }).map { list -> list.associateBy { it.id } }
        else flowOf(emptyMap())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val downloads = _collection.flatMapLatest { ui ->
        if (ui is Ui.Ready) c.downloads.observeForTracks(ui.data.tracks.map { it.id }).map { list -> list.associateBy { it.trackId } }
        else emptyFlow()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    init {
        viewModelScope.launch {
            val s = c.settings.current()
            format.value = s.audioFormat
            bitrate.value = s.bitrateKbps
        }
        load()
    }

    fun load() {
        _collection.value = Ui.Loading
        viewModelScope.launch {
            runCatching { c.loader.load(source) }
                .onSuccess { col ->
                    // Se registra en Room (sin marcar como descargado) para poder reproducir en línea.
                    c.repository.saveCollection(col, markDownloaded = false)
                    _selected.value = col.tracks.map { it.id }.toSet()
                    _collection.value = Ui.Ready(col)
                }
                .onFailure { _collection.value = Ui.Error(it.message ?: "No se pudo leer el enlace") }
        }
    }

    fun toggle(id: String) = _selected.update { if (id in it) it - id else it + id }
    /** Marca o desmarca las canciones indicadas (las de la pestaña visible). */
    fun select(ids: List<String>, on: Boolean) = _selected.update { if (on) it + ids else it - ids.toSet() }

    fun setFormat(f: AudioFormat) {
        format.value = f
        bitrate.value = if (f.hasBitrate) (bitrate.value?.takeIf { it in f.bitrates } ?: f.defaultBitrate) else null
    }

    fun setBitrate(b: Int) { bitrate.value = b }

    suspend fun download(): Int {
        val col = (collection.value as? Ui.Ready)?.data ?: return 0
        return c.downloads.enqueue(col, selected.value, format.value, bitrate.value)
    }

    private suspend fun replace(col: MusicCollection) {
        c.repository.saveCollection(col, markDownloaded = false)
        _collection.value = Ui.Ready(col)
    }

    fun suggestion() = (collection.value as? Ui.Ready)?.data?.let { c.editor.suggest(it) }

    /** Guarda artista/disco escritos a mano. */
    suspend fun applyManual(artist: String, album: String, year: String, asAlbum: Boolean) {
        val col = (collection.value as? Ui.Ready)?.data ?: return
        replace(c.editor.applyManual(col, artist, album, year, asAlbum))
    }

    /** Busca el disco oficial y copia sus datos. Devuelve el mensaje para el usuario. */
    suspend fun matchCatalog(artist: String, album: String): String {
        val col = (collection.value as? Ui.Ready)?.data ?: return ""
        return runCatching { c.editor.matchCatalog(col, artist, album) }.fold(
            { (updated, matched) ->
                replace(updated)
                "Disco oficial encontrado: $matched de ${col.tracks.size} canciones emparejadas"
            },
            { it.message ?: "No se pudo buscar en el catálogo" },
        )
    }

    fun play(index: Int) {
        val col = (collection.value as? Ui.Ready)?.data ?: return
        c.player.play(col.tracks, index)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadScreen(source: String, nav: Navigator) {
    val c = appContainer()
    val vm = viewModel(key = source) { DownloadViewModel(c, source) }
    val state by vm.collection.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Descargar") },
            navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } },
        )
        when (val s = state) {
            Ui.Loading -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Loading(Modifier.weight(1f))
                Text(
                    "Leyendo lista de canciones…", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
            is Ui.Error -> ErrorMessage(s.message, onRetry = vm::load)
            is Ui.Ready -> DownloadContent(vm, s.data)
        }
    }
}

@Composable
private fun DownloadContent(vm: DownloadViewModel, col: MusicCollection) {
    val c = appContainer()
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val stored by vm.storedTracks.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val format by vm.format.collectAsStateWithLifecycle()
    val bitrate by vm.bitrate.collectAsStateWithLifecycle()
    val player by c.player.state.collectAsStateWithLifecycle()
    var askPermission by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(TrackTab.ALL) }
    /** Canción cuyo error se muestra en el diálogo (al tocar el ícono rojo). */
    var errorFor by remember { mutableStateOf<Pair<TrackEntity, String>?>(null) }
    // Índice original para reproducir en el orden de la lista aunque se vea filtrada.
    val visible = col.tracks.withIndex().filter { (_, t) ->
        val done = (stored[t.id] ?: t).isDownloaded
        when (tab) {
            TrackTab.ALL -> true
            TrackTab.PROCESSED -> done
            TrackTab.PENDING -> !done
        }
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f)) {
            item {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(col.coverUrl, 96.dp)
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(
                            when (col.kind) {
                                CollectionKind.ALBUM -> "Álbum"
                                CollectionKind.PLAYLIST -> "Playlist"
                                CollectionKind.TRACK -> "Canción"
                            },
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                        )
                        Text(col.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(col.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        Text(listOfNotNull("${col.tracks.size} canciones", com.pmsc.music.ui.components.formatTotalDuration(col.tracks)).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        // Listas de YouTube: permitir corregir artista y disco (el canal no es el artista).
                        if (col.tracks.firstOrNull()?.source == Source.YOUTUBE) {
                            TextButton(onClick = { showEdit = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                                Icon(Icons.Default.Edit, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Corregir artista / disco")
                            }
                        }
                    }
                }
            }
            col.warning?.let { warning ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                            Spacer(Modifier.width(12.dp))
                            Text(warning, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item {
                // Opciones de formato y bitrate
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Picker(
                        label = "Formato", value = format.label,
                        options = AudioFormat.entries.map { it.label to { vm.setFormat(it) } },
                        modifier = Modifier.weight(1f),
                    )
                    Picker(
                        label = "Bitrate",
                        value = if (format.hasBitrate) "${bitrate ?: format.defaultBitrate} kbps" else "—",
                        options = format.bitrates.map { "$it kbps" to { vm.setBitrate(it) } },
                        enabled = format.hasBitrate,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    "El audio de origen viene de YouTube Music (~128–160 kbps). Subir el bitrate no mejora la calidad real.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            item {
                // Pestañas: todas / procesadas (archivo descargado) / no procesadas (pendientes o con error).
                val processedCount = col.tracks.count { (stored[it.id] ?: it).isDownloaded }
                val counts = listOf(col.tracks.size, processedCount, col.tracks.size - processedCount)
                androidx.compose.material3.PrimaryTabRow(selectedTabIndex = tab.ordinal) {
                    TrackTab.entries.forEach { t ->
                        androidx.compose.material3.Tab(
                            selected = tab == t,
                            onClick = { tab = t },
                            text = { Text("${t.label} (${counts[t.ordinal]})", maxLines = 1) },
                        )
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { vm.select(visible.map { it.value.id }, true) }) { Text("Todo") }
                    TextButton(onClick = { vm.select(visible.map { it.value.id }, false) }) { Text("Nada") }
                    Spacer(Modifier.weight(1f))
                    Text("${selected.size} de ${col.tracks.size} seleccionadas", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.width(8.dp))
                }
                HorizontalDivider()
            }
            if (visible.isEmpty()) {
                item {
                    Text(
                        if (tab == TrackTab.PROCESSED) "Aún no hay canciones descargadas de esta lista." else "Todas las canciones ya están descargadas.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                    )
                }
            }
            items(visible, key = { it.value.id }) { (index, t) ->
                val track: TrackEntity = stored[t.id] ?: t
                TrackRow(
                    track = track,
                    onClick = { vm.toggle(t.id) },
                    number = if (col.kind == CollectionKind.ALBUM) (t.trackNumber ?: index + 1) else index + 1,
                    showCover = col.kind == CollectionKind.PLAYLIST,
                    isCurrent = player.mediaId == t.id,
                    leading = { Checkbox(checked = t.id in selected, onCheckedChange = { vm.toggle(t.id) }) },
                    trailing = {
                        DownloadState(downloads[t.id], track.isDownloaded) { errorFor = track to (downloads[t.id]?.message ?: "") }
                        IconButton(onClick = { vm.play(index) }) { Icon(Icons.Default.PlayArrow, "Reproducir en línea") }
                    },
                )
            }
        }
        Surface(tonalElevation = 4.dp) {
          Column {
            DownloadProgressPanel(downloads.values.filter { it.collectionId == col.id && it.status != DownloadStatus.CANCELED })
            Button(
                onClick = {
                    if (!Storage.hasWriteAccess(context)) {
                        askPermission = true
                    } else scope.launch {
                        val n = vm.download()
                        val mode = c.settings.current().downloadNetwork
                        val msg = when {
                            n == 0 -> "Nada nuevo que descargar"
                            !NetworkPolicy.allows(context, mode) ->
                                "$n canciones en cola. ${NetworkPolicy.waitingReason(context, mode)}"
                            else -> "$n canciones en cola de descarga"
                        }
                        snackbar.showSnackbar(msg)
                    }
                },
                enabled = selected.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) {
                Icon(Icons.Default.Download, null)
                Spacer(Modifier.width(8.dp))
                Text("Descargar (${selected.size})")
            }
          }
        }
    }

    if (askPermission) StoragePermissionDialog(context) { askPermission = false }
    errorFor?.let { (track, raw) ->
        val (reason, hint) = DownloadErrors.explain(raw)
        AlertDialog(
            onDismissRequest = { errorFor = null },
            icon = { Icon(Icons.Default.ErrorOutline, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("No se pudo descargar") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${track.title} · ${track.artists}", fontWeight = FontWeight.SemiBold)
                    Text(reason)
                    hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (raw.isNotBlank() && raw != reason) {
                        Text(
                            "Detalle: $raw", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 6, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { errorFor = null }) { Text("Cerrar") } },
        )
    }
    if (showEdit) EditMetadataDialog(vm, onDone = { msg ->
        showEdit = false
        if (msg != null) scope.launch { snackbar.showSnackbar(msg) }
    })
}

/**
 * Recuadro con el avance de las descargas pedidas desde esta lista: cuántos archivos ya quedaron
 * completos, la barra de progreso y la canción en curso.
 */
@Composable
private fun DownloadProgressPanel(batch: List<DownloadEntity>) {
    if (batch.isEmpty()) return
    val total = batch.size
    val done = batch.count { it.status == DownloadStatus.DONE }
    val failed = batch.count { it.status == DownloadStatus.FAILED }
    val running = batch.filter { it.status == DownloadStatus.RUNNING }
    val queued = batch.count { it.status == DownloadStatus.QUEUED }
    val active = running.isNotEmpty() || queued > 0
    // Los archivos terminados cuentan completos; los que están en curso, según su avance.
    val fraction = ((done + running.sumOf { it.progress.toDouble() }.toFloat()) / total).coerceIn(0f, 1f)

    Card(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (active) "Descargando…" else if (failed > 0) "Descarga terminada con errores" else "Descarga completa",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text("$done de $total archivos", style = MaterialTheme.typography.labelLarge)
            }
            androidx.compose.material3.LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            val details = buildList {
                if (running.isNotEmpty()) add("${running.size} en curso")
                if (queued > 0) add("$queued en cola")
                if (failed > 0) add("$failed con error")
            }
            if (details.isNotEmpty()) {
                Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private enum class TrackTab(val label: String) { ALL("Todas"), PROCESSED("Procesadas"), PENDING("No procesadas") }

/** Traduce los errores de yt-dlp/red a un motivo entendible y una sugerencia. */
internal object DownloadErrors {
    fun explain(raw: String): Pair<String, String?> {
        val m = raw.lowercase()
        return when {
            "premium" in m ->
                "Este contenido solo está disponible para YouTube Music Premium." to
                    "Busca otra versión del disco o la canción (por ejemplo, una lista subida por otro usuario) y ábrela con su enlace."
            "confirm your age" in m || "age-restricted" in m || "inappropriate for some users" in m ->
                "El video tiene restricción de edad y no se puede obtener sin iniciar sesión." to
                    "Prueba con otra versión de la canción, por ejemplo la de YouTube Music (canal \"Artista - Topic\")."
            "not available in your country" in m || "blocked it in your country" in m || "geo" in m ->
                "El video no está disponible en tu país." to "Prueba con otra versión de la canción."
            "private video" in m -> "El video es privado." to null
            "unavailable" in m || "removed" in m || "terminated" in m ->
                "El video ya no está disponible en YouTube." to "Prueba con otra versión de la canción."
            "no se encontró la canción en youtube" in m ->
                "No se encontró esta canción en YouTube Music." to
                    "Puede que no exista en el catálogo gratuito. Busca un enlace de YouTube con la canción y ábrelo en la app."
            "sign in to confirm you" in m || "bot" in m ->
                "YouTube bloqueó temporalmente las descargas por exceso de solicitudes." to
                    "Espera unos minutos, baja las descargas paralelas en Configuración o actualiza yt-dlp."
            "http error 403" in m ->
                "YouTube rechazó la descarga (error 403)." to "Actualiza yt-dlp en Configuración > Motor de descarga y vuelve a intentar."
            "timed out" in m || "timeout" in m || "unable to resolve" in m || "network" in m || "connection" in m ->
                "Falló la conexión durante la descarga." to "Revisa tu conexión y vuelve a pulsar Descargar."
            "permission" in m || "eacces" in m || "no space" in m ->
                "No se pudo guardar el archivo en el teléfono." to "Revisa el permiso de almacenamiento y el espacio libre."
            raw.isBlank() -> "La descarga falló sin un motivo detallado." to null
            else -> "La descarga falló." to "Vuelve a pulsar Descargar para reintentar; si sigue fallando, actualiza yt-dlp."
        }
    }
}

@Composable
private fun DownloadState(d: DownloadEntity?, downloaded: Boolean, onShowError: () -> Unit) {
    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
        when {
            downloaded -> Icon(Icons.Default.CheckCircle, "Descargada", tint = MaterialTheme.colorScheme.primary)
            d?.status == DownloadStatus.RUNNING -> CircularProgressIndicator(
                progress = { d.progress }, modifier = Modifier.size(22.dp), strokeWidth = 2.dp,
            )
            d?.status == DownloadStatus.QUEUED -> Icon(Icons.Default.Schedule, "En cola")
            d?.status == DownloadStatus.FAILED -> IconButton(onClick = onShowError) {
                Icon(Icons.Default.ErrorOutline, "Ver error", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
fun Picker(
    label: String,
    value: String,
    options: List<Pair<String, () -> Unit>>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, enabled = enabled && options.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall)
                Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ArrowDropDown, null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (text, action) ->
                DropdownMenuItem(text = { Text(text) }, onClick = { action(); open = false })
            }
        }
    }
}

/**
 * Formulario para registrar una lista de YouTube con el artista y disco reales.
 * "Buscar disco oficial" copia los datos del catálogo; "Guardar" usa lo escrito tal cual.
 */
@Composable
private fun EditMetadataDialog(vm: DownloadViewModel, onDone: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    val initial = remember { vm.suggestion() }
    var artist by remember { mutableStateOf(initial?.artist.orEmpty()) }
    var album by remember { mutableStateOf(initial?.album.orEmpty()) }
    var year by remember { mutableStateOf("") }
    var asAlbum by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val valid = artist.isNotBlank() && (!asAlbum || album.isNotBlank())

    AlertDialog(
        onDismissRequest = { if (!busy) onDone(null) },
        title = { Text("Corregir artista / disco") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(artist, { artist = it }, label = { Text("Artista") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(album, { album = it }, label = { Text("Disco") }, singleLine = true, enabled = asAlbum, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    year, { if (it.length <= 4 && it.all(Char::isDigit)) year = it }, label = { Text("Año (opcional)") },
                    singleLine = true, enabled = asAlbum, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = asAlbum, onCheckedChange = { asAlbum = it })
                    Text("Registrar como disco (en el orden de la lista)")
                }
                Text(
                    "\"Buscar disco oficial\" toma del catálogo los nombres, el orden oficial, la portada y la fecha. " +
                        "El audio sigue saliendo de estos videos.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (busy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = valid && asAlbum && !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    val msg = vm.matchCatalog(artist, album)
                    busy = false
                    if (msg.startsWith("Disco oficial")) onDone(msg) else error = "$msg. Puedes guardar los datos a mano."
                }
            }) { Text("Buscar disco oficial") }
        },
        dismissButton = {
            TextButton(enabled = valid && !busy, onClick = {
                scope.launch { vm.applyManual(artist, album, year, asAlbum); onDone("Datos guardados") }
            }) { Text("Guardar así") }
        },
    )
}

@Composable
fun StoragePermissionDialog(context: Context, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Permiso de almacenamiento") },
        text = { Text("Para guardar la música en Music/PMsc, Android requiere conceder \"Acceso a todos los archivos\" a PMsc.") },
        confirmButton = {
            TextButton(onClick = {
                Storage.allFilesAccessIntent(context)?.let { context.startActivity(it) }
                onDismiss()
            }) { Text("Abrir configuración") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
