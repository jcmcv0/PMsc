package com.pmsc.music.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import com.pmsc.music.ui.theme.Motion
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.pmsc.music.AppContainer
import com.pmsc.music.ExternalAction
import com.pmsc.music.ui.album.OnlineAlbumScreen
import com.pmsc.music.ui.artist.ArtistScreen
import com.pmsc.music.ui.components.MiniPlayer
import com.pmsc.music.ui.download.DownloadScreen
import com.pmsc.music.ui.home.HomeScreen
import com.pmsc.music.ui.library.LibraryAlbumScreen
import com.pmsc.music.ui.library.LibraryArtistScreen
import com.pmsc.music.ui.library.LibraryPlaylistScreen
import com.pmsc.music.ui.library.LibraryScreen
import com.pmsc.music.ui.player.PlayerScreen
import com.pmsc.music.ui.settings.SettingsScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

@Serializable object HomeRoute
@Serializable object LibraryRoute
@Serializable object SettingsRoute
@Serializable object DownloadsRoute
@Serializable data class ArtistRoute(val id: String, val name: String)
@Serializable data class AlbumRoute(val id: String)
/** source = enlace de Spotify/YouTube o id de catálogo ("dz:album:..", "dz:..") */
@Serializable data class DownloadRoute(val source: String)
@Serializable data class LibraryPlaylistRoute(val id: String)
@Serializable data class LibraryAlbumRoute(val id: String)
@Serializable data class LibraryArtistRoute(val name: String)

/** Acciones de navegación comunes para las pantallas. */
class Navigator(private val nav: NavHostController, val openPlayer: () -> Unit) {
    fun artist(id: String, name: String) = nav.navigate(ArtistRoute(id, name))
    fun album(id: String) = nav.navigate(AlbumRoute(id))
    fun download(source: String) = nav.navigate(DownloadRoute(source))
    fun libraryPlaylist(id: String) = nav.navigate(LibraryPlaylistRoute(id))
    fun libraryAlbum(id: String) = nav.navigate(LibraryAlbumRoute(id))
    fun libraryArtist(name: String) = nav.navigate(LibraryArtistRoute(name))
    fun back() = nav.popBackStack()
}

val LocalSnackbar = compositionLocalOf { SnackbarHostState() }

