package com.pmsc.music.data.settings

import android.content.Context
import android.os.Environment
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Formatos de salida que ofrece la pantalla de descarga. */
enum class AudioFormat(val label: String, val extension: String?, val bitrates: List<Int>) {
    MP3("MP3", "mp3", listOf(128, 192, 256, 320)),
    M4A("M4A (AAC)", "m4a", listOf(128, 192, 256)),
    OPUS("Opus", "opus", listOf(96, 128, 160)),
    FLAC("FLAC", "flac", emptyList()),

    /** Sin recodificar: el audio tal cual lo entrega YouTube (normalmente Opus ~130-160 kbps). */
    ORIGINAL("Original (sin recodificar)", null, emptyList());

    val hasBitrate: Boolean get() = bitrates.isNotEmpty()
    val defaultBitrate: Int? get() = bitrates.lastOrNull()
}

/** Redes en las que se permite descargar. La reproducción en línea no se ve afectada. */
enum class DownloadNetwork(val label: String, val description: String) {
    WIFI_ONLY("Solo Wi-Fi", "No usa datos móviles. Si se pierde el Wi-Fi, la descarga se pausa y continúa al volver."),
    WIFI_AND_MOBILE("Wi-Fi + datos móviles", "Descarga con cualquier conexión."),
    MOBILE_ONLY("Solo datos móviles", "Descarga únicamente con la red celular."),
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val parallelDownloads: Int = 2,
    val downloadNetwork: DownloadNetwork = DownloadNetwork.WIFI_ONLY,
    val downloadDir: String = defaultDownloadDir(),
    val audioFormat: AudioFormat = AudioFormat.MP3,
    val bitrateKbps: Int? = 320,
    val spotifyClientId: String = "",
    val spotifyClientSecret: String = "",
    val ytdlpChannel: String = "stable",
) {
    val dataDir: File get() = File(downloadDir, "data")
    val hasSpotifyCredentials: Boolean get() = spotifyClientId.isNotBlank() && spotifyClientSecret.isNotBlank()
}

fun defaultDownloadDir(): String =
    File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "PMsc").absolutePath

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val theme = stringPreferencesKey("theme")
        val parallel = intPreferencesKey("parallel_downloads")
        val network = stringPreferencesKey("download_network")
        val dir = stringPreferencesKey("download_dir")
        val format = stringPreferencesKey("audio_format")
        val bitrate = intPreferencesKey("bitrate")
        val spotifyId = stringPreferencesKey("spotify_client_id")
        val spotifySecret = stringPreferencesKey("spotify_client_secret")
        val channel = stringPreferencesKey("ytdlp_channel")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = settings.first()

    private fun Preferences.toSettings(): AppSettings {
        val format = this[Keys.format]?.let { runCatching { AudioFormat.valueOf(it) }.getOrNull() } ?: AudioFormat.MP3
        return AppSettings(
            themeMode = this[Keys.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            parallelDownloads = (this[Keys.parallel] ?: 2).coerceIn(1, 5),
            downloadNetwork = this[Keys.network]?.let { runCatching { DownloadNetwork.valueOf(it) }.getOrNull() }
                ?: DownloadNetwork.WIFI_ONLY,
            downloadDir = this[Keys.dir] ?: defaultDownloadDir(),
            audioFormat = format,
            bitrateKbps = if (format.hasBitrate) (this[Keys.bitrate] ?: format.defaultBitrate) else null,
            spotifyClientId = this[Keys.spotifyId].orEmpty(),
            spotifyClientSecret = this[Keys.spotifySecret].orEmpty(),
            ytdlpChannel = this[Keys.channel] ?: "stable",
        )
    }

    suspend fun setTheme(mode: ThemeMode) = context.dataStore.edit { it[Keys.theme] = mode.name }

    suspend fun setParallelDownloads(n: Int) = context.dataStore.edit { it[Keys.parallel] = n.coerceIn(1, 5) }

    suspend fun setDownloadNetwork(mode: DownloadNetwork) = context.dataStore.edit { it[Keys.network] = mode.name }

    suspend fun setDownloadDir(path: String?) = context.dataStore.edit {
        if (path.isNullOrBlank()) it.remove(Keys.dir) else it[Keys.dir] = path
    }

    suspend fun setAudioFormat(format: AudioFormat, bitrate: Int?) = context.dataStore.edit {
        it[Keys.format] = format.name
        if (bitrate != null) it[Keys.bitrate] = bitrate else it.remove(Keys.bitrate)
    }

    suspend fun setSpotifyCredentials(id: String, secret: String) = context.dataStore.edit {
        it[Keys.spotifyId] = id.trim()
        it[Keys.spotifySecret] = secret.trim()
    }

    suspend fun setYtdlpChannel(channel: String) = context.dataStore.edit { it[Keys.channel] = channel }
}
