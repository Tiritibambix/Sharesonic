package com.tiritibambix.sharesonic.ui.theme

import android.content.res.Configuration
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import com.tiritibambix.sharesonic.data.settings.AppTheme

/**
 * Makes the clock and the icons of the system bars readable on the app's theme: dark on
 * the light one, white on the others. Left alone they follow the phone's own dark mode,
 * which says nothing about the theme picked in the app.
 */
@Composable
fun ThemedSystemBars(activity: ComponentActivity, appTheme: AppTheme) {
    val dark = appTheme.isDark
    DisposableEffect(dark) {
        activity.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
            navigationBarStyle = SystemBarStyle.auto(NAV_SCRIM_LIGHT, NAV_SCRIM_DARK) { dark },
        )
        onDispose { }
    }
}

/**
 * The phone's configuration, with the dark mode of the app's theme, to provide as
 * [LocalConfiguration]: bottom sheets have a window of their own, and the icons above it
 * follow isSystemInDarkTheme().
 */
@Composable
fun rememberThemedConfiguration(appTheme: AppTheme): Configuration {
    val dark = appTheme.isDark
    val system = LocalConfiguration.current
    return remember(system, dark) {
        Configuration(system).apply {
            val night = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        }
    }
}

private val AppTheme.isDark: Boolean get() = this != AppTheme.LIGHT

// Behind the navigation buttons before Android 10: the values enableEdgeToEdge uses itself.
private val NAV_SCRIM_LIGHT = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val NAV_SCRIM_DARK = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
