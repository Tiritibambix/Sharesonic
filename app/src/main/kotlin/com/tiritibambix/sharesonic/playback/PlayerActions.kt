package com.tiritibambix.sharesonic.playback

import androidx.media3.common.Player

/** Playing, or about to once the track is loaded. Unlike `isPlaying`, it doesn't drop for a
 *  moment at each change of track. False during a call, which holds the music back. */
val Player.wantsToPlay: Boolean
    get() = playWhenReady &&
        playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
        (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)

/** Off, whole queue, this track, off. */
fun nextRepeatMode(mode: Int): Int = when (mode) {
    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
    else -> Player.REPEAT_MODE_OFF
}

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
