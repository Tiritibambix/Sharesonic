package com.tiritibambix.sharesonic.playback

import androidx.media3.common.Player

/**
 * The play/pause button, for the app (through its controller) and the widget alike.
 * `play()` alone does nothing on a player that stopped on an error or reached the end of
 * the queue: the first has to be prepared again, the second sent back to the start of the
 * last track.
 */
fun Player.togglePlayPause() {
    if (isPlaying) {
        pause()
        return
    }
    when (playbackState) {
        Player.STATE_IDLE -> if (mediaItemCount > 0) prepare()
        Player.STATE_ENDED -> seekToDefaultPosition()
        else -> Unit
    }
    play()
}
