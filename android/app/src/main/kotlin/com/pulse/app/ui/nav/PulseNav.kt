package com.pulse.app.ui.nav

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.MiniPlayer
import com.pulse.app.ui.components.PlaylistPickerSheet
import com.pulse.app.ui.screens.AlbumScreen
import com.pulse.app.ui.screens.ArtistScreen
import com.pulse.app.ui.screens.HomeScreen
import com.pulse.app.ui.screens.LibraryScreen
import com.pulse.app.ui.screens.PlayerScreen
import com.pulse.app.ui.screens.PlaylistScreen
import com.pulse.app.ui.screens.SearchScreen
import com.pulse.app.ui.theme.PulseColors

private enum class Tab(val route: String, val label: String, val on: ImageVector, val off: ImageVector) {
    HOME("home", "Accueil", Icons.Rounded.Home, Icons.Outlined.Home),
    SEARCH("search", "Recherche", Icons.Rounded.Search, Icons.Outlined.Search),
    LIBRARY("library", "Bibliothèque", Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic),
}

@Composable
fun PulseRoot(main: MainViewModel) {
    val nav = rememberNavController()
    val backEntry by nav.currentBackStackEntryAsState()

    val state by main.playerState.collectAsState()
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val playlistTarget by main.playlistTarget.collectAsState()
    val playlists by main.playlists.collectAsState()

    LaunchedEffect(Unit) { main.messages.collect { snackbar.showSnackbar(it) } }
    BackHandler(enabled = playerOpen) { playerOpen = false }

    Box(Modifier.fillMaxSize().background(PulseColors.Background)) {
        Scaffold(
            containerColor = PulseColors.Background,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                Column {
                    val onPc by main.onPc.collectAsState()
                    val pcName = main.pairing.collectAsState().value?.serverName.orEmpty()
                    if (onPc) androidx.compose.foundation.layout.Row(
                        Modifier.fillMaxWidth().background(PulseColors.Violet).clickable { nav.navigate("remote") { launchSingleTop = true } }
                            .padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text("💻 Lecture sur ${pcName.ifEmpty { "le PC" }} · télécommande", color = androidx.compose.ui.graphics.Color.White,
                            style = androidx.compose.material3.MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f), maxLines = 1)
                        androidx.compose.material3.TextButton(onClick = { main.setOnPc(false) }) {
                            Text("📱 Revenir", color = androidx.compose.ui.graphics.Color.White)
                        }
                    }
                    MiniPlayer(state, main, onOpen = { playerOpen = true })
                    NavigationBar(containerColor = PulseColors.Surface) {
                        Tab.entries.forEach { tab ->
                            val selected = backEntry?.destination?.hierarchy?.any { it.route == tab.route } == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    nav.navigate(tab.route) {
                                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(if (selected) tab.on else tab.off, tab.label) },
                                label = { Text(tab.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = PulseColors.Violet, selectedTextColor = PulseColors.Violet,
                                    indicatorColor = PulseColors.SurfaceHigh,
                                ),
                            )
                        }
                    }
                }
            },
        ) { inner ->
            val bottom = 0.dp
            androidx.compose.runtime.CompositionLocalProvider(
                com.pulse.app.ui.components.LocalOpenArtist provides { a: String -> nav.navigate("artist/${Uri.encode(a)}") },
            ) {
            NavHost(
                nav, startDestination = Tab.HOME.route,
                modifier = Modifier.padding(inner),
                enterTransition = { fadeIn() },
                exitTransition = { fadeOut() },
            ) {
                composable(Tab.HOME.route) {
                    HomeScreen(
                        main, onOpenPlaylist = { nav.navigate("playlist/$it") },
                        onOpenLibrary = { nav.navigate(Tab.LIBRARY.route) { launchSingleTop = true } },
                        onOpenRemote = { nav.navigate("remote") },
                        onOpenParty = { nav.navigate("party") },
                        bottomPadding = bottom,
                    )
                }
                composable(Tab.SEARCH.route) {
                    SearchScreen(
                        main,
                        onOpenAlbum = { nav.navigate("album/${Uri.encode(it.artist)}/${Uri.encode(it.name)}") },
                        onOpenArtist = { nav.navigate("artist/${Uri.encode(it)}") },
                        onOpenPlaylist = { nav.navigate("playlist/$it") },
                        bottomPadding = bottom,
                    )
                }
                composable(Tab.LIBRARY.route) {
                    LibraryScreen(
                        main,
                        onOpenAlbum = { nav.navigate("album/${Uri.encode(it.artist)}/${Uri.encode(it.name)}") },
                        onOpenArtist = { nav.navigate("artist/${Uri.encode(it)}") },
                        onOpenPlaylist = { nav.navigate("playlist/$it") },
                        bottomPadding = bottom,
                    )
                }
                composable("party") { com.pulse.app.ui.screens.PartyScreen(onBack = { nav.popBackStack() }, bottomPadding = bottom) }
                composable("remote") { com.pulse.app.ui.screens.RemoteScreen(main, onBack = { nav.popBackStack() }) }
                composable("playlist/{id}", listOf(navArgument("id") { type = NavType.LongType })) { e ->
                    PlaylistScreen(main, e.arguments!!.getLong("id"), onBack = { nav.popBackStack() }, bottomPadding = bottom)
                }
                composable("album/{artist}/{album}") { e ->
                    AlbumScreen(
                        main, e.arguments!!.getString("album").orEmpty(), e.arguments!!.getString("artist").orEmpty(),
                        onBack = { nav.popBackStack() }, bottomPadding = bottom,
                    )
                }
                composable("onlinealbum") { com.pulse.app.ui.screens.OnlineAlbumScreen(main, onBack = { nav.popBackStack() }, bottomPadding = bottom) }
                composable("artist/{artist}") { e ->
                    ArtistScreen(
                        main, e.arguments!!.getString("artist").orEmpty(), onBack = { nav.popBackStack() }, bottomPadding = bottom,
                        onSearchOnline = { q ->
                            main.requestSearch(q)
                            nav.navigate(Tab.SEARCH.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                            }
                        },
                    )
                }
            }
            }
        }

        AnimatedVisibility(
            visible = playerOpen && state.current != null,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            // Surface supplies the light-on-dark content colour for the overlay.
            androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = PulseColors.Background) {
                PlayerScreen(
                    main, onClose = { playerOpen = false },
                    onOpenArtist = { playerOpen = false; nav.navigate("artist/${Uri.encode(it)}") },
                    onOpenAlbum = { t -> playerOpen = false; main.openAlbumOf(t); nav.navigate("onlinealbum") { launchSingleTop = true } },
                )
            }
        }
    }

    playlistTarget?.let { t ->
        PlaylistPickerSheet(
            t, playlists, onDismiss = main::dismissPlaylist,
            onPick = { main.addToPlaylist(it.id, it.name, t) },
            onCreate = { main.createPlaylistAndAdd(it, t) },
        )
    }

}
