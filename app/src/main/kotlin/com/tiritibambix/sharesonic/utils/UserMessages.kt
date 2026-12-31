package com.tiritibambix.sharesonic.utils

import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Short messages for the user from code that has no screen of its own, such as a ViewModel
 * reporting that a playlist change failed. MainActivity shows them as toasts, resolving the
 * text itself so it follows the language picked in the app.
 */
object UserMessages {
    class Message(@StringRes val textRes: Int, val args: Array<out Any>)

    private val _messages = MutableSharedFlow<Message>(extraBufferCapacity = 8)
    val messages: SharedFlow<Message> = _messages

    fun show(@StringRes textRes: Int, vararg args: Any) {
        _messages.tryEmit(Message(textRes, args))
    }
}
