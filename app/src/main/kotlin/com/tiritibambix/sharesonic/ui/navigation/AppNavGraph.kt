package com.tiritibambix.sharesonic.ui.navigation

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tiritibambix.sharesonic.R
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.playback.PlayContext
import com.tiritibambix.sharesonic.ui.browser.FolderBrowserScreen
import com.tiritibambix.sharesonic.ui.browser.FolderBrowserViewModel
import com.tiritibambix.sharesonic.ui.browser.FolderBrowserViewModelFactory
import com.tiritibambix.sharesonic.ui.components.DrawerActions
import com.tiritibambix.sharesonic.ui.home.HomeScreen
import com.tiritibambix.sharesonic.ui.home.HomeViewModel
import com.tiritibambix.sharesonic.ui.home.HomeViewModelFactory
import com.tiritibambix.sharesonic.ui.home.mixTitle
import com.tiritibambix.sharesonic.ui.player.PlayerViewModel
import com.tiritibambix.sharesonic.ui.player.PlayerViewModelFactory
import com.tiritibambix.sharesonic.ui.search.ArtistResultsScreen
import com.tiritibambix.sharesonic.ui.search.SearchScreen
import com.tiritibambix.sharesonic.ui.search.SearchViewModel
import com.tiritibambix.sharesonic.ui.search.SearchViewModelFactory
import com.tiritibambix.sharesonic.ui.search.SongListScreen
import com.tiritibambix.sharesonic.ui.playlists.PlaylistDetailScreen
import com.tiritibambix.sharesonic.ui.playlists.PlaylistDetailViewModel
import com.tiritibambix.sharesonic.ui.playlists.PlaylistDetailViewModelFactory
import com.tiritibambix.sharesonic.ui.playlists.PlaylistsScreen
import com.tiritibambix.sharesonic.ui.playlists.PlaylistsViewModel
import com.tiritibambix.sharesonic.ui.playlists.PlaylistsViewModelFactory
import com.tiritibambix.sharesonic.ui.playlists.SmartPlaylistEditScreen
import com.tiritibambix.sharesonic.ui.playlists.SmartPlaylistEditViewModelFactory
import com.tiritibambix.sharesonic.ui.playlists.SmartPlaylistViewModel
import com.tiritibambix.sharesonic.ui.playlists.SmartPlaylistViewModelFactory
import com.tiritibambix.sharesonic.ui.autodj.AutoDjSettingsScreen
import com.tiritibambix.sharesonic.ui.autodj.AutoDjSettingsViewModel
import com.tiritibambix.sharesonic.ui.autodj.AutoDjSettingsViewModelFactory
import com.tiritibambix.sharesonic.ui.autodj.LearnedSkipsScreen
import com.tiritibambix.sharesonic.ui.autodj.LearnedSkipsViewModel
import com.tiritibambix.sharesonic.ui.autodj.LearnedSkipsViewModelFactory
import com.tiritibambix.sharesonic.ui.settings.ServerSettingsScreen
import com.tiritibambix.sharesonic.ui.settings.SettingsScreen
import com.tiritibambix.sharesonic.ui.settings.SettingsViewModel
import com.tiritibambix.sharesonic.ui.settings.SettingsViewModelFactory
import com.tiritibambix.sharesonic.ui.settings.ThemeSettingsScreen
import com.tiritibambix.sharesonic.ui.settings.LanguageSettingsScreen
import com.tiritibambix.sharesonic.ui.settings.EqSettingsScreen
import com.tiritibambix.sharesonic.ui.settings.EqViewModel
import com.tiritibambix.sharesonic.ui.settings.EqViewModelFactory
import com.tiritibambix.sharesonic.ui.publiclinks.PublicLinksScreen
import com.tiritibambix.sharesonic.ui.publiclinks.PublicLinksViewModel
import com.tiritibambix.sharesonic.ui.publiclinks.PublicLinksViewModelFactory
import com.tiritibambix.sharesonic.ui.player.PlayerPanel
import com.tiritibambix.sharesonic.ui.player.rememberPlayerPanelState
import com.tiritibambix.sharesonic.ui.components.FrostedConfirmDialog
import com.tiritibambix.sharesonic.ui.share.ShareConfirmScreen
import com.tiritibambix.sharesonic.ui.stats.StatsScreen
import com.tiritibambix.sharesonic.ui.stats.StatsViewModel
import com.tiritibambix.sharesonic.ui.stats.StatsViewModelFactory
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvSafeHorizontal
import com.tiritibambix.sharesonic.utils.TvSafeVertical
import com.tiritibambix.sharesonic.utils.tvBlockFocusEntry
import com.tiritibambix.sharesonic.utils.tvFocusRing
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

