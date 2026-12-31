package com.tiritibambix.sharesonic.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.ui.player.NoArtworkThumb
import com.tiritibambix.sharesonic.ui.player.rememberAmbientColor
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvPillShape
import com.tiritibambix.sharesonic.utils.tvFocusRing

/** What the tracks of an album folder have in common. */
internal class AlbumInfo(
    /** Album tag, or null when the tracks have none. */
    val title: String?,
    /** Null when unknown, or when there are several (see [variousArtists]). */
    val artist: String?,
    val variousArtists: Boolean,
    val year: Int?,
    val coverArt: String?,
    /** At least one track has a number. */
    val numbered: Boolean,
    val multiDisc: Boolean,
)

/**
 * The album these [tracks] make up, or null for a folder of loose tracks. An album is one
 * album tag shared by all; without any tag, tracks that don't have different covers.
 */
internal fun albumOf(tracks: List<EntryDto>): AlbumInfo? {
    if (tracks.isEmpty()) return null
    fun distinctNames(name: (EntryDto) -> String?): List<String> =
        tracks.mapNotNull { name(it)?.trim()?.takeIf(String::isNotEmpty) }.distinctBy { it.lowercase() }

    val albums = distinctNames { it.album }
    val covers = tracks.mapNotNull { it.coverArt }.distinct()
    if (albums.size > 1 || (albums.isEmpty() && covers.size > 1)) return null

    val artists = distinctNames { it.artist }
    val artist = distinctNames { it.albumArtist }.singleOrNull() ?: artists.singleOrNull()
    return AlbumInfo(
        title = albums.firstOrNull(),
        artist = artist,
        variousArtists = artist == null && artists.size > 1,
        year = tracks.mapNotNull { it.year }.distinct().singleOrNull(),
        coverArt = covers.firstOrNull(),
        numbered = tracks.any { it.track != null },
        multiDisc = tracks.mapNotNull { it.disc }.distinct().size > 1,
    )
}

/**
 * Whether a folder is shown as a list of tracks (header, no letters) and not as a list of
 * folders: it only holds tracks, or it is an album with a few sub-folders (scans, a bonus
 * disc).
 */
internal fun isTrackList(entries: List<EntryDto>): Boolean {
    val tracks = entries.filter { !it.isDir }
    val folders = entries.size - tracks.size
    return tracks.isNotEmpty() && (folders == 0 || (folders < tracks.size && albumOf(tracks) != null))
}

/**
 * Display order of a folder. In a list of tracks the sub-folders go last, and an album whose
 * tracks are all numbered follows those numbers: the server sorts by file name, which puts
 * "10" before "2". Anything else keeps the server's order.
 */
internal fun inDisplayOrder(entries: List<EntryDto>): List<EntryDto> {
    if (!isTrackList(entries)) return entries
    val (folders, tracks) = entries.partition { it.isDir }
    // Two tracks with the same number: the tags can't be trusted.
    val trusted = albumOf(tracks) != null && tracks.none { it.track == null } &&
        tracks.distinctBy { (it.disc ?: 1) to it.track }.size == tracks.size
    val ordered = if (trusted) tracks.sortedWith(compareBy({ it.disc ?: 1 }, { it.track })) else tracks
    return ordered + folders
}

/** "4:05", or "1:02:09" from an hour. */
internal fun formatLength(seconds: Int): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/**
 * Top of a list of tracks (see [isTrackList]): Play and Shuffle, and for an album its cover,
 * artist and year. Side by side on a wide screen or a TV, stacked on a phone.
 *
 * @param album null for loose tracks, whose rows keep their own covers
 * @param playLoading the tracks of the sub-folders are being fetched (same for [shuffleLoading])
 * @param playModifier goes on the Play button (TV focus)
 */
