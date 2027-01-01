package com.tiritibambix.sharesonic.widget

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.media3.common.Player
import com.tiritibambix.sharesonic.data.settings.AppTheme
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.ui.theme.colorScheme
import com.tiritibambix.sharesonic.ui.theme.inks
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** The settings the widget shows or is drawn with. */
data class WidgetLook(
    val theme: AppTheme,
    val accent: Int?,
    /** The accent follows the artwork. */
    val accentDynamic: Boolean,
    /** BCP-47 tag, empty for the phone's language. */
    val language: String,
    val autoDj: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
)

fun widgetLook(repo: SettingsRepository): Flow<WidgetLook> = combine(
    combine(repo.appTheme, repo.accentColor, repo.accentDynamic, repo.appLanguage) { theme, accent, dynamic, language ->
        WidgetLook(theme, accent, dynamic, language)
    },
    repo.autoDjEnabled,
    repo.repeatMode,
) { look, autoDj, repeatMode ->
    look.copy(autoDj = autoDj, repeatMode = repeatMode)
}.distinctUntilChanged()

/** The app's own colours, accent included. All opaque: a widget can't tint with a
 *  see-through colour. */
class WidgetPalette(
    val base: Color,
    /** Halo behind the cover, null for none. */
    val glow: Color?,
    val accent: Color,
    val onAccent: Color,
    val text: Color,
    val textSoft: Color,
)

fun WidgetLook.palette(artColor: Int?): WidgetPalette {
    val art = artColor?.let { Color(it) }
    val scheme = theme.colorScheme(if (accentDynamic) art else accent?.let { Color(it) })
    val text = theme.inks().textPrimary
    val base = scheme.surface
    return WidgetPalette(
        base = base,
        glow = when (theme) {
            // Pure black is the point of this theme.
            AppTheme.HIGH_CONTRAST -> null
            AppTheme.LIGHT -> lerp(base, art ?: scheme.primary, 0.24f)
            else -> lerp(base, art ?: scheme.primary, 0.36f)
        },
        accent = scheme.primary,
        onAccent = scheme.onPrimary,
        text = text,
        // Lighter than the app's secondary ink, which would be lost on the halo.
        textSoft = lerp(base, text, 0.76f),
    )
}
