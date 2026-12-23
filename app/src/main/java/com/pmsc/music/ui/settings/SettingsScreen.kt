package com.pmsc.music.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pmsc.music.data.settings.AppSettings
import com.pmsc.music.data.settings.DownloadNetwork
import com.pmsc.music.data.settings.ThemeMode
import com.pmsc.music.data.settings.defaultDownloadDir
import com.pmsc.music.ui.LocalSnackbar
import com.pmsc.music.ui.components.appContainer
import com.pmsc.music.util.Storage
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun SettingsScreen() {
    val c = appContainer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val s by c.settings.settings.collectAsStateWithLifecycle(AppSettings())

    var hasStorage by remember { mutableStateOf(Storage.hasWriteAccess(context)) }
    LifecycleResumeEffect(Unit) {
        hasStorage = Storage.hasWriteAccess(context)
        onPauseOrDispose { }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        val path = uri?.let { Storage.treeUriToPath(it) }
        if (path != null) scope.launch { c.settings.setDownloadDir(path) }
    }
    val dbExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.sqlite3")) { uri ->
        if (uri != null) scope.launch {
            val msg = runCatching { c.exporter.exportDatabase(uri) }.fold({ "Base de datos exportada" }, { "Error: ${it.message}" })
            snackbar.showSnackbar(msg)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Configuración", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

        Section("Tema") {
            listOf(ThemeMode.SYSTEM to "Sistema", ThemeMode.LIGHT to "Claro", ThemeMode.DARK to "Oscuro").forEach { (mode, label) ->
                Row(
                    Modifier.fillMaxWidth()
                        .selectable(selected = s.themeMode == mode, role = Role.RadioButton) { scope.launch { c.settings.setTheme(mode) } }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.themeMode == mode, onClick = null)
                    Spacer(Modifier.width(12.dp))
                    Text(label)
                }
            }
        }

        Section("Descargas") {
            var parallel by remember(s.parallelDownloads) { mutableFloatStateOf(s.parallelDownloads.toFloat()) }
            Text("Descargas paralelas: ${parallel.toInt()}")
            Slider(
                value = parallel,
                onValueChange = { parallel = it },
                onValueChangeFinished = { scope.launch { c.settings.setParallelDownloads(parallel.toInt()) } },
                valueRange = 1f..5f,
                steps = 3,
            )
            Spacer(Modifier.height(8.dp))
            Text("Red para descargar", fontWeight = FontWeight.SemiBold)
            DownloadNetwork.entries.forEach { mode ->
                Row(
                    Modifier.fillMaxWidth()
                        .selectable(selected = s.downloadNetwork == mode, role = Role.RadioButton) {
                            scope.launch { c.settings.setDownloadNetwork(mode) }
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.downloadNetwork == mode, onClick = null)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(mode.label + if (mode == DownloadNetwork.WIFI_ONLY) " (recomendado)" else "")
                        Text(mode.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(
                "Solo aplica a descargas. Reproducir en línea usa la conexión disponible.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Text("Carpeta de descargas", fontWeight = FontWeight.SemiBold)
            Text(s.downloadDir, style = MaterialTheme.typography.bodySmall)
            Text("Exportaciones JSON: ${s.dataDir.absolutePath}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { folderPicker.launch(null) }) { Text("Cambiar") }
                if (s.downloadDir != defaultDownloadDir()) {
                    TextButton(onClick = { scope.launch { c.settings.setDownloadDir(null) } }) { Text("Restablecer") }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                if (hasStorage) "Permiso de almacenamiento: concedido" else "Permiso de almacenamiento: falta \"Acceso a todos los archivos\"",
                color = if (hasStorage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
            if (!hasStorage) {
                Button(onClick = { Storage.allFilesAccessIntent(context)?.let { context.startActivity(it) } }) { Text("Conceder permiso") }
            }
            val pending by c.downloads.observePending().collectAsStateWithLifecycle(0)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("En cola: $pending", modifier = Modifier.weight(1f))
                TextButton(onClick = { scope.launch { c.downloads.retryFailed() } }) { Text("Reintentar fallidas") }
                TextButton(onClick = { scope.launch { c.downloads.cancelQueued() } }, enabled = pending > 0) { Text("Cancelar cola") }
            }
        }

        EngineSection(s)

        SpotifySection(s)

        Section("Datos") {
            Text("Base de datos Room con todo el registro (canciones, discos, playlists, descargas, letras).", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { dbExport.launch("pmsc_${LocalDate.now()}.sqlite") }) { Text("Exportar base de datos (.sqlite)") }
        }
    }
}

@Composable
private fun EngineSection(s: AppSettings) {
    val c = appContainer()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    var version by remember { mutableStateOf<String?>(null) }
    var updating by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { version = c.engine.version() }

    Section("Motor de descarga") {
        Text("yt-dlp: ${version ?: "inicializando…"}")
        Text(
            "Se usa para leer enlaces de YouTube, encontrar el audio de cada canción, reproducir en línea y descargar. " +
                "Si YouTube cambia algo y deja de funcionar, actualízalo aquí.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("stable" to "Estable", "nightly" to "Nightly").forEach { (id, label) ->
                FilterChip(selected = s.ytdlpChannel == id, onClick = { scope.launch { c.settings.setYtdlpChannel(id) } }, label = { Text(label) })
            }
        }
        Button(
            enabled = !updating,
            onClick = {
                updating = true
                scope.launch {
                    val msg = runCatching { c.engine.update(nightly = s.ytdlpChannel == "nightly") }
                        .fold({ if (it) "yt-dlp actualizado" else "yt-dlp ya está en la última versión" }, { "Error al actualizar: ${it.message}" })
                    version = c.engine.version()
                    updating = false
                    snackbar.showSnackbar(msg)
                }
            },
        ) {
            if (updating) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
            Text("Actualizar yt-dlp")
        }
    }
}

@Composable
private fun SpotifySection(s: AppSettings) {
    val c = appContainer()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    var id by remember(s.spotifyClientId) { mutableStateOf(s.spotifyClientId) }
    var secret by remember(s.spotifyClientSecret) { mutableStateOf(s.spotifyClientSecret) }

    Section("Spotify (lectura de enlaces)") {
        Text(
            "Opcional. Sin credenciales, las playlists se leen completas desde la página web de Spotify " +
                "(si falla, se usa un respaldo limitado a ~100 canciones). Con Client ID/Secret de developer.spotify.com " +
                "se usa la API oficial. Spotify exige que el dueño de la app tenga Premium.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(id, { id = it }, label = { Text("Client ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            secret, { secret = it }, label = { Text("Client Secret") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch {
                    c.settings.setSpotifyCredentials(id, secret)
                    val msg = if (id.isBlank() || secret.isBlank()) "Credenciales eliminadas"
                    else c.spotify.testCredentials().fold({ "Conexión con Spotify correcta" }, { "Error: ${it.message}" })
                    snackbar.showSnackbar(msg)
                }
            }) { Text("Guardar y probar") }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            content()
        }
    }
}