@Composable
fun PMscRoot(container: AppContainer, actions: Flow<ExternalAction>) {
    val nav = rememberNavController()
    var showPlayer by rememberSaveable { mutableStateOf(false) }
    // Disco abierto desde la portada: al regresar de él se vuelve a mostrar el reproductor.
    var coverOpening by remember { mutableStateOf(false) }
    var returnFlip by remember { mutableStateOf(false) }
    var coverOrigin by rememberSaveable { mutableStateOf<String?>(null) }
    var coverAlbumEntry by rememberSaveable { mutableStateOf<String?>(null) }
    val navigator = remember(nav) { Navigator(nav) { showPlayer = true } }
    val snackbar = remember { SnackbarHostState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val playerState by container.player.state.collectAsStateWithLifecycle()
    val pendingDownloads by container.downloads.observePending().collectAsStateWithLifecycle(0)

    LaunchedEffect(Unit) {
        actions.collect { action ->
            when (action) {
                is ExternalAction.OpenUrl -> navigator.download(action.url)
                ExternalAction.OpenPlayer -> showPlayer = true
            }
        }
    }
    LaunchedEffect(Unit) { container.player.errors.collect { snackbar.showSnackbar(it) } }

    // Regreso del disco abierto con la portada: si se volvió a la pantalla de origen con "atrás",
    // el reproductor reaparece con el giro inverso. Si se salió por otro camino (otra pestaña), se olvida.
    LaunchedEffect(nav) {
        nav.currentBackStack.collect { stack ->
            val albumEntry = coverAlbumEntry ?: return@collect
            if (stack.any { it.id == albumEntry }) return@collect
            val backAtOrigin = stack.lastOrNull()?.id == coverOrigin
            coverAlbumEntry = null
            coverOrigin = null
            coverOpening = false
            if (backAtOrigin && playerState.hasMedia) {
                returnFlip = true
                showPlayer = true
            }
        }
    }
    LaunchedEffect(showPlayer) { if (showPlayer) coverOpening = false }

    // "Presiona atrás otra vez para salir" en Inicio. En las demás pestañas, atrás regresa a Inicio
    // (comportamiento normal de la navegación); el reproductor abierto maneja su propio atrás.
    val context = androidx.compose.ui.platform.LocalContext.current
    val currentEntry by nav.currentBackStackEntryAsState()
    val onHome = currentEntry?.destination?.hasRoute(HomeRoute::class) == true
    var lastBackAt by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    androidx.activity.compose.BackHandler(enabled = onHome && !showPlayer) {
        val now = System.currentTimeMillis()
        if (now - lastBackAt < 2000) {
            (context as? android.app.Activity)?.finish()
        } else {
            lastBackAt = now
            android.widget.Toast.makeText(context, "Presiona atrás otra vez para salir", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // Progreso para la barra del mini reproductor.
    var fraction by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playerState.mediaId, playerState.isPlaying) {
        while (true) {
            val d = playerState.durationMs
            fraction = if (d > 0) (container.player.positionMs.toFloat() / d).coerceIn(0f, 1f) else 0f
            delay(500)
        }
    }

    CompositionLocalProvider(LocalSnackbar provides snackbar) {
        Box(Modifier.fillMaxSize()) {
            Scaffold(
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    Column {
                        if (playerState.hasMedia) {
                            MiniPlayer(
                                state = playerState,
                                positionFraction = fraction,
                                onOpen = { showPlayer = true },
                                onToggle = container.player::togglePlay,
                                onNext = container.player::next,
                            )
                        }
                        BottomBar(nav, pendingDownloads > 0)
                    }
                },
            ) { padding ->
                NavHost(
                    nav, startDestination = HomeRoute, modifier = Modifier.padding(padding),
                    enterTransition = { if (isTabSwitch()) fadeThroughIn() else axisIn(forward = true) },
                    exitTransition = { if (isTabSwitch()) fadeThroughOut() else axisOut(forward = true) },
                    popEnterTransition = { if (isTabSwitch()) fadeThroughIn() else axisIn(forward = false) },
                    popExitTransition = { if (isTabSwitch()) fadeThroughOut() else axisOut(forward = false) },
                ) {
                    composable<HomeRoute> { HomeScreen(navigator) }
                    composable<LibraryRoute> { LibraryScreen(navigator) }
                    composable<SettingsRoute> { SettingsScreen() }
                    composable<DownloadsRoute> { com.pmsc.music.ui.downloads.DownloadsScreen() }
                    composable<ArtistRoute> { ArtistScreen(it.toRoute<ArtistRoute>(), navigator) }
                    composable<AlbumRoute> { OnlineAlbumScreen(it.toRoute<AlbumRoute>().id, navigator) }
                    composable<DownloadRoute> { DownloadScreen(it.toRoute<DownloadRoute>().source, navigator) }
                    composable<LibraryPlaylistRoute> { LibraryPlaylistScreen(it.toRoute<LibraryPlaylistRoute>().id, navigator) }
                    composable<LibraryAlbumRoute> { LibraryAlbumScreen(it.toRoute<LibraryAlbumRoute>().id, navigator) }
                    composable<LibraryArtistRoute> { LibraryArtistScreen(it.toRoute<LibraryArtistRoute>().name, navigator) }
                }
            }

            // El reproductor sube desde abajo con desaceleración enfatizada y se desvanece al cerrar.
            // Al abrir el disco tocando la portada, el reproductor solo se desvanece (la portada ya giró);
            // al volver, reaparece con fundido y la portada gira de regreso.
            AnimatedVisibility(
                visible = showPlayer && playerState.hasMedia,
                enter = if (returnFlip) fadeIn(tween(Motion.SHORT)) else
                    slideInVertically(tween(Motion.LONG, easing = Motion.EmphasizedDecelerate)) { it / 3 } +
                        fadeIn(tween(Motion.MEDIUM, easing = Motion.EmphasizedDecelerate)) +
                        scaleIn(tween(Motion.LONG, easing = Motion.EmphasizedDecelerate), initialScale = 0.96f),
                exit = if (coverOpening) fadeOut(tween(Motion.SHORT)) else
                    slideOutVertically(tween(Motion.MEDIUM, easing = Motion.EmphasizedAccelerate)) { it / 3 } +
                        fadeOut(tween(Motion.SHORT, delayMillis = 100, easing = Motion.EmphasizedAccelerate)),
            ) {
                PlayerScreen(
                    flipIn = returnFlip,
                    onFlipInDone = { returnFlip = false },
                    onCoverOpen = { track ->
                        val target = albumTarget(container, track)
                        if (target == null) {
                            scope.launch { snackbar.showSnackbar("No se encontró el disco de esta canción") }
                            null
                        } else {
                            {
                                coverOpening = true
                                showPlayer = false
                                coverOrigin = nav.currentBackStackEntry?.id
                                when (target) {
                                    is AlbumTarget.Library -> navigator.libraryAlbum(target.albumId)
                                    is AlbumTarget.Download -> navigator.download(target.source)
                                }
                                coverAlbumEntry = nav.currentBackStackEntry?.id
                            }
                        }
                    },
                    onClose = { showPlayer = false },
                    onOpenAlbum = { track ->
                        scope.launch {
                            when (val target = albumTarget(container, track)) {
                                is AlbumTarget.Library -> { showPlayer = false; navigator.libraryAlbum(target.albumId) }
                                is AlbumTarget.Download -> { showPlayer = false; navigator.download(target.source) }
                                null -> snackbar.showSnackbar("No se encontró el disco de esta canción")
                            }
                        }
                    },
                )
            }
        }
    }
}

// ---- Ir al disco desde el reproductor ----

private sealed interface AlbumTarget {
    /** Canción descargada: su disco en la Biblioteca. */
    data class Library(val albumId: String) : AlbumTarget
    /** Canción solo en línea: pantalla de descarga del disco (o de la canción si no se conoce el disco). */
    data class Download(val source: String) : AlbumTarget
}

private suspend fun albumTarget(c: AppContainer, t: com.pmsc.music.data.db.TrackEntity): AlbumTarget? {
    val track = c.repository.track(t.id) ?: t
    val album = track.albumId?.let { c.repository.album(it) }
    if (album != null && track.isDownloaded) return AlbumTarget.Library(album.id)

    if (album != null) {
        val url = album.sourceUrl?.let { com.pmsc.music.data.CollectionLoader.extractSupportedUrl(it) }
        when {
            album.id.startsWith("dz:album:") -> return AlbumTarget.Download(album.id)
            album.id.startsWith("sp:album:") ->
                return AlbumTarget.Download("https://open.spotify.com/album/" + album.id.removePrefix("sp:album:"))
            url != null -> return AlbumTarget.Download(url)
        }
    }
    // Disco desconocido (o un "sencillo" creado automáticamente): buscarlo en el catálogo.
    runCatching { c.deezer.findTrack(track.primaryArtist.ifBlank { track.artists }, track.title, track.durationMs) }
        .getOrNull()?.albumId?.let { return AlbumTarget.Download(it) }

    // Último recurso: la canción sola.
    return when {
        track.id.startsWith("dz:") -> AlbumTarget.Download(track.id)
        track.id.startsWith("sp:") -> AlbumTarget.Download("https://open.spotify.com/track/" + track.id.removePrefix("sp:"))
        track.youtubeId != null -> AlbumTarget.Download("https://music.youtube.com/watch?v=" + track.youtubeId)
        else -> null
    }
}

// ---- Transiciones entre pantallas (patrones de movimiento de Material 3) ----

private val topLevel = listOf(HomeRoute::class, LibraryRoute::class, DownloadsRoute::class, SettingsRoute::class)

private fun NavDestination.isTopLevel() = topLevel.any { hasRoute(it) }

/** Cambio entre pestañas de la barra inferior. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch() =
    initialState.destination.isTopLevel() && targetState.destination.isTopLevel()

/** "Fade through": la pantalla saliente se desvanece y la nueva aparece con un leve zoom. */
private fun fadeThroughIn(): EnterTransition =
    fadeIn(tween(Motion.MEDIUM, delayMillis = 90, easing = Motion.EmphasizedDecelerate)) +
        scaleIn(tween(Motion.MEDIUM, delayMillis = 90, easing = Motion.EmphasizedDecelerate), initialScale = 0.94f)

private fun fadeThroughOut(): ExitTransition = fadeOut(tween(90, easing = Motion.EmphasizedAccelerate))

/** "Shared axis X": al entrar a un detalle se desliza un poco hacia la izquierda; al volver, al revés. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.axisIn(forward: Boolean): EnterTransition =
    slideIntoContainer(
        if (forward) AnimatedContentTransitionScope.SlideDirection.Start else AnimatedContentTransitionScope.SlideDirection.End,
        tween(Motion.LONG, easing = Motion.Emphasized),
    ) { it / 6 } + fadeIn(tween(Motion.MEDIUM, delayMillis = 60, easing = Motion.EmphasizedDecelerate))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.axisOut(forward: Boolean): ExitTransition =
    slideOutOfContainer(
        if (forward) AnimatedContentTransitionScope.SlideDirection.Start else AnimatedContentTransitionScope.SlideDirection.End,
        tween(Motion.LONG, easing = Motion.Emphasized),
    ) { it / 8 } + fadeOut(tween(Motion.SHORT, easing = Motion.EmphasizedAccelerate))

@Composable
private fun BottomBar(nav: NavHostController, downloading: Boolean) {
    val entry by nav.currentBackStackEntryAsState()
    val dest = entry?.destination
    data class Tab(val route: Any, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val selected: Boolean, val badge: Boolean = false)
    val tabs = listOf(
        Tab(HomeRoute, "Inicio", Icons.Default.Home, dest?.hasRoute(HomeRoute::class) == true),
        Tab(LibraryRoute, "Biblioteca", Icons.Default.LibraryMusic, dest?.hasRoute(LibraryRoute::class) == true),
        Tab(DownloadsRoute, "Descargas", Icons.Default.Download, dest?.hasRoute(DownloadsRoute::class) == true, badge = downloading),
        Tab(SettingsRoute, "Configuración", Icons.Default.Settings, dest?.hasRoute(SettingsRoute::class) == true),
    )
    NavigationBar {
        tabs.forEach { tab ->
            NavigationBarItem(
                selected = tab.selected,
                onClick = {
                    nav.navigate(tab.route) {
                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                icon = {
                    // Punto azul: hay descargas en cola o en curso.
                    if (tab.badge) {
                        androidx.compose.material3.BadgedBox(badge = {
                            androidx.compose.material3.Badge(containerColor = androidx.compose.ui.graphics.Color(0xFF1E88E5))
                        }) { Icon(tab.icon, tab.label) }
                    } else Icon(tab.icon, tab.label)
                },
                label = { Text(tab.label) },
            )
        }
    }
}
