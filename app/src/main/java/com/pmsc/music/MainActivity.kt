package com.pmsc.music

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pmsc.music.data.CollectionLoader
import com.pmsc.music.data.settings.AppSettings
import com.pmsc.music.ui.PMscRoot
import com.pmsc.music.ui.theme.PMscTheme
import kotlinx.coroutines.flow.MutableSharedFlow

/** Acción pendiente que la UI debe ejecutar (enlace compartido, abrir reproductor). */
sealed interface ExternalAction {
    data class OpenUrl(val url: String) : ExternalAction
    data object OpenPlayer : ExternalAction
}

class MainActivity : ComponentActivity() {

    private val actions = MutableSharedFlow<ExternalAction>(replay = 1, extraBufferCapacity = 4)

    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as PMscApp).container
        container.player.connect()

        // Android 13+: notificaciones. Android 8-10: permiso clásico de almacenamiento.
        // (Android 11+ usa "Acceso a todos los archivos", que se pide desde Configuración/Descargar.)
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (needed.isNotEmpty()) permissions.launch(needed.toTypedArray())
        handleIntent(intent)

        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle(AppSettings())
            PMscTheme(settings.themeMode) {
                PMscRoot(container = container, actions = actions)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) {
            actions.tryEmit(ExternalAction.OpenPlayer)
        }
        if (intent.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            CollectionLoader.extractSupportedUrl(text)?.let { actions.tryEmit(ExternalAction.OpenUrl(it)) }
        }
    }

    companion object {
        const val EXTRA_OPEN_PLAYER = "open_player"
    }
}
