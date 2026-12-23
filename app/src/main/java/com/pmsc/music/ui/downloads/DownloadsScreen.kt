package com.pmsc.music.ui.downloads

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pmsc.music.AppContainer
import com.pmsc.music.data.db.AlbumType
import com.pmsc.music.data.db.DownloadItem
import com.pmsc.music.data.db.DownloadStatus
import com.pmsc.music.ui.LocalSnackbar
import com.pmsc.music.ui.components.Cover
import com.pmsc.music.ui.components.EmptyMessage
import com.pmsc.music.ui.components.appContainer
import com.pmsc.music.ui.download.DownloadErrors
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class GroupInfo(val title: String, val subtitle: String?, val cover: String?)

/** Todas las descargas pedidas desde un mismo disco o playlist. */
data class DownloadGroup(val collectionId: String?, val info: GroupInfo, val items: List<DownloadItem>) {
    val total get() = items.size
    val done get() = items.count { it.status == DownloadStatus.DONE }
    val failed get() = items.count { it.status == DownloadStatus.FAILED }
    val queued get() = items.count { it.status == DownloadStatus.QUEUED }
    val running get() = items.count { it.status == DownloadStatus.RUNNING }
    val active get() = queued + running > 0
    val fraction: Float
        get() = ((done + items.filter { it.status == DownloadStatus.RUNNING }.sumOf { it.progress.toDouble() }.toFloat()) / total)
            .coerceIn(0f, 1f)
    val lastAdded get() = items.maxOf { it.createdAt }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsViewModel(private val c: AppContainer) : ViewModel() {
    private val dao = c.db.downloadDao()
    private val infoCache = mutableMapOf<String?, GroupInfo>()

    /** Grupos activos primero; dentro de cada bloque, lo agregado más recientemente arriba. */
    val groups = dao.observeQueueItems().mapLatest { items ->
        items.groupBy { it.collectionId }
            .map { (cid, list) -> DownloadGroup(cid, info(cid, list), list) }
            .sortedWith(compareByDescending<DownloadGroup> { it.active }.thenByDescending { it.lastAdded })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private suspend fun info(cid: String?, list: List<DownloadItem>): GroupInfo = infoCache.getOrPut(cid) {
        val first = list.first()
        when {
            cid == null -> GroupInfo("Canciones sueltas", null, first.coverUrl)
            else -> c.repository.album(cid)?.let { a ->
                val type = if (AlbumType.isSingleLike(a.type)) "Sencillo" else "Álbum"
                GroupInfo(a.title, "$type · ${a.artistName}", a.coverUrl)
            } ?: c.repository.playlist(cid)?.let { p ->
                GroupInfo(p.name, "Playlist", p.coverUrl ?: first.coverUrl)
            } ?: GroupInfo(first.title ?: "Canción", first.artists, first.coverUrl)
        }
    }

    fun cancel(g: DownloadGroup) = viewModelScope.launch { dao.cancelQueuedFor(g.collectionId) }
    fun retry(g: DownloadGroup) = viewModelScope.launch { dao.retryFailedFor(g.collectionId); c.downloads.start() }
    fun retryAll() = viewModelScope.launch { c.downloads.retryFailed() }
    fun cancelAll() = viewModelScope.launch { c.downloads.cancelQueued() }
    fun clearFinished() = viewModelScope.launch { dao.clearFinished() }
}

@Composable
fun DownloadsScreen() {
    val c = appContainer()
    val vm = viewModel { DownloadsViewModel(c) }
    val groups by vm.groups.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var errorFor by remember { mutableStateOf<DownloadItem?>(null) }

    Column(Modifier.fillMaxSize()) {
        Text(
            "Descargas", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp),
        )
        val list = groups ?: return@Column
        if (list.isEmpty()) {
            EmptyMessage("No hay descargas. Lo que descargues desde un disco o playlist aparecerá aquí.")
            return@Column
        }

        // Resumen general
        val total = list.sumOf { it.total }
        val done = list.sumOf { it.done }
        val pending = list.sumOf { it.queued + it.running }
        val failed = list.sumOf { it.failed }
        Text(
            listOfNotNull(
                "$done de $total archivos",
                if (pending > 0) "$pending pendientes" else null,
                if (failed > 0) "$failed con error" else null,
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            if (failed > 0) TextButton(onClick = { vm.retryAll() }) { Text("Reintentar fallidas") }
            if (pending > 0) TextButton(onClick = { vm.cancelAll() }) { Text("Cancelar cola") }
            if (list.any { !it.active }) TextButton(onClick = {
                vm.clearFinished()
                scope.launch { snackbar.showSnackbar("Se limpió el historial de descargas terminadas") }
            }) { Text("Limpiar terminadas") }
        }
        HorizontalDivider()

        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.collectionId ?: "_sueltas" }) { g ->
                GroupCard(g, Modifier.animateItem(), onCancel = { vm.cancel(g) }, onRetry = { vm.retry(g) }, onShowError = { errorFor = it })
            }
        }
    }

    errorFor?.let { item ->
        val (reason, hint) = DownloadErrors.explain(item.message.orEmpty())
        AlertDialog(
            onDismissRequest = { errorFor = null },
            icon = { Icon(Icons.Default.ErrorOutline, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("No se pudo descargar") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(listOfNotNull(item.title, item.artists).joinToString(" · "), fontWeight = FontWeight.SemiBold)
                    Text(reason)
                    hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    item.message?.takeIf { it.isNotBlank() && it != reason }?.let {
                        Text("Detalle: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 6, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { errorFor = null }) { Text("Cerrar") } },
        )
    }
}

@Composable
private fun GroupCard(g: DownloadGroup, modifier: Modifier, onCancel: () -> Unit, onRetry: () -> Unit, onShowError: (DownloadItem) -> Unit) {
    // Los grupos en curso se muestran abiertos; los terminados, cerrados.
    var expanded by rememberSaveable(g.collectionId) { mutableStateOf(g.active) }
    Card(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), shape = MaterialTheme.shapes.large) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(g.info.cover, 56.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(g.info.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    g.info.subtitle?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    Text(
                        listOfNotNull(
                            "${g.done} de ${g.total}",
                            if (g.running > 0) "${g.running} en curso" else null,
                            if (g.queued > 0) "${g.queued} en cola" else null,
                            if (g.failed > 0) "${g.failed} con error" else null,
                            if (!g.active && g.failed == 0) "completo" else null,
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (g.failed > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (expanded) "Ocultar" else "Ver canciones")
            }
            LinearProgressIndicator(
                progress = { g.fraction },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
            Row(Modifier.padding(horizontal = 4.dp)) {
                if (g.queued > 0) TextButton(onClick = onCancel) { Text("Cancelar pendientes") }
                if (g.failed > 0) TextButton(onClick = onRetry) { Text("Reintentar fallidas") }
            }
            AnimatedVisibility(expanded) {
                Column(Modifier.padding(bottom = 8.dp)) {
                    // Orden: en curso, con error, en cola, terminadas.
                    val order = mapOf(DownloadStatus.RUNNING to 0, DownloadStatus.FAILED to 1, DownloadStatus.QUEUED to 2, DownloadStatus.DONE to 3)
                    g.items.sortedBy { order[it.status] ?: 4 }.forEach { item -> ItemRow(item, onShowError) }
                }
            }
        }
    }
}

@Composable
private fun ItemRow(item: DownloadItem, onShowError: (DownloadItem) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(item.title ?: item.trackId, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            item.artists?.let {
                Text(it, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            when (item.status) {
                DownloadStatus.DONE -> Icon(Icons.Default.CheckCircle, "Descargada", tint = MaterialTheme.colorScheme.primary)
                DownloadStatus.RUNNING -> CircularProgressIndicator(progress = { item.progress }, modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                DownloadStatus.QUEUED -> Icon(Icons.Default.Schedule, "En cola", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                DownloadStatus.FAILED -> IconButton(onClick = { onShowError(item) }) {
                    Icon(Icons.Default.ErrorOutline, "Ver error", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
