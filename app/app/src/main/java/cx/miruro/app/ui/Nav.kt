package cx.miruro.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import cx.miruro.app.MiruroApp
import cx.miruro.app.data.UpdateInfo
import cx.miruro.app.data.embed.PlaybackHandoff
import cx.miruro.app.data.oneshows.MediaKind
import cx.miruro.app.ui.components.SlateIcons
import cx.miruro.app.ui.detail.DetailScreen
import cx.miruro.app.ui.library.LibraryScreen
import cx.miruro.app.ui.list.ListScreen
import cx.miruro.app.ui.media.ResumeTarget
import cx.miruro.app.ui.media.ShowDetailScreen
import cx.miruro.app.ui.media.ShowsScreen
import cx.miruro.app.ui.player.FullscreenEffect
import cx.miruro.app.ui.player.PlayerScreen
import cx.miruro.app.ui.search.SearchScreen
import cx.miruro.app.ui.settings.SettingsScreen
import cx.miruro.app.ui.update.UpdatePromptCard
import cx.miruro.app.ui.update.UpdatePromptViewModel
import cx.miruro.app.ui.update.shouldShowUpdatePrompt

internal const val ROUTE_ANIME = "anime"
internal const val ROUTE_SHOWS_TV = "shows/tv"
internal const val ROUTE_SHOWS_MOVIE = "shows/movie"
private const val ROUTE_SEARCH = "search"
private const val ROUTE_SHOW_DETAIL =
    "shows/{kind}/{id}?title={title}&season={season}&episode={episode}&resume={resume}"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_LIBRARY = "library"
private const val ROUTE_DETAIL = "detail/{id}?title={title}"
internal const val ROUTE_PLAYER = "player/{id}/{ep}?title={title}"
internal const val ROUTE_EMBED_PLAYER = "embed-player"

private data class Section(val route: String, val label: String, val icon: ImageVector)

private val sections =
    listOf(
        Section(ROUTE_ANIME, "Anime", SlateIcons.Clapperboard),
        Section(ROUTE_SHOWS_TV, "TV", SlateIcons.Tv),
        Section(ROUTE_SHOWS_MOVIE, "Movies", SlateIcons.Film)
    )

