package com.tiritibambix.sharesonic.ui.navigation

import java.util.Base64

sealed class Screen(val route: String) {

    data object Settings : Screen("settings")

    /** The opening screen once a server is configured: folders row + Velvet's Home shelves. */
    data object Home : Screen("home")

    data object Browser : Screen("browser/{folderId}?folderName={folderName}") {
        /**
         * Velvet paths like "/Reggae/Bob Marley" contain slashes that would
         * break Navigation Compose path-segment matching.
         * Encode with URL-safe Base64 (no padding) so the route stays clean.
         * The special sentinel "root" is passed as-is.
         */
        fun createRoute(folderPath: String, folderName: String): String {
            val encodedId = if (folderPath == ROOT) ROOT
                else Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(folderPath.toByteArray(Charsets.UTF_8))
            return "browser/$encodedId?folderName=${folderName.urlEncode()}"
        }

        fun decodePath(folderId: String): String = if (folderId == ROOT) ROOT
            else String(Base64.getUrlDecoder().decode(folderId), Charsets.UTF_8)

        const val ROOT     = "root"
        const val ARG_ID   = "folderId"
        const val ARG_NAME = "folderName"
    }

    data object Search : Screen("search")

    /**
     * Standalone "folder-like" results page for an artist tapped in [Search] whose
     * tag-derived name has no corresponding on-disk folder. The matching songs
     * themselves travel via the shared SearchViewModel instance (see
     * `SearchViewModel.artistResults`) — only the display name goes through the
     * nav route, URL-encoded since artist names can contain arbitrary characters.
     */
    data object ArtistResults : Screen("artist-results/{artistName}") {
        fun createRoute(artistName: String): String = "artist-results/${artistName.urlEncode()}"
        const val ARG_NAME = "artistName"
    }

    // Share URL held in AppNavGraph state — no URL embedded in route.
    data object ShareConfirm : Screen("shareconfirm")

    data object Playlists : Screen("playlists")

    /**
     * Playlist detail — the playlist NAME is both the identifier and the display label
     * (Velvet uses name as the primary key for all playlist mutations).
     * Percent-encoded via [Uri.encode] so `+`, `#`, `?` and other reserved
     * characters round-trip losslessly (Nav Compose's arg extractor decodes
     * once symmetrically).
     */
    data object PlaylistDetail : Screen("playlist/{playlistName}") {
        fun createRoute(name: String): String = "playlist/${name.urlEncode()}"
        const val ARG_NAME = "playlistName"
    }

    /** Songs matching an automatic playlist. */
    data object SmartPlaylist : Screen("smart-playlist/{id}") {
        fun createRoute(id: Int): String = "smart-playlist/$id"
        const val ARG_ID = "id"
    }

    /** Rules of an automatic playlist, [NEW] for one to create. */
    data object SmartPlaylistEdit : Screen("smart-playlist-edit/{id}") {
        fun createRoute(id: Int?): String = "smart-playlist-edit/${id ?: NEW}"
        const val ARG_ID = "id"
        const val NEW = 0
    }

    /** Auto-DJ configuration panel, accessible from Settings. */
    data object AutoDjSettings : Screen("autodj-settings")

    /** Songs of a mix of the Home screen, held by its HomeViewModel. */
    data object HomeMix : Screen("home-mix/{key}") {
        fun createRoute(key: String): String = "home-mix/${key.urlEncode()}"
        const val ARG_KEY = "key"
    }

    /** Listening statistics, accessible from the drawer. */
    data object Stats : Screen("stats")

    /**
     * Songs of an artist tapped in [Stats]: the [ArtistResults] page, fed by the StatsViewModel
     * of the statistics page below it.
     */
    data object StatsArtist : Screen("stats-artist/{artistName}") {
        fun createRoute(artistName: String): String = "stats-artist/${artistName.urlEncode()}"
        const val ARG_NAME = "artistName"
    }

    /** What Auto-DJ learned from the user's skips, accessible from the Auto-DJ settings. */
    data object LearnedSkips : Screen("autodj-learned")

    /** Velvet server URL / account / connection test, accessible from Settings. */
    data object ServerSettings : Screen("server-settings")

    /** Velvet / Dark / Light visual theme picker, accessible from Settings. */
    data object ThemeSettings : Screen("theme-settings")

    /** Public Links management (list / copy / open / revoke), accessible from Settings. */
    data object PublicLinks : Screen("public-links")

    /** Native Android equalizer (per-band gains), accessible from the drawer. */
    data object EqualizerSettings : Screen("equalizer-settings")

    /** UI language picker (12 languages + system default), accessible from the drawer. */
    data object LanguageSettings : Screen("language-settings")
}

/**
 * Percent-encode a nav-route path segment using [android.net.Uri.encode].
 *
 * Deliberately NOT [java.net.URLEncoder] — URLEncoder is form-encoding: it
 * turns spaces into `+` and literal `+` into `%2B`. Nav Compose then applies
 * [android.net.Uri.decode] on the extracted path arg, which reverses `%2B` back
 * into a literal `+`. If we then ran [java.net.URLDecoder.decode] on top,
 * every literal `+` in the name would collapse to a space — silently mangling
 * playlist / artist names that contain `+` (a very real bug: a playlist named
 * "Luana 3***+" was received as "Luana 3*** ", trailing space, breaking every
 * subsequent load).
 *
 * `Uri.encode` uses percent-encoding for all non-unreserved chars — space →
 * `%20`, `+` → `%2B`, etc. Nav Compose's `Uri.decode` round-trips both back
 * losslessly. No client-side second decode step is needed.
 */
private fun String.urlEncode(): String = android.net.Uri.encode(this)
