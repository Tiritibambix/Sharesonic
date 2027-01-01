package com.tiritibambix.sharesonic.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvInitialFocus
import com.tiritibambix.sharesonic.utils.TvPillShape
import com.tiritibambix.sharesonic.utils.TvRefocusAfter
import com.tiritibambix.sharesonic.utils.tvFocusRing
import com.tiritibambix.sharesonic.utils.tvFocusTrap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Where each entry of the navigation drawer leads. */
class DrawerActions(
    val onOpenStats: () -> Unit,
    val onOpenServerSettings: () -> Unit,
    val onOpenAutoDjSettings: () -> Unit,
    val onOpenEqualizer: () -> Unit,
    val onOpenThemeSettings: () -> Unit,
    val onOpenLanguageSettings: () -> Unit,
    val onOpenPublicLinks: () -> Unit,
)

/**
 * Open / closed state of [AppDrawer].
 *
 * TV: ModalNavigationDrawer captures focus on its drawerContent slot when open (even
 * when that slot is empty), making our overlay unreachable via D-pad. A plain Boolean is
 * used there instead, so the phone and TV states never interfere.
 */
@Stable
class AppDrawerState internal constructor(
    internal val phone: DrawerState,
    private val scope: CoroutineScope,
    internal val isTV: Boolean,
) {
    internal var tvOpen by mutableStateOf(false)
    internal val menuButton = FocusRequester()

    val isOpen: Boolean get() = if (isTV) tvOpen else phone.isOpen

    fun open() {
        if (isTV) tvOpen = true else scope.launch { phone.open() }
    }

    fun close() {
        if (isTV) tvOpen = false else scope.launch { phone.close() }
    }
}

@Composable
fun rememberAppDrawerState(): AppDrawerState {
    val isTV = LocalIsTV.current
    val phone = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    return remember(phone, scope, isTV) { AppDrawerState(phone, scope, isTV) }
}

/** The hamburger, top-left of the screens that own a drawer. */
@Composable
fun DrawerMenuButton(state: AppDrawerState) {
    IconButton(
        onClick = state::open,
        modifier = Modifier
            .then(if (state.isTV) Modifier.focusRequester(state.menuButton) else Modifier)
            .tvFocusRing(state.isTV, TvCircleShape)
            .size(36.dp)
    ) {
        Icon(
            Icons.Default.Menu,
            contentDescription = stringResource(R.string.common_menu),
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * The hamburger navigation drawer, drawn around [content] (Home and the folder browser).
 *
 * Phone: a ModalNavigationDrawer, which natively supports the partial fold / unfold drag,
 * with the sheet at 80 % of the width so a sliver of the screen behind stays visible and
 * tappable. TV: ModalNavigationDrawer's offset-based hiding doesn't work there (the sheet
 * stays at x = 0 even when "closed"), so its slot is left empty and an overlay is used.
 *
 * Blurring [content] while the drawer is open is up to the caller, which usually has other
 * reasons to blur it too.
 */
@Composable
fun AppDrawer(
    state: AppDrawerState,
    actions: DrawerActions,
    content: @Composable () -> Unit,
) {
    // Back closes the drawer (it would otherwise leave the screen, or quit the app).
    // TV: focus returns to the hamburger.
    BackHandler(enabled = state.isOpen) { state.close() }
    TvRefocusAfter(state.isTV, state.isOpen) { runCatching { state.menuButton.requestFocus() } }

    ModalNavigationDrawer(
        drawerState = state.phone,
        gesturesEnabled = !state.isTV,
        drawerContent = {
            if (!state.isTV) {
                BoxWithConstraints {
                    ModalDrawerSheet(modifier = Modifier.width(maxWidth * 0.8f)) {
                        DrawerMenuItems(actions, onClose = state::close)
                    }
                }
            }
        }
    ) {
        Box(Modifier.fillMaxSize()) {
            content()
            if (state.isTV) {
                AnimatedVisibility(
                    visible = state.tvOpen,
                    enter = slideInHorizontally { -it } + fadeIn(animationSpec = tween(200)),
                    exit = slideOutHorizontally { -it } + fadeOut(animationSpec = tween(200))
                ) {
                    // Focus goes into the drawer when it opens and can't wander out of it
                    // (arrows would otherwise reach the screen behind); Back closes it.
                    val drawerFocus = remember { FocusRequester() }
                    TvInitialFocus(true, drawerFocus)
                    Row(Modifier.fillMaxSize()) {
                        ModalDrawerSheet(Modifier.width(320.dp).tvFocusTrap(true, drawerFocus)) {
                            DrawerMenuItems(actions, onClose = state::close)
                        }
                        // Scrim — tapping the dim area closes the drawer
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                                .clickable { state.close() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerMenuItems(actions: DrawerActions, onClose: () -> Unit) {
    // Scrolls: on a TV, or a phone held sideways, the last entries don't fit.
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp)
        )
        HorizontalDivider()
        DrawerItem(R.string.browser_drawer_server, Icons.Default.Dns) { onClose(); actions.onOpenServerSettings() }
        DrawerItem(R.string.browser_drawer_autodj, Icons.Default.Headphones) { onClose(); actions.onOpenAutoDjSettings() }
        DrawerItem(R.string.browser_drawer_equalizer, Icons.Default.GraphicEq) { onClose(); actions.onOpenEqualizer() }
        DrawerItem(R.string.browser_drawer_theme, Icons.Default.Palette) { onClose(); actions.onOpenThemeSettings() }
        DrawerItem(R.string.browser_drawer_language, Icons.Default.Language) { onClose(); actions.onOpenLanguageSettings() }
        DrawerItem(R.string.browser_drawer_public_links, Icons.Default.Link) { onClose(); actions.onOpenPublicLinks() }
        DrawerItem(R.string.stats_title, Icons.Default.BarChart) { onClose(); actions.onOpenStats() }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun DrawerItem(labelRes: Int, icon: ImageVector, onClick: () -> Unit) {
    NavigationDrawerItem(
        label = { Text(stringResource(labelRes)) },
        icon = { Icon(icon, contentDescription = null) },
        selected = false,
        onClick = onClick,
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .tvFocusRing(LocalIsTV.current, TvPillShape, 1.02f)
    )
}