@Composable
fun MiruroNavHost(app: MiruroApp) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    // Keyed on the route rather than the player destination so the window leaves landscape
    // immediately when back or Info pops the player, before the NavHost crossfade finishes.
    if (route == ROUTE_PLAYER || route == ROUTE_EMBED_PLAYER) {
        FullscreenEffect()
    }
    var searchOrigin by rememberSaveable { mutableStateOf(ROUTE_ANIME) }
    val showSections =
        route == ROUTE_ANIME ||
            route == ROUTE_SHOWS_TV ||
            route == ROUTE_SHOWS_MOVIE ||
            route == ROUTE_SEARCH
    val updatePrompt: UpdatePromptViewModel =
        viewModel { UpdatePromptViewModel(app.updates, app.updateDismiss) }
    val availableUpdate by app.updates.available.collectAsStateWithLifecycle()
    val dismissedUpdate by app.updateDismiss.dismissed.collectAsStateWithLifecycle()
    LaunchedEffect(availableUpdate?.version) {
        updatePrompt.syncVersion(availableUpdate?.version)
    }
    val showUpdatePrompt =
        route != null &&
            route != ROUTE_SETTINGS &&
            route != ROUTE_PLAYER &&
            route != ROUTE_EMBED_PLAYER &&
            shouldShowUpdatePrompt(availableUpdate, dismissedUpdate)
    val selectedSection =
        when {
            route == ROUTE_ANIME || route == ROUTE_SHOWS_TV || route == ROUTE_SHOWS_MOVIE -> route

            // Search keeps the section it was opened from highlighted.
            route == ROUTE_SEARCH -> searchOrigin

            // A detail page keeps its section highlighted.
            route == ROUTE_SHOW_DETAIL ->
                if (entry?.arguments?.getString("kind") == "MOVIE") {
                    ROUTE_SHOWS_MOVIE
                } else {
                    ROUTE_SHOWS_TV
                }

            else -> null
        }

    Scaffold(
        // The inner screens own the status bar inset; this scaffold only reserves room for tabs.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            val update = availableUpdate
            if (showSections) {
                Column(Modifier.fillMaxWidth()) {
                    if (showUpdatePrompt && update != null) {
                        UpdatePromptArea(update, updatePrompt)
                    }
                    SlateBottomBar(
                        selectedRoute = selectedSection,
                        onSelect = { sectionRoute ->
                            nav.selectSection(
                                sectionRoute = sectionRoute,
                                fromSearch = route == ROUTE_SEARCH,
                                searchOrigin = searchOrigin
                            )
                        }
                    )
                }
            } else if (showUpdatePrompt && update != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    UpdatePromptArea(update, updatePrompt)
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = ROUTE_ANIME,
            modifier = Modifier.padding(bottom = padding.calculateBottomPadding()),
            enterTransition = { slateEnter() },
            exitTransition = { slateExit() },
            popEnterTransition = { slatePopEnter() },
            popExitTransition = { slatePopExit() },
            predictivePopEnterTransition = { swipeEdge -> slatePredictivePopEnter(swipeEdge) },
            predictivePopExitTransition = { swipeEdge -> slatePredictivePopExit(swipeEdge) }
        ) {
            composable(ROUTE_ANIME) {
                ListScreen(
                    api = app.api,
                    progress = app.progress,
                    onOpenSettings = { nav.navigate(ROUTE_SETTINGS) },
                    onOpenLibrary = { nav.navigate(ROUTE_LIBRARY) },
                    onOpenSearch = {
                        searchOrigin = ROUTE_ANIME
                        nav.navigate(ROUTE_SEARCH)
                    },
                    onOpenAnime = { anime ->
                        nav.navigate("detail/${anime.id}?title=${Uri.encode(anime.title.best())}")
                    },
                    onResume = { item ->
                        nav.navigate(
                            "player/${item.animeId}/${item.episode}?title=${Uri.encode(item.title)}"
                        )
                    }
                )
            }

            composable(ROUTE_LIBRARY) {
                LibraryScreen(
                    progress = app.progress,
                    watchlist = app.watchlist,
                    onBack = { nav.popBackStack() },
                    onOpenAnime = { id, title ->
                        nav.navigate("detail/$id?title=${Uri.encode(title)}")
                    },
                    onOpenMedia = { kind, id, title ->
                        nav.navigate(showDetailRoute(id, kind, title))
                    },
                    onOpenSettings = { nav.navigate(ROUTE_SETTINGS) }
                )
            }

            composable(ROUTE_SHOWS_TV) {
                ShowsScreen(
                    api = app.oneShows,
                    kind = MediaKind.TV,
                    progress = app.progress,
                    onResume = { item ->
                        nav.navigate(
                            showDetailRoute(item.animeId, "TV", item.title) +
                                "&season=${item.season}&episode=${item.episode}" +
                                "&resume=${item.positionMs}"
                        )
                    },
                    onOpen = { card ->
                        nav.navigate(showDetailRoute(card.id, "TV", card.title))
                    },
                    onOpenLibrary = { nav.navigate(ROUTE_LIBRARY) },
                    onOpenSettings = { nav.navigate(ROUTE_SETTINGS) },
                    onOpenSearch = {
                        searchOrigin = ROUTE_SHOWS_TV
                        nav.navigate(ROUTE_SEARCH)
                    }
                )
            }

            composable(ROUTE_SHOWS_MOVIE) {
                ShowsScreen(
                    api = app.oneShows,
                    kind = MediaKind.MOVIE,
                    progress = app.progress,
                    onResume = { item ->
                        nav.navigate(
                            showDetailRoute(item.animeId, "MOVIE", item.title) +
                                "&season=${item.season}&episode=${item.episode}" +
                                "&resume=${item.positionMs}"
                        )
                    },
                    onOpen = { card ->
                        nav.navigate(showDetailRoute(card.id, "MOVIE", card.title))
                    },
                    onOpenLibrary = { nav.navigate(ROUTE_LIBRARY) },
                    onOpenSettings = { nav.navigate(ROUTE_SETTINGS) },
                    onOpenSearch = {
                        searchOrigin = ROUTE_SHOWS_MOVIE
                        nav.navigate(ROUTE_SEARCH)
                    }
                )
            }

            composable(ROUTE_SEARCH) {
                SearchScreen(
                    api = app.api,
                    oneShows = app.oneShows,
                    onBack = { nav.popBackStack() },
                    onOpenLibrary = { nav.navigate(ROUTE_LIBRARY) },
                    onOpenSettings = { nav.navigate(ROUTE_SETTINGS) },
                    onOpenAnime = { anime ->
                        nav.navigate("detail/${anime.id}?title=${Uri.encode(anime.title.best())}")
                    },
                    onOpenMedia = { card ->
                        val kind = if (card.kind == MediaKind.MOVIE) "MOVIE" else "TV"
                        nav.navigate(showDetailRoute(card.id, kind, card.title))
                    }
                )
            }

            composable(
                route = ROUTE_SHOW_DETAIL,
                arguments = listOf(
                    navArgument("kind") { type = NavType.StringType },
                    navArgument("id") { type = NavType.StringType },
                    navArgument("title") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("season") {
                        type = NavType.IntType
                        defaultValue = 0
                    },
                    navArgument("episode") {
                        type = NavType.IntType
                        defaultValue = 0
                    },
                    navArgument("resume") {
                        type = NavType.LongType
                        defaultValue = 0L
                    }
                )
            ) { backStackEntry ->
                val args = backStackEntry.arguments
                val resumeEpisode = args?.getInt("episode") ?: 0
                ShowDetailScreen(
                    api = app.oneShows,
                    mediaId = args?.getString("id").orEmpty(),
                    kind = kindOf(args?.getString("kind")),
                    fallbackTitle = args?.getString("title").orEmpty(),
                    progress = app.progress,
                    watchlist = app.watchlist,
                    shareBase = app.oneShowsSource.site(),
                    onBack = { nav.popBackStack() },
                    onPlay = { request ->
                        PlaybackHandoff.offer(request)
                        nav.navigate(ROUTE_EMBED_PLAYER)
                    },
                    resume =
                        if (resumeEpisode > 0) {
                            ResumeTarget(
                                season = args?.getInt("season") ?: 1,
                                episode = resumeEpisode,
                                startMs = args?.getLong("resume") ?: 0L
                            )
                        } else {
                            null
                        }
                )
            }

            composable(ROUTE_EMBED_PLAYER) {
                // Claimed once in a ViewModel so a configuration change does not lose the request.
                val entry: PlaybackEntryViewModel = viewModel()
                val pending = entry.request
                if (pending == null) {
                    LaunchedEffect(Unit) { nav.popBackStack() }
                } else {
                    PlayerScreen(
                        api = app.api,
                        progress = app.progress,
                        styles = app.styles,
                        prefs = app.prefs,
                        autoSkip = app.autoSkip,
                        animeId = pending.mediaId,
                        animeTitle = pending.title,
                        startEpisode = pending.episode,
                        onBack = { nav.popBackStack() },
                        // The detail page sits directly beneath, so Info is just Back.
                        onOpenInfo = { nav.popBackStack() },
                        direct = pending,
                        oneShows = app.oneShows
                    )
                }
            }

            composable(ROUTE_SETTINGS) {
                SettingsScreen(
                    api = app.api,
                    sources = app.sources,
                    updates = app.updates,
                    prefs = app.prefs,
                    autoSkip = app.autoSkip,
                    oneShowsSource = app.oneShowsSource,
                    onBack = { nav.popBackStack() }
                )
            }

            composable(
                route = ROUTE_DETAIL,
                arguments = listOf(
                    navArgument("id") { type = NavType.StringType },
                    navArgument("title") {
                        type = NavType.StringType
                        defaultValue = ""
                    }
                )
            ) { backStackEntry ->
                val id = backStackEntry.arguments?.getString("id").orEmpty()
                DetailScreen(
                    api = app.api,
                    progress = app.progress,
                    franchises = app.franchises,
                    watchlist = app.watchlist,
                    animeId = id,
                    fallbackTitle = backStackEntry.arguments?.getString("title").orEmpty(),
                    shareBase = app.sources.baseUrl(),
                    onBack = { nav.popBackStack() },
                    onPlay = { playId, episode, title ->
                        nav.navigate("player/$playId/$episode?title=${Uri.encode(title)}")
                    }
                )
            }

            composable(
                route = ROUTE_PLAYER,
                arguments = listOf(
                    navArgument("id") { type = NavType.StringType },
                    navArgument("ep") { type = NavType.IntType },
                    navArgument("title") {
                        type = NavType.StringType
                        defaultValue = ""
                    }
                )
            ) { backStackEntry ->
                val playerAnimeId = backStackEntry.arguments?.getString("id").orEmpty()
                val playerTitle = backStackEntry.arguments?.getString("title").orEmpty()
                PlayerScreen(
                    api = app.api,
                    progress = app.progress,
                    styles = app.styles,
                    prefs = app.prefs,
                    autoSkip = app.autoSkip,
                    animeId = playerAnimeId,
                    animeTitle = playerTitle,
                    startEpisode = backStackEntry.arguments?.getInt("ep") ?: 1,
                    onBack = { nav.popBackStack() },
                    onOpenInfo = {
                        // Swap the player for the show page, so Back from there returns to the list.
                        nav.navigate("detail/$playerAnimeId?title=${Uri.encode(playerTitle)}") {
                            popUpTo(ROUTE_PLAYER) { inclusive = true }
                        }
                    },
                    oneShows = app.oneShows
                )
            }
        }
    }
}

