package com.pulse.app.ui.nav

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.LocalRecognition
import com.pulse.app.ui.components.LocalTrackActions
import com.pulse.app.ui.components.MiniPlayer
import com.pulse.app.ui.components.PcBar
import com.pulse.app.ui.components.PlaylistPickerSheet
import com.pulse.app.ui.components.TabBar
import com.pulse.app.ui.components.UpdateBannerSlot
import com.pulse.app.ui.components.rememberRecognition
import com.pulse.app.ui.components.rememberTrackActions
import com.pulse.app.ui.screens.AlbumScreen
import com.pulse.app.ui.screens.ArtistScreen
import com.pulse.app.ui.screens.HomeScreen
import com.pulse.app.ui.screens.LibraryScreen
import com.pulse.app.ui.screens.OnlineAlbumScreen
import com.pulse.app.ui.screens.PartyScreen
import com.pulse.app.ui.screens.PlayerScreen
import com.pulse.app.ui.screens.PlaylistScreen
import com.pulse.app.ui.screens.RemoteScreen
import com.pulse.app.ui.screens.SearchScreen
import com.pulse.app.ui.screens.library.AlbumsScreen
import com.pulse.app.ui.screens.library.ArtistsScreen
import com.pulse.app.ui.screens.library.DeviceScreen
import com.pulse.app.ui.screens.library.FavoritesScreen
import com.pulse.app.ui.screens.library.HistoryScreen
import com.pulse.app.ui.screens.library.PlaylistsScreen
import com.pulse.app.ui.screens.settings.SettingsScreen
import com.pulse.app.ui.theme.PulseColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** [PulseNavigator] over the NavHost; leaving for another screen also closes the player overlay. */
class NavControllerNavigator(
    private val nav: NavHostController,
    private val shell: ShellState,
    private val main: MainViewModel,
) : PulseNavigator {
    private fun go(route: String) {
        shell.closePlayer()
        nav.navigate(route) { launchSingleTop = true }
    }

    private fun push(route: String) {
        shell.closePlayer()
        nav.navigate(route)
    }

    fun selectTab(tab: Tab) {
        shell.closePlayer()
        nav.navigate(tab.route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    override fun openPlaylist(id: Long) = push(Routes.playlist(id))
    override fun openAlbum(artist: String, album: String) = push(Routes.album(artist, album))
    override fun openArtist(name: String) = push(Routes.artist(name))
    override fun openOnlineAlbumOf(track: Track) {
        main.openAlbumOf(track)
        go(Routes.ONLINE_ALBUM)
    }
    override fun openLibrary(route: String) = if (route == Routes.LIBRARY) selectTab(Tab.LIBRARY) else go(route)
    override fun openSettings() = go(Routes.SETTINGS)
    override fun openParty() = go(Routes.PARTY)
    override fun openRemote() = go(Routes.REMOTE)
    override fun searchOnline(q: String) {
        main.requestSearch(q)
        shell.closePlayer()
        nav.navigate(Routes.SEARCH) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
        }
    }
    override fun openPlayer(queue: Boolean) = shell.openPlayer(queue)
    override fun back() {
        if (nav.previousBackStackEntry != null) nav.popBackStack()
    }
}

@Composable
fun PulseRoot(main: MainViewModel) {
    val navController = rememberNavController()
    val shell = rememberSaveable(saver = ShellState.Saver) { ShellState() }
    val navigator = remember(navController, shell, main) { NavControllerNavigator(navController, shell, main) }
    val snackbar = remember { SnackbarHostState() }
    val backEntry by navController.currentBackStackEntryAsState()
    var lastTab by rememberSaveable { mutableStateOf(Tab.HOME) }
    val routeTab = Tab.of(backEntry?.destination?.route)
    LaunchedEffect(routeTab) { if (routeTab != null) lastTab = routeTab }

    LaunchedEffect(main) { main.messages.collect { snackbar.showSnackbar(it) } }

    CompositionLocalProvider(
        LocalTrackActions provides rememberTrackActions(main, navigator),
        LocalRecognition provides rememberRecognition(main),
    ) {
        ShellChrome(
            selectedTab = routeTab ?: lastTab,
            onSelectTab = navigator::selectTab,
            snackbar = snackbar,
            bottomSlot = { NowPlayingSlot(main, navigator, active = !shell.playerOpen) },
            banner = { UpdateBannerSlot(main) },
        ) { PulseNavHost(navController, main, navigator) }

        PlayerOverlay(main, navigator, shell)
        PlaylistPicker(main)
    }
}

/**
 * Layout of the shell, free of any ViewModel (tests drive it): content fills the screen and scrolls under the
 * floating stack (snackbars, [bottomSlot] = mini-player or PC bar, tab bar). [LocalBottomInset] is the measured
 * height of that stack.
 */
@Composable
fun ShellChrome(
    selectedTab: Tab?,
    onSelectTab: (Tab) -> Unit,
    snackbar: SnackbarHostState,
    bottomSlot: @Composable () -> Unit,
    banner: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    var inset by remember { mutableStateOf(0.dp) }
    Box(Modifier.fillMaxSize().background(PulseColors.Background)) {
        CompositionLocalProvider(LocalBottomInset provides inset) { content() }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .onSizeChanged { inset = with(density) { it.height.toDp() } },
        ) {
            banner()
            bottomSlot()
            TabBar(selectedTab, onSelectTab)
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = inset))
    }
}

