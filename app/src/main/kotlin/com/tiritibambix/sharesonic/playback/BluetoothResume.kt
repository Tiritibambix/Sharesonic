package com.tiritibambix.sharesonic.playback

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Starts the music again when the Bluetooth device whose disconnection paused it comes back.
 *
 * Only that pause counts: a pause by the user, a call, unplugged wired headphones or another
 * Bluetooth device never restart anything, and neither does a return after [WAIT_MS]. All
 * callbacks and [player] are on the main thread.
 *
 * While [isWaiting], the service must stay in the foreground: Android stops a paused service
 * after a few minutes, and refuses to start one again from the background.
 *
 * @param onWaitEnded the wait is over and nothing was started
 */
class BluetoothResume(
    context: Context,
    private val player: Player,
    private val scope: CoroutineScope,
    private val onWaitEnded: () -> Unit,
) : AudioDeviceCallback(), Player.Listener {

    private class LostDevice(val name: String, val at: Long)

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** Last Bluetooth output that went away. Reported shortly before or after the pause. */
    private var lost: LostDevice? = null
    private var waiting: Job? = null

    val isWaiting: Boolean get() = waiting != null

    var enabled: Boolean = false
        set(value) {
            field = value
            if (!value) stopWaiting()
        }

    fun register() {
        player.addListener(this)
        audioManager.registerAudioDeviceCallback(this, Handler(Looper.getMainLooper()))
    }

    fun release() {
        audioManager.unregisterAudioDeviceCallback(this)
        player.removeListener(this)
        waiting?.cancel()
        waiting = null
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        when {
            playWhenReady -> {
                waiting?.cancel()
                waiting = null
            }
            enabled && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> startWaiting()
            else -> stopWaiting()
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        // Queue cleared, notification dismissed, or a failed track.
        if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) stopWaiting()
    }

    private fun startWaiting() {
        lost = lost?.takeIf { SystemClock.elapsedRealtime() - it.at <= LINK_MS }
        waiting?.cancel()
        waiting = scope.launch {
            if (lost == null) delay(LINK_MS)
            // Still no Bluetooth device gone: wired headphones were unplugged.
            if (lost != null) delay(WAIT_MS)
            stopWaiting()
        }
    }

    private fun stopWaiting() {
        val job = waiting ?: return
        waiting = null
        onWaitEnded()
        job.cancel()
    }

    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
        val device = removedDevices.firstOrNull { it.isBluetoothOutput() } ?: return
        // Another device leaving during the wait must not take the place of the awaited one.
        if (isWaiting && lost != null) return
        lost = LostDevice(device.productName.toString(), SystemClock.elapsedRealtime())
    }

    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
        val job = waiting ?: return
        val name = lost?.name ?: return
        if (addedDevices.none { it.isBluetoothOutput() && it.productName.toString() == name }) return
        scope.launch {
            // The headset is announced before it is ready to play: the start would be lost.
            delay(SETTLE_MS)
            if (waiting !== job) return@launch
            // Something else plays by now (a video on the phone): leave it alone.
            if (audioManager.isMusicActive) stopWaiting() else player.play()
        }
    }

    /** A Bluetooth output for music. The one for calls is a separate device, ignored here. */
    private fun AudioDeviceInfo.isBluetoothOutput(): Boolean = isSink && type in BLUETOOTH_TYPES

    private companion object {
        /** How long a returning device starts the music again. */
        const val WAIT_MS = 30 * 60_000L

        /** Longest time between the pause and the report of the device that caused it. */
        const val LINK_MS = 10_000L

        const val SETTLE_MS = 1_000L

        // Constants added after API 26: inlined by the compiler, never met on older versions.
        val BLUETOOTH_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
        )
    }
}
