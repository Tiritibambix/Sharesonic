package com.tiritibambix.sharesonic.ui.common

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.tiritibambix.sharesonic.data.ArtistPicture
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.settings.ServerSettings
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Covers the server didn't send along with a song, a folder or an artist, looked up when
 * they are about to show. One instance for the whole app, so nothing is asked for twice.
 * A lookup that failed is not remembered: it is made again the next time the item shows.
 *
 * Call it from the main thread.
 */
class CoverFinder(private val scope: CoroutineScope, private val settingsRepo: SettingsRepository) {

    private val _found = MutableStateFlow<Map<String, String?>>(emptyMap())
    /** Song or folder path → album-art file, null when it has none. */
    val found: StateFlow<Map<String, String?>> = _found

    private val _artists = MutableStateFlow<Map<String, ArtistPicture?>>(emptyMap())
    /** Artist name → picture, null when there is none. */
    val artists: StateFlow<Map<String, ArtistPicture?>> = _artists

    private val inFlight = HashSet<String>()
    private val slots = Semaphore(4)

    /** The cover embedded in the file [path], or the picture lying next to it. */
    fun findSong(path: String) = find(path, path, _found) { token -> getArtFilename(token, path) }

    /** The cover of one of the songs under the folder [path]. */
    fun findFolder(path: String) = find(path, path, _found) { token -> folderArt(token, path) }

    fun findArtist(name: String) = find(name, "artist:$name", _artists) { token -> artistPicture(token, name) }

    private fun <T> find(
        key: String,
        flightKey: String,
        into: MutableStateFlow<Map<String, T?>>,
        lookUp: suspend VelvetRepository.(token: String) -> Result<T?>,
    ) {
        if (key in into.value || !inFlight.add(flightKey)) return
        scope.launch {
            try {
                slots.withPermit {
                    val settings = settingsRepo.settings.first()
                    val token = VelvetSession.ensureToken(settings) ?: return@withPermit
                    val r = VelvetRepository(VelvetClient.build(settings.serverUrl)).lookUp(token)
                    if (r is Result.Success) into.update { it + (key to r.data) }
                }
            } finally {
                inFlight.remove(flightKey)
            }
        }
    }
}

/** [song] with the cover found for it when it came without one (looked up while it shows). */
@Composable
fun withFoundCover(song: EntryDto, covers: CoverFinder): EntryDto {
    if (song.coverArt != null) return song
    LaunchedEffect(song.id) { covers.findSong(song.id) }
    val found by covers.found.collectAsState()
    return found[song.id]?.let { song.copy(coverArt = it) } ?: song
}

/** Thumbnail URL of an album-art file (512 px at most, or the original when none exists). */
internal fun ServerSettings.thumbnailUrl(artFile: String): String =
    "${serverUrl.trimEnd('/')}/album-art/$artFile?compress=m&token=$jwtToken"

internal fun ServerSettings.artistPictureUrl(picture: ArtistPicture): String =
    if (picture.isCover) thumbnailUrl(picture.file)
    else "${serverUrl.trimEnd('/')}/api/v1/artists/images/${Uri.encode(picture.file)}?token=$jwtToken"