@Composable
private fun NowPlayingSlot(main: MainViewModel, nav: PulseNavigator, active: Boolean) {
    val onPc by main.onPc.collectAsStateWithLifecycle()
    val pairing by main.pairing.collectAsStateWithLifecycle()
    val pc = pairing
    if (onPc && pc != null) {
        PcBar(pc.serverName, onOpenRemote = nav::openRemote, onLeave = { main.setOnPc(false) })
    } else {
        MiniPlayer(main, onOpen = { nav.openPlayer() }, active = active)
    }
}

@Composable
private fun PulseNavHost(navController: NavHostController, main: MainViewModel, nav: PulseNavigator) {
    NavHost(
        navController, startDestination = Routes.HOME, modifier = Modifier.fillMaxSize(),
        enterTransition = { fadeIn() }, exitTransition = { fadeOut() },
    ) {
        composable(Routes.HOME) { HomeScreen(main, nav) }
        composable(Routes.SEARCH) { SearchScreen(main, nav) }
        composable(Routes.LIBRARY) { LibraryScreen(main, nav) }
        composable(Routes.LIBRARY_FAVORITES) { FavoritesScreen(main, nav) }
        composable(Routes.LIBRARY_ALBUMS) { AlbumsScreen(main, nav) }
        composable(Routes.LIBRARY_ARTISTS) { ArtistsScreen(main, nav) }
        composable(Routes.LIBRARY_PLAYLISTS) { PlaylistsScreen(main, nav) }
        composable(Routes.LIBRARY_DEVICE, listOf(navArgument("tab") { type = NavType.StringType; defaultValue = Routes.DEVICE_DOWNLOADS })) { e ->
            DeviceScreen(main, nav, e.arguments?.getString("tab") ?: Routes.DEVICE_DOWNLOADS)
        }
        composable(Routes.LIBRARY_HISTORY, listOf(navArgument("tab") { type = NavType.StringType; defaultValue = Routes.HISTORY_PLAYED })) { e ->
            HistoryScreen(main, nav, e.arguments?.getString("tab") ?: Routes.HISTORY_PLAYED)
        }
        composable(Routes.PLAYLIST, listOf(navArgument("id") { type = NavType.LongType })) { e ->
            PlaylistScreen(main, nav, e.arguments?.getLong("id") ?: -1L)
        }
        composable(Routes.ALBUM) { e ->
            AlbumScreen(main, nav, e.arguments?.getString("artist").orEmpty(), e.arguments?.getString("album").orEmpty())
        }
        composable(Routes.ARTIST) { e -> ArtistScreen(main, nav, e.arguments?.getString("artist").orEmpty()) }
        composable(Routes.ONLINE_ALBUM) { OnlineAlbumScreen(main, nav) }
        composable(Routes.SETTINGS) { SettingsScreen(main, nav) }
        composable(Routes.PARTY) { PartyScreen(main, nav) }
        composable(Routes.REMOTE) { RemoteScreen(main, nav) }
    }
}

@Composable
private fun PlayerOverlay(main: MainViewModel, nav: PulseNavigator, shell: ShellState) {
    val hasTrack by remember(main) { main.playerState.map { it.current != null }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(main.playerState.value.current != null)
    BackHandler(enabled = shell.playerOpen) { if (shell.queueOpen) shell.queueOpen = false else shell.closePlayer() }
    AnimatedVisibility(
        visible = shell.playerOpen && hasTrack,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
    ) {
        Surface(Modifier.fillMaxSize(), color = PulseColors.Background) { PlayerScreen(main, nav, shell) }
    }
}

@Composable
private fun PlaylistPicker(main: MainViewModel) {
    val target by main.playlistTarget.collectAsStateWithLifecycle()
    val t = target ?: return
    val playlists by main.playlists.collectAsStateWithLifecycle()
    PlaylistPickerSheet(
        t, playlists, onDismiss = main::dismissPlaylist,
        onPick = { main.addToPlaylist(it.id, it.name, t) },
        onCreate = { main.createPlaylistAndAdd(it, t) },
    )
}