@Composable
private fun UpdatePromptArea(info: UpdateInfo, prompt: UpdatePromptViewModel) {
    val phase by prompt.phase.collectAsStateWithLifecycle()
    UpdatePromptCard(
        version = info.version,
        apkSize = info.apkSize,
        phase = phase,
        onDownload = { prompt.startDownload(info) },
        onInstall = prompt::installAgain,
        onDismiss = { prompt.dismiss(info.version) },
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
    )
}

@Composable
private fun SlateBottomBar(selectedRoute: String?, onSelect: (String) -> Unit) {
    val colors = SlateTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .navigationBarsPadding()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.line)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(59.dp)
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            sections.forEach { section ->
                val selected = section.route == selectedRoute
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .widthIn(max = 116.dp)
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onSelect(section.route) }
                        ),
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = section.icon,
                        contentDescription = null,
                        tint = if (selected) colors.accent else colors.text3,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = section.label,
                        style =
                            if (selected) {
                                SlateTypography.TabLabelActive
                            } else {
                                SlateTypography.TabLabelInactive
                            },
                        color = if (selected) colors.accentText else colors.text2,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Bottom-bar selection. Tapping the tab of the section Search was opened from closes Search and
 * lands on that section's home; tapping another tab closes Search before switching sections, so
 * Search is never restored into a section's saved state.
 */
private fun NavHostController.selectSection(
    sectionRoute: String,
    fromSearch: Boolean,
    searchOrigin: String
) {
    if (fromSearch) {
        popBackStack(ROUTE_SEARCH, inclusive = true)
        if (sectionRoute == searchOrigin) return
    }
    switchSection(sectionRoute)
}

private fun NavHostController.switchSection(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private fun kindOf(raw: String?): MediaKind = when (raw?.uppercase()) {
    "MOVIE" -> MediaKind.MOVIE
    else -> MediaKind.TV
}

/** Detail routes carry the title for instant headers, plus the section the page belongs to. */
private fun showDetailRoute(id: String, kind: String, title: String): String =
    "shows/$kind/$id?title=${Uri.encode(title)}"
