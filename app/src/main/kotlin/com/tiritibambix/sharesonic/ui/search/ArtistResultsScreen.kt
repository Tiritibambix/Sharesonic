package com.tiritibambix.sharesonic.ui.search

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.settings.ServerSettings
import com.tiritibambix.sharesonic.ui.player.PlayerViewModel

/**
 * Songs of an artist, whose tracks are often scattered over compilation folders. Reached by
 * tapping an artist in [SearchScreen] (songs fetched by [SearchViewModel.fetchArtistSongsRaw])
 * or in the statistics.
 */
@Composable
fun ArtistResultsScreen(
    artistName: String,
    songs: List<EntryDto>,
    settings: ServerSettings,
    playerViewModel: PlayerViewModel,
    onBack: () -> Unit,
    onOpenNowPlaying: () -> Unit
) {
    SongListScreen(
        title = artistName,
        songs = songs,
        emptyText = stringResource(R.string.search_no_results, artistName),
        settings = settings,
        playerViewModel = playerViewModel,
        onBack = onBack,
        onOpenNowPlaying = onOpenNowPlaying,
    )
}
