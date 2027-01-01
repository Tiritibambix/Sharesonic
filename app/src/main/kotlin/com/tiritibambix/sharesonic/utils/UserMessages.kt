package com.tiritibambix.sharesonic.utils

import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Short messages for the user from code that has no screen of its own, such as a ViewModel
 * reporting that a playlist change failed. [com.tiritibambix.sharesonic.ui.components.MessageBanner]
 * shows the latest one over the app, resolving the text itself so it follows the language
 * picked in the app.
 */
object UserMessages {
    class Text(@StringRes val res: Int, vararg val args: Any)

    /** What the button of a message does. */
    class Action(@StringRes val labelRes: Int, val onClick: () -> Unit)

    class Message(val text: Text, val detail: Text? = null, val action: Action? = null)

    private val _current = MutableStateFlow<Message?>(null)
    val current: StateFlow<Message?> = _current

    fun show(@StringRes textRes: Int, vararg args: Any) = show(Message(Text(textRes, *args)))

    fun show(message: Message) {
        _current.value = message
    }

    /** Take [message] off the screen, unless another one replaced it. */
    fun dismiss(message: Message) {
        _current.compareAndSet(message, null)
    }
}