// A screen on its way out still takes taps during the transition. These two only obey the
// screen in front: a quick second tap opened the same page twice, or went back past Home to
// an empty screen.

private fun NavHostController.back(from: NavBackStackEntry) {
    if (currentBackStackEntry?.id == from.id) popBackStack()
}

private fun NavHostController.open(from: NavBackStackEntry, route: String) {
    if (currentBackStackEntry?.id == from.id) navigate(route)
}

@Composable
fun AppNavGraph() {
    val context = LocalContext.current
    val navController = rememberNavController()
    val settingsRepo = SettingsRepository(context)

    val settingsVm: SettingsViewModel = viewModel(factory = SettingsViewModelFactory(settingsRepo))
    val settings by settingsVm.settings.collectAsState()

    val playerVm: PlayerViewModel = viewModel(factory = PlayerViewModelFactory(context))

    val playerState by playerVm.state.collectAsState()
    val panelState = rememberPlayerPanelState()
    val showMiniPlayer = playerState.currentSong != null

    val isTV = LocalIsTV.current

    // Saveable: Android can recreate the activity while the link is on screen.
    var pendingShareUrl by rememberSaveable { mutableStateOf("") }
    fun onShareCreated(url: String) {
        pendingShareUrl = url
        // Collapse the player sheet so the ShareConfirm route isn't hidden
        // under it (the sheet at t=1 covers the whole screen, and users can
        // trigger a share from Now Playing).
        panelState.collapseForNavigation()
        navController.navigate(Screen.ShareConfirm.route)
    }

    // Home is the app's real navigation root once a server is configured:
    // Back from it exits the app cleanly. The Settings hub is only the
    // start destination on first run, so the user isn't dropped into it with no
    // way back to the library (the original "stuck in Settings" bug — Back would
    // exit the app since the hub sat below the library). Also removes the
    // Settings-flash the old LaunchedEffect caused on every configured launch.
    val startDestination = remember {
        val configured = runBlocking { settingsRepo.settings.first() }.isConfigured
        if (configured) Screen.Home.route
        else Screen.Settings.route
    }

    // Paint the Velvet background behind everything so the slide/fold transitions
    // never reveal a flash of the window's default background through the gaps
    // between the outgoing and incoming screens.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        // TV: keep screens clear of the overscan edges (TV-OV) — the background
        // above stays full-bleed — and keep D-pad focus from reaching the screen
        // hidden under a fully open Now Playing.
        modifier = if (isTV) Modifier
            .padding(horizontal = TvSafeHorizontal, vertical = TvSafeVertical)
            .tvBlockFocusEntry(true) { panelState.isFullyExpanded }
        else Modifier,
        // Material "shared axis X" — both screens travel a short, equal distance in
        // the same direction while cross-fading. The previous full-width slide-over
        // (new screen sliding the full width while the old one only nudged a quarter
        // of the way out) left both screens visibly overlapping mid-transition,
        // which read as messy/cluttered. Shorter travel + fade removes that overlap
        // entirely and feels far more cohesive — push right→left, pop left→right.
        enterTransition = {
            slideInHorizontally(
                initialOffsetX = { fullWidth -> fullWidth / 4 },
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
            ) + fadeIn(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing))
        },
        exitTransition = {
            slideOutHorizontally(
                targetOffsetX = { fullWidth -> -fullWidth / 4 },
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
            ) + fadeOut(animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing))
        },
        popEnterTransition = {
            slideInHorizontally(
                initialOffsetX = { fullWidth -> -fullWidth / 4 },
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
            ) + fadeIn(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing))
        },
        popExitTransition = {
            slideOutHorizontally(
                targetOffsetX = { fullWidth -> fullWidth / 4 },
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
            ) + fadeOut(animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing))
        }
    ) {

        composable(Screen.Settings.route) { backStackEntry ->
            SettingsScreen(
                onNavigateToServer = { navController.open(backStackEntry, Screen.ServerSettings.route) },
                onNavigateToAutoDj = { navController.open(backStackEntry, Screen.AutoDjSettings.route) },
                onNavigateToEqualizer = { navController.open(backStackEntry, Screen.EqualizerSettings.route) },
                onNavigateToTheme = { navController.open(backStackEntry, Screen.ThemeSettings.route) },
                onNavigateToLanguage = { navController.open(backStackEntry, Screen.LanguageSettings.route) },
                onNavigateToPublicLinks = { navController.open(backStackEntry, Screen.PublicLinks.route) }
            )
        }

        composable(Screen.ServerSettings.route) { backStackEntry ->
            ServerSettingsScreen(
                viewModel = settingsVm,
                onBack = { navController.back(backStackEntry) },
                miniPlayerVisible = playerState.currentSong != null,
                onNavigateToBrowser = {
                    // ServerSettingsScreen invokes this only from save()'s
                    // onSaved completion hook — i.e. after the new settings have
                    // actually landed in DataStore. Clear the whole back stack
                    // so Home becomes the new root, whether the user reached
                    // ServerSettings from the first-run Settings hub or from the
                    // drawer over an existing Home stack. popUpTo(0) works
                    // in both cases; popUpTo(Settings){inclusive=true} would be
                    // a silent no-op the second time (Settings no longer in the
                    // stack), which used to leave [Home, ServerSettings,
                    // Home] sandwiches.
                    navController.navigate(Screen.Home.route) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(Screen.ThemeSettings.route) { backStackEntry ->
            ThemeSettingsScreen(
                viewModel = settingsVm,
                onBack = { navController.back(backStackEntry) },
                miniPlayerVisible = playerState.currentSong != null,
            )
        }

        composable(Screen.LanguageSettings.route) { backStackEntry ->
            LanguageSettingsScreen(
                viewModel = settingsVm,
                onBack = { navController.back(backStackEntry) },
                miniPlayerVisible = playerState.currentSong != null,
            )
        }

        composable(Screen.PublicLinks.route) { backStackEntry ->
            val publicLinksVm: PublicLinksViewModel =
                viewModel(factory = PublicLinksViewModelFactory(settingsRepo))
            PublicLinksScreen(
                viewModel = publicLinksVm,
                onBack = { navController.back(backStackEntry) },
                miniPlayerVisible = playerState.currentSong != null,
            )
        }

        composable(Screen.EqualizerSettings.route) { backStackEntry ->
            val eqVm: EqViewModel = viewModel(factory = EqViewModelFactory(settingsRepo))
            EqSettingsScreen(
                viewModel = eqVm,
                onBack = { navController.back(backStackEntry) },
                miniPlayerVisible = playerState.currentSong != null,
            )
        }

        composable(Screen.Home.route) { backStackEntry ->
            val homeVm: HomeViewModel = viewModel(factory = HomeViewModelFactory(settingsRepo))
            // The library root's browser: gives the folder row its roots, and the folder
            // actions (play all, shuffle, share) the browser already has.
            val foldersVm: FolderBrowserViewModel = viewModel(
                key = "browser_${Screen.Browser.ROOT}",
                factory = FolderBrowserViewModelFactory(settingsRepo, Screen.Browser.ROOT)
            )
            val drawerActions = remember(navController, backStackEntry) {
                DrawerActions(
                    onOpenStats = { navController.open(backStackEntry, Screen.Stats.route) },
                    onOpenServerSettings = { navController.open(backStackEntry, Screen.ServerSettings.route) },
                    onOpenAutoDjSettings = { navController.open(backStackEntry, Screen.AutoDjSettings.route) },
                    onOpenEqualizer = { navController.open(backStackEntry, Screen.EqualizerSettings.route) },
                    onOpenThemeSettings = { navController.open(backStackEntry, Screen.ThemeSettings.route) },
                    onOpenLanguageSettings = { navController.open(backStackEntry, Screen.LanguageSettings.route) },
                    onOpenPublicLinks = { navController.open(backStackEntry, Screen.PublicLinks.route) },
                )
            }
            HomeScreen(
                viewModel = homeVm,
                foldersViewModel = foldersVm,
                playerViewModel = playerVm,
                lifecycle = backStackEntry.lifecycle,
                drawerActions = drawerActions,
                onOpenFolder = { path, name ->
                    navController.open(backStackEntry, Screen.Browser.createRoute(path, name))
                },
                onOpenLibrary = {
                    navController.open(backStackEntry, Screen.Browser.createRoute(Screen.Browser.ROOT, "Library"))
                },
                onOpenMix = { navController.open(backStackEntry, Screen.HomeMix.createRoute(it.key)) },
                onOpenNowPlaying = { if (isTV) panelState.expand() },
                onOpenSearch = { navController.open(backStackEntry, Screen.Search.route) },
                onOpenPlaylists = { navController.open(backStackEntry, Screen.Playlists.route) },
                onShareCreated = ::onShareCreated
            )
        }

        composable(
            route = Screen.HomeMix.route,
            arguments = listOf(navArgument(Screen.HomeMix.ARG_KEY) { type = NavType.StringType })
        ) { backStackEntry ->
            val homeEntry = remember(backStackEntry) { navController.getBackStackEntry(Screen.Home.route) }
            val homeVm: HomeViewModel = viewModel(
                factory = HomeViewModelFactory(settingsRepo),
                viewModelStoreOwner = homeEntry
            )
            val key = backStackEntry.arguments?.getString(Screen.HomeMix.ARG_KEY)
            // As it was when opened: Home renews its mixes now and then.
            val mix = remember(key) { homeVm.state.value.mixes.find { it.key == key } }
            SongListScreen(
                title = mix?.let { mixTitle(it) } ?: stringResource(R.string.home_mixes),
                // Missing only if Android closed the app in the background meanwhile.
                songs = mix?.songs.orEmpty(),
                emptyText = stringResource(R.string.home_mix_empty),
                settings = settings,
                playerViewModel = playerVm,
                onBack = { navController.back(backStackEntry) },
                onOpenNowPlaying = { if (isTV) panelState.expand() },
                source = PlayContext.PLAYLIST,
            )
        }

        composable(
            route = Screen.Browser.route,
            arguments = listOf(
                navArgument(Screen.Browser.ARG_ID) { type = NavType.StringType },
                navArgument(Screen.Browser.ARG_NAME) {
                    type = NavType.StringType
                    defaultValue = "Library"
                }
            )
        ) { backStackEntry ->
            val rawId = backStackEntry.arguments?.getString(Screen.Browser.ARG_ID)
                ?: Screen.Browser.ROOT
            // Decode Base64-encoded Velvet path; "root" passes through unchanged.
            val folderPath = Screen.Browser.decodePath(rawId)
            // createRoute() percent-encodes the display name via Uri.encode; Nav
            // Compose already runs Uri.decode on the extracted path arg, so no
            // second decode step is needed — running URLDecoder here would eat
            // literal `+` characters (see Screen.urlEncode for the rationale).
            val folderName = backStackEntry.arguments?.getString(Screen.Browser.ARG_NAME)
                ?: "Library"

            val browserVm: FolderBrowserViewModel = viewModel(
                key = "browser_$rawId",
                factory = FolderBrowserViewModelFactory(settingsRepo, folderPath)
            )

            FolderBrowserScreen(
                folderName = folderName,
                viewModel = browserVm,
                playerViewModel = playerVm,
                onOpenFolder = { path, name ->
                    navController.open(backStackEntry, Screen.Browser.createRoute(path, name))
                },
                onOpenStats = { navController.open(backStackEntry, Screen.Stats.route) },
                onOpenServerSettings = { navController.open(backStackEntry, Screen.ServerSettings.route) },
                onOpenAutoDjSettings = { navController.open(backStackEntry, Screen.AutoDjSettings.route) },
                onOpenThemeSettings = { navController.open(backStackEntry, Screen.ThemeSettings.route) },
                onOpenLanguageSettings = { navController.open(backStackEntry, Screen.LanguageSettings.route) },
                onOpenPublicLinks = { navController.open(backStackEntry, Screen.PublicLinks.route) },
                onOpenEqualizer = { navController.open(backStackEntry, Screen.EqualizerSettings.route) },
                onOpenNowPlaying = { if (isTV) panelState.expand() },
                onOpenSearch = { navController.open(backStackEntry, Screen.Search.route) },
                onOpenPlaylists = { navController.open(backStackEntry, Screen.Playlists.route) },
                // Home icon in the top bar: back to the Home screen below, which keeps
                // its content and scroll position. The navigate() is a fallback for a
                // stack without it.
                onGoHome = {
                    if (!navController.popBackStack(Screen.Home.route, inclusive = false)) {
                        navController.navigate(Screen.Home.route) {
                            popUpTo(0) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                },
                onShareCreated = ::onShareCreated
            )
        }

        composable(Screen.Search.route) { backStackEntry ->
            val searchVm: SearchViewModel = viewModel(factory = SearchViewModelFactory(settingsRepo))
            SearchScreen(
                viewModel = searchVm,
                playerViewModel = playerVm,
                settings = settings,
                onBack = { navController.back(backStackEntry) },
                onOpenFolder = { path, name ->
                    navController.open(backStackEntry, Screen.Browser.createRoute(path, name))
                },
                onOpenArtistResults = { artistName ->
                    navController.open(backStackEntry, Screen.ArtistResults.createRoute(artistName))
                },
                onOpenNowPlaying = { if (isTV) panelState.expand() },
                onShareCreated = ::onShareCreated
            )
        }

        composable(
            route = Screen.ArtistResults.route,
            arguments = listOf(
                navArgument(Screen.ArtistResults.ARG_NAME) { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val artistName = backStackEntry.arguments?.getString(Screen.ArtistResults.ARG_NAME) ?: ""

            // Share the SearchViewModel instance with the Search screen still on the
            // back stack below us — the matching songs were stashed there via
            // SearchViewModel.setArtistResults() before navigating here.
            val searchEntry = remember(backStackEntry) {
                navController.getBackStackEntry(Screen.Search.route)
            }
            val searchVm: SearchViewModel = viewModel(
                factory = SearchViewModelFactory(settingsRepo),
                viewModelStoreOwner = searchEntry
            )
            val songs by searchVm.artistResults.collectAsState()

            ArtistResultsScreen(
                artistName = artistName,
                songs = songs,
                settings = settings,
                playerViewModel = playerVm,
                onBack = { navController.back(backStackEntry) },
                onOpenNowPlaying = { if (isTV) panelState.expand() }
            )
        }

        composable(Screen.ShareConfirm.route) { backStackEntry ->
            ShareConfirmScreen(
                shareUrl = pendingShareUrl,
                onBack = { navController.back(backStackEntry) }
            )
        }

        composable(Screen.Playlists.route) { backStackEntry ->
            val playlistsVm: PlaylistsViewModel =
                viewModel(factory = PlaylistsViewModelFactory(settingsRepo))
            PlaylistsScreen(
                viewModel = playlistsVm,
                onBack = { navController.back(backStackEntry) },
                onOpenPlaylist = { name ->
                    navController.open(backStackEntry, Screen.PlaylistDetail.createRoute(name))
                },
                onOpenSmartPlaylist = { navController.open(backStackEntry, Screen.SmartPlaylist.createRoute(it)) },
                onEditSmartPlaylist = { navController.open(backStackEntry, Screen.SmartPlaylistEdit.createRoute(it)) },
                onShareCreated = ::onShareCreated,
                miniPlayerVisible = playerState.currentSong != null
            )
        }

        composable(
            route = Screen.PlaylistDetail.route,
            arguments = listOf(
                navArgument(Screen.PlaylistDetail.ARG_NAME) { type = NavType.StringType }
            )
        ) { backStackEntry ->
            // Nav Compose already Uri-decodes the extracted path arg (round-trip
            // with createRoute's Uri.encode). Do NOT run URLDecoder here — it
            // would silently turn every `+` character into a space (as it did
            // for playlist "Luana 3***+" until this was fixed).
            val playlistName = backStackEntry.arguments
                ?.getString(Screen.PlaylistDetail.ARG_NAME) ?: return@composable
            val detailVm: PlaylistDetailViewModel = viewModel(
                key = "playlist_$playlistName",
                factory = PlaylistDetailViewModelFactory(settingsRepo, playlistName)
            )
            PlaylistDetailScreen(
                initialName = playlistName,
                viewModel = detailVm,
                playerViewModel = playerVm,
                onBack = { navController.back(backStackEntry) },
                onOpenNowPlaying = { if (isTV) panelState.expand() }
            )
        }

        composable(
            route = Screen.SmartPlaylist.route,
            arguments = listOf(navArgument(Screen.SmartPlaylist.ARG_ID) { type = NavType.IntType })
        ) { backStackEntry ->
            val id = backStackEntry.arguments?.getInt(Screen.SmartPlaylist.ARG_ID) ?: return@composable
            val smartVm: SmartPlaylistViewModel = viewModel(factory = SmartPlaylistViewModelFactory(settingsRepo, id))
            val smart by smartVm.state.collectAsState()
            // Each time the screen shows: the rules may have changed, and so may the songs.
            LaunchedEffect(Unit) { smartVm.load() }
            SongListScreen(
                title = smart.name,
                songs = smart.songs,
                emptyText = stringResource(R.string.smart_empty),
                settings = settings,
                playerViewModel = playerVm,
                onBack = { navController.back(backStackEntry) },
                onOpenNowPlaying = { if (isTV) panelState.expand() },
                error = smart.error,
                onRetry = smartVm::load,
                source = PlayContext.PLAYLIST,
                actions = {
                    IconButton(
                        onClick = { navController.open(backStackEntry, Screen.SmartPlaylistEdit.createRoute(id)) },
                        modifier = Modifier.tvFocusRing(isTV, TvCircleShape).size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = stringResource(R.string.smart_edit),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            )
        }

        composable(
            route = Screen.SmartPlaylistEdit.route,
            arguments = listOf(navArgument(Screen.SmartPlaylistEdit.ARG_ID) { type = NavType.IntType })
        ) { backStackEntry ->
            val id = backStackEntry.arguments?.getInt(Screen.SmartPlaylistEdit.ARG_ID) ?: return@composable
            val isNew = id == Screen.SmartPlaylistEdit.NEW
            SmartPlaylistEditScreen(
                isNew = isNew,
                viewModel = viewModel(factory = SmartPlaylistEditViewModelFactory(settingsRepo, id)),
                onBack = { navController.back(backStackEntry) },
                onSaved = { savedId ->
                    navController.popBackStack()
                    // A new one opens; a changed one was opened from its songs or from the list.
                    if (isNew) navController.navigate(Screen.SmartPlaylist.createRoute(savedId))
                },
                miniPlayerVisible = playerState.currentSong != null
            )
        }

        composable(Screen.AutoDjSettings.route) { backStackEntry ->
            val autoDjVm: AutoDjSettingsViewModel =
                viewModel(factory = AutoDjSettingsViewModelFactory(context))
            AutoDjSettingsScreen(
                viewModel = autoDjVm,
                onBack = { navController.back(backStackEntry) },
                onOpenLearned = { navController.open(backStackEntry, Screen.LearnedSkips.route) },
                miniPlayerVisible = playerState.currentSong != null
            )
        }

        composable(Screen.Stats.route) { backStackEntry ->
            val statsVm: StatsViewModel = viewModel(factory = StatsViewModelFactory(settingsRepo))
            StatsScreen(
                viewModel = statsVm,
                playerViewModel = playerVm,
                onBack = { navController.back(backStackEntry) },
                onOpenArtist = { navController.open(backStackEntry, Screen.StatsArtist.createRoute(it)) },
                onOpenNowPlaying = { if (isTV) panelState.expand() },
                miniPlayerVisible = playerState.currentSong != null
            )
        }

        composable(
            route = Screen.StatsArtist.route,
            arguments = listOf(
                navArgument(Screen.StatsArtist.ARG_NAME) { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val statsEntry = remember(backStackEntry) { navController.getBackStackEntry(Screen.Stats.route) }
            val statsVm: StatsViewModel = viewModel(
                factory = StatsViewModelFactory(settingsRepo),
                viewModelStoreOwner = statsEntry
            )
            val songs by statsVm.artistSongs.collectAsState()
            ArtistResultsScreen(
                artistName = backStackEntry.arguments?.getString(Screen.StatsArtist.ARG_NAME) ?: "",
                songs = songs,
                settings = settings,
                playerViewModel = playerVm,
                onBack = { navController.back(backStackEntry) },
                onOpenNowPlaying = { if (isTV) panelState.expand() }
            )
        }

        composable(Screen.LearnedSkips.route) { backStackEntry ->
            val learnedVm: LearnedSkipsViewModel =
                viewModel(factory = LearnedSkipsViewModelFactory(settingsRepo))
            LearnedSkipsScreen(
                viewModel = learnedVm,
                onBack = { navController.back(backStackEntry) },
                miniPlayerVisible = playerState.currentSong != null
            )
        }

    } // NavHost

    // ── Drag-up player panel ──────────────────────────────────────────────────
    // Unified mini + Now Playing surface: drag the mini bar (or tap it) to
    // expand to full screen, drag or swipe down to collapse, system Back
    // collapses when expanded. Replaces the old separate Screen.NowPlaying
    // route + AnimatedVisibility mini bar.
    PlayerPanel(
        state = panelState,
        playerState = playerState,
        visible = showMiniPlayer,
        onPlayPause = playerVm::playPause,
        onSkipPrev = playerVm::skipPrev,
        onSkipNext = playerVm::skipNext,
        onToggleAutoDj = playerVm::toggleAutoDj,
        onShareCreated = ::onShareCreated,
        onOpenFolder = { path, name ->
            // Collapse the player so the folder isn't hidden under it.
            panelState.collapseForNavigation()
            navController.navigate(Screen.Browser.createRoute(path, name))
        },
        onOpenAutoDjSettings = {
            panelState.collapseForNavigation()
            navController.navigate(Screen.AutoDjSettings.route) { launchSingleTop = true }
        },
        viewModel = playerVm,
    )

    // ── Pick up where another device left off ─────────────────────────────────
    // The server keeps this user's queue; when a newer one is waiting, offer it
    // rather than replacing what is here.
    playerState.resumeOffer?.let { offer ->
        FrostedConfirmDialog(
            title = stringResource(R.string.resume_offer_title),
            message = stringResource(R.string.resume_offer_message, offer.title),
            confirmLabel = stringResource(R.string.resume_offer_confirm),
            onConfirm = playerVm::acceptResumeOffer,
            onDismiss = playerVm::dismissResumeOffer,
        )
    }
    } // Box

    // No auto-navigate LaunchedEffect here: the conditional startDestination
    // above already picks Home vs. Settings hub on launch, and the
    // ServerSettings save flow explicitly navigates to Home with
    // popUpTo(0){inclusive=true} on the first-run configuration path.
    // Having a second navigation authority here caused the historical
    // "flash of Settings hub" on every configured launch.
}