@Composable
internal fun TracksHeader(
    folderName: String,
    tracks: List<EntryDto>,
    album: AlbumInfo?,
    coverUrl: String?,
    playLoading: Boolean,
    shuffleLoading: Boolean,
    playModifier: Modifier,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
) {
    val isTV = LocalIsTV.current
    val buttons: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onPlay,
                modifier = Modifier.weight(1f).then(playModifier).tvFocusRing(isTV, TvPillShape),
            ) {
                ButtonContent(Icons.Default.PlayArrow, stringResource(R.string.player_play), playLoading)
            }
            OutlinedButton(
                onClick = onShuffle,
                modifier = Modifier.weight(1f).tvFocusRing(isTV, TvPillShape),
            ) {
                ButtonContent(Icons.Default.Shuffle, stringResource(R.string.browser_shuffle), shuffleLoading)
            }
        }
    }
    val glow = rememberAmbientColor(coverUrl, vibrant = true)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                // The cover's colour, fading out behind it (as on Now Playing).
                if (glow != null) drawRect(
                    Brush.radialGradient(
                        colors = listOf(glow.copy(alpha = 0.35f), Color.Transparent),
                        center = Offset(size.width / 2f, 0f),
                        radius = size.maxDimension.coerceAtLeast(1f),
                    )
                )
            }
    ) {
        val wide = isTV || maxWidth >= 560.dp
        if (wide) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                if (album != null) HeaderCover(coverUrl, folderName, Modifier.size(180.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    HeaderText(folderName, tracks, album, TextAlign.Start)
                    buttons(Modifier.widthIn(max = 400.dp))
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (album != null) {
                    HeaderCover(coverUrl, folderName, Modifier.size(minOf(this@BoxWithConstraints.maxWidth * 0.62f, 260.dp)))
                }
                HeaderText(folderName, tracks, album, TextAlign.Center)
                buttons(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun HeaderCover(url: String?, seedKey: String, modifier: Modifier) {
    val shape = RoundedCornerShape(12.dp)
    if (url != null) {
        AsyncImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
        )
    } else {
        NoArtworkThumb(seedKey = seedKey, modifier = modifier, shape = shape)
    }
}

@Composable
private fun HeaderText(folderName: String, tracks: List<EntryDto>, album: AlbumInfo?, align: TextAlign) {
    val artist = if (album?.variousArtists == true) stringResource(R.string.home_various_artists) else album?.artist
    // The total is only shown when every length is known.
    val seconds = tracks.mapNotNull { it.duration }.takeIf { it.size == tracks.size }?.sum()
    val count = LocalContext.current.resources
        .getQuantityString(R.plurals.links_song_count, tracks.size, tracks.size)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            album?.title ?: folderName,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            textAlign = align,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        if (artist != null) {
            Text(
                artist,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.textSecondary,
                textAlign = align,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text(
            listOfNotNull(album?.year?.toString(), count, seconds?.let(::formatLength)).joinToString("  ·  "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.textSecondary,
            textAlign = align,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun RowScope.ButtonContent(icon: ImageVector, label: String, loading: Boolean) {
    if (loading) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            color = LocalContentColor.current,
            strokeWidth = 2.dp,
        )
    } else {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
    }
    Spacer(Modifier.width(8.dp))
    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/**
 * Row content of an album's track: number, title and length. The cover is in the header, and
 * so is the artist: it only shows here when this track's differs.
 */
@Composable
internal fun RowScope.AlbumTrackContent(track: EntryDto, album: AlbumInfo) {
    if (album.numbered) {
        val number = track.track?.toString().orEmpty()
        Text(
            if (album.multiDisc && number.isNotEmpty()) "${track.disc ?: 1}-$number" else number,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.textSecondary,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 28.dp),
        )
    }
    Column(
        modifier = Modifier.weight(1f).heightIn(min = 40.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            track.displayName,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        track.artist?.takeIf { it.isNotBlank() && !it.trim().equals(album.artist, ignoreCase = true) }?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    track.duration?.let {
        Text(
            formatLength(it),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.textSecondary,
        )
    }
}
