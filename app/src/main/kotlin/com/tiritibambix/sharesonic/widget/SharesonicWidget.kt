package com.tiritibambix.sharesonic.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.media3.common.Player
import com.tiritibambix.sharesonic.MainActivity
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.playback.PlaybackService
import kotlinx.coroutines.flow.first
import java.util.Locale

/**
 * The home-screen widget: the current track in the app's own colours, with its buttons.
 *
 * It is drawn for the exact size it has on the screen, and every length below is worked out
 * from it. Fixed sizes used to cut the buttons off: what fits differs from phone to phone.
 */
class SharesonicWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Exact

    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val looks = widgetLook(SettingsRepository(context))
        val firstLook = looks.first()
        // The track is read inside the content: this function isn't run again while the
        // widget's session lasts, so anything read out here would stay as it is.
        provideContent {
            val look by looks.collectAsState(firstLook)
            val track = currentState<Preferences>().toWidgetSnapshot()
            val cover = remember(track.coverArtUrl, track.coverReady) {
                track.coverArtUrl?.takeIf { track.coverReady }?.let { readWidgetCover(context, it) }
            }
            val strings = remember(look.language) { context.inLanguage(look.language) }
            val palette = remember(look, track.artColor) { look.palette(track.artColor) }
            Frame(Scene(track, look, palette, cover, strings))
        }
    }
}

/** All there is to draw. */
private class Scene(
    val track: WidgetSnapshot,
    val look: WidgetLook,
    val colors: WidgetPalette,
    val cover: Bitmap?,
    /** In the app's language, which can differ from the phone's. */
    private val strings: Context,
) {
    fun text(id: Int, vararg args: Any): String = strings.getString(id, *args)

    /** How much larger than usual the user wants text. */
    val textScale: Float = strings.resources.configuration.fontScale.coerceAtLeast(1f)
}

private fun Context.inLanguage(tag: String): Context {
    if (tag.isEmpty()) return this
    val config = Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
    return createConfigurationContext(config)
}

// Lengths, in dp.
private const val GAP = 12f
private const val TITLE_LINE = 20f
private const val ARTIST_LINE = 17f
private const val STARS_LINE = 30f
/** Narrowest title worth showing. */
private const val MIN_TITLE = 70f
/** Smallest button a finger still hits. */
private const val MIN_BUTTON = 34f
private const val MAX_BUTTON = 44f
/** Play / pause compared to the other buttons. */
private const val PLAY_RATIO = 1.22f

@Composable
private fun Frame(scene: Scene) {
    val width = LocalSize.current.width.value
    val height = LocalSize.current.height.value
    val padding = if (height < 110f) 10f else 14f
    val innerWidth = width - 2 * padding
    val innerHeight = height - 2 * padding
    val stacked = height >= 150f && (width < 240f || height >= 300f)

    // Since Android 12 the system says how round widgets are, and rounds them.
    val systemCorners = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val backdrop = remember(width, height, scene.colors) {
        widgetBackdrop(
            width = width,
            height = height,
            scale = if (systemCorners) 0.5f else 2f,
            base = scene.colors.base.toArgb(),
            glow = scene.colors.glow?.toArgb(),
            glowX = if (stacked) width / 2 else minOf(innerHeight, innerWidth * 0.4f) / 2 + padding,
            glowY = if (stacked) height * 0.3f else height * 0.42f,
            corner = if (systemCorners) 0f else 20f,
        )
    }
    val frame = GlanceModifier.fillMaxSize().appWidgetBackground()
    Box(
        modifier = if (systemCorners) {
            frame.cornerRadius(android.R.dimen.system_app_widget_background_radius)
        } else frame,
    ) {
        Image(
            provider = ImageProvider(backdrop),
            contentDescription = null,
            modifier = GlanceModifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
        )
        Box(
            modifier = GlanceModifier.fillMaxSize().padding(padding.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                scene.track.title == null -> NothingToPlay(scene, innerWidth, innerHeight)
                stacked -> Stacked(scene, innerWidth, innerHeight)
                height < 84f || width < 240f -> OneLine(scene, innerWidth, innerHeight)
                height < 150f -> CoverAndControls(scene, innerWidth, innerHeight)
                else -> CoverOverControls(scene, innerWidth, innerHeight)
            }
        }
    }
}

// ── Layouts ───────────────────────────────────────────────────────────────

/** Nothing was ever played, or the queue was cleared: the buttons would do nothing. */
@Composable
private fun NothingToPlay(scene: Scene, width: Float, height: Float) {
    val cover = minOf(height, width * 0.3f, 72f)
    Row(
        modifier = GlanceModifier.fillMaxSize().clickable(openApp()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(scene, cover)
        Spacer(GlanceModifier.width(GAP.dp))
        Column(GlanceModifier.defaultWeight()) {
            Title(scene.text(R.string.app_name), scene)
            Artist(scene.text(R.string.player_nothing_playing), scene)
        }
    }
}

/** One row of the home screen, or a very narrow widget. */
@Composable
private fun OneLine(scene: Scene, width: Float, height: Float) {
    val button = minOf(height / PLAY_RATIO, MAX_BUTTON)
    val cover = minOf(height, 64f)
    // What is left once play / pause and the start of a title have their place.
    var room = width - button * PLAY_RATIO - 8f - MIN_TITLE
    /** Takes [length] out of the room, if [spare] is left for a longer title. */
    fun fits(length: Float, spare: Float = 0f): Boolean {
        if (room - length < spare) return false
        room -= length
        return true
    }
    val withNext = fits(button + 6f)
    val withCover = withNext && fits(cover + GAP)
    val withPrevious = withCover && fits(button + 6f, spare = 30f)
    val withAutoDj = withPrevious && fits(button + 6f, spare = 30f)
    Row(modifier = GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        if (withCover) {
            Cover(scene, cover)
            Spacer(GlanceModifier.width(GAP.dp))
        }
        TrackText(scene, GlanceModifier.defaultWeight(), artist = height >= 40f * scene.textScale)
        Spacer(GlanceModifier.width(8.dp))
        // In a row of their own: Glance drops what comes after the tenth element of one.
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (withPrevious) {
                PreviousButton(scene, button)
                Spacer(GlanceModifier.width(6.dp))
            }
            PlayButton(scene, button * PLAY_RATIO)
            if (withNext) {
                Spacer(GlanceModifier.width(6.dp))
                NextButton(scene, button)
            }
            if (withAutoDj) {
                Spacer(GlanceModifier.width(6.dp))
                AutoDjButton(scene, button)
            }
        }
    }
}

/** Short and wide: the cover takes the whole height, the rest is beside it. */
@Composable
private fun CoverAndControls(scene: Scene, width: Float, height: Float) {
    val cover = minOf(height, width * 0.36f)
    val side = width - cover - GAP
    val line = scene.textScale
    val artist = height >= (TITLE_LINE + ARTIST_LINE) * line + MIN_BUTTON * PLAY_RATIO
    val text = (TITLE_LINE + if (artist) ARTIST_LINE else 0f) * line
    Row(modifier = GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Cover(scene, cover)
        Spacer(GlanceModifier.width(GAP.dp))
        Column(modifier = GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
            TrackText(scene, GlanceModifier.fillMaxWidth(), artist = artist)
            Spacer(GlanceModifier.height(4.dp))
            Controls(scene, side, height - text - 4f)
        }
    }
}

/** The usual size: cover, text and stars above, the buttons across the whole width. */
@Composable
private fun CoverOverControls(scene: Scene, width: Float, height: Float) {
    val controls = MAX_BUTTON * PLAY_RATIO
    val top = height - controls - 10f
    val cover = minOf(top, width * 0.42f)
    val side = width - cover - GAP
    val line = scene.textScale
    val stars = side >= 110f && top >= (TITLE_LINE + ARTIST_LINE) * line + STARS_LINE
    val titleLines =
        if (top >= (2 * TITLE_LINE + ARTIST_LINE) * line + (if (stars) STARS_LINE else 0f)) 2 else 1
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(
            modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(scene, cover)
            Spacer(GlanceModifier.width(GAP.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                TrackText(scene, GlanceModifier.fillMaxWidth(), titleLines = titleLines)
                if (stars) Stars(scene, side)
            }
        }
        Spacer(GlanceModifier.height(10.dp))
        Controls(scene, width, controls)
    }
}

/** Narrow or tall: everything centred under the cover. */
@Composable
private fun Stacked(scene: Scene, width: Float, height: Float) {
    val controls = MAX_BUTTON * PLAY_RATIO
    val text = (TITLE_LINE + ARTIST_LINE) * scene.textScale
    val stars = width >= 120f && height >= 220f
    val room = height - controls - text - (if (stars) STARS_LINE else 0f) - 20f
    val cover = minOf(width, room).takeIf { it >= 40f }
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (cover != null) {
            Cover(scene, cover)
            Spacer(GlanceModifier.height(10.dp))
        }
        TrackText(scene, GlanceModifier.fillMaxWidth(), align = TextAlign.Center)
        if (stars) Stars(scene, minOf(width, 190f))
        Spacer(GlanceModifier.height(8.dp))
        Controls(scene, width, controls)
    }
}

// ── Pieces ────────────────────────────────────────────────────────────────

@Composable
private fun Cover(scene: Scene, side: Float) {
    val modifier = GlanceModifier.size(side.dp).clickable(openApp())
    if (scene.cover != null) {
        Image(
            provider = ImageProvider(scene.cover),
            contentDescription = scene.text(R.string.app_name),
            modifier = modifier,
        )
        return
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Tinted(R.drawable.widget_tile, scene.colors.text, GlanceModifier.fillMaxSize())
        Tinted(
            R.drawable.ic_widget_music,
            scene.colors.accent,
            GlanceModifier.size((side * 0.45f).dp),
            scene.text(R.string.app_name),
        )
    }
}

@Composable
private fun TrackText(
    scene: Scene,
    modifier: GlanceModifier,
    titleLines: Int = 1,
    artist: Boolean = true,
    align: TextAlign = TextAlign.Start,
) {
    Column(modifier = modifier.clickable(openApp())) {
        Title(scene.track.title.orEmpty(), scene, titleLines, align)
        val name = scene.track.artist
        if (artist && !name.isNullOrBlank()) Artist(name, scene, align)
    }
}

@Composable
private fun Title(text: String, scene: Scene, lines: Int = 1, align: TextAlign = TextAlign.Start) {
    Text(
        text = text,
        modifier = GlanceModifier.fillMaxWidth(),
        style = TextStyle(
            color = ColorProvider(scene.colors.text),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            textAlign = align,
        ),
        maxLines = lines,
    )
}

@Composable
private fun Artist(text: String, scene: Scene, align: TextAlign = TextAlign.Start) {
    Text(
        text = text,
        modifier = GlanceModifier.fillMaxWidth(),
        style = TextStyle(color = ColorProvider(scene.colors.textSoft), fontSize = 13.sp, textAlign = align),
        maxLines = 1,
    )
}

/** Nothing for a song that can't be rated. */
@Composable
private fun Stars(scene: Scene, width: Float) {
    if (scene.track.filepath == null) return
    val cell = (width / 5).coerceIn(20f, 34f)
    Row(
        modifier = GlanceModifier.height(STARS_LINE.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (star in 1..5) {
            val on = star <= scene.track.rating
            Box(
                modifier = GlanceModifier
                    .width(cell.dp)
                    .height(STARS_LINE.dp)
                    .clickable(actionRunCallback<RateCallback>(actionParametersOf(RateCallback.StarsKey to star))),
                // The first one lines up with the text above.
                contentAlignment = Alignment.CenterStart,
            ) {
                Tinted(
                    if (on) R.drawable.ic_widget_star_filled else R.drawable.ic_widget_star_outline,
                    if (on) scene.colors.accent else scene.colors.textSoft,
                    GlanceModifier.size(19.dp),
                    scene.text(if (star > 1) R.string.player_rating_stars else R.string.player_rating_star, star),
                )
            }
        }
    }
}

/**
 * The buttons, spread over [width]: Auto-DJ and repeat on either side of the three others,
 * as far as there is room. Repeat goes first, then Auto-DJ.
 */
@Composable
private fun Controls(scene: Scene, width: Float, height: Float) {
    /** Size of a button with [others] of them around play / pause, and 4 dp between two. */
    fun sizeWith(others: Int): Float =
        minOf(MAX_BUTTON, height / PLAY_RATIO, (width - 4f * others) / (others + PLAY_RATIO))

    val others = when {
        sizeWith(4) >= MIN_BUTTON -> 4
        sizeWith(3) >= MIN_BUTTON - 2f -> 3
        else -> 2
    }
    val size = sizeWith(others)
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (others == 4) {
            AutoDjButton(scene, size)
            Spacer(GlanceModifier.defaultWeight())
        } else if (others == 2) {
            Spacer(GlanceModifier.defaultWeight())
        }
        PreviousButton(scene, size)
        Spacer(GlanceModifier.defaultWeight())
        PlayButton(scene, size * PLAY_RATIO)
        Spacer(GlanceModifier.defaultWeight())
        NextButton(scene, size)
        Spacer(GlanceModifier.defaultWeight())
        if (others == 4) RepeatButton(scene, size) else if (others == 3) AutoDjButton(scene, size)
    }
}

@Composable
private fun PreviousButton(scene: Scene, size: Float) = RoundButton(
    scene, size, R.drawable.ic_widget_prev, scene.text(R.string.player_previous),
    transport(PlaybackService.Command.PREVIOUS),
)

@Composable
private fun NextButton(scene: Scene, size: Float) = RoundButton(
    scene, size, R.drawable.ic_widget_next, scene.text(R.string.player_next),
    transport(PlaybackService.Command.NEXT),
)

@Composable
private fun PlayButton(scene: Scene, size: Float) {
    val playing = scene.track.isPlaying
    RoundButton(
        scene, size,
        if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
        scene.text(if (playing) R.string.player_pause else R.string.player_play),
        transport(PlaybackService.Command.PLAY_PAUSE),
        disc = R.drawable.widget_circle,
        discColor = scene.colors.accent,
        iconColor = scene.colors.onAccent,
    )
}

/** On: in the accent colour, over a disc of the same. */
@Composable
private fun AutoDjButton(scene: Scene, size: Float) {
    val on = scene.look.autoDj
    ModeButton(
        scene, size, on, R.drawable.ic_widget_autodj,
        scene.text(if (on) R.string.player_autodj_on else R.string.player_autodj_off),
        actionRunCallback<ToggleAutoDjCallback>(),
    )
}

@Composable
private fun RepeatButton(scene: Scene, size: Float) {
    val mode = scene.look.repeatMode
    ModeButton(
        scene, size, mode != Player.REPEAT_MODE_OFF,
        if (mode == Player.REPEAT_MODE_ONE) R.drawable.ic_widget_repeat_one else R.drawable.ic_widget_repeat,
        scene.text(
            when (mode) {
                Player.REPEAT_MODE_ALL -> R.string.player_repeat_all
                Player.REPEAT_MODE_ONE -> R.string.player_repeat_one
                else -> R.string.player_repeat_off
            }
        ),
        actionRunCallback<RepeatCallback>(),
    )
}

@Composable
private fun ModeButton(scene: Scene, size: Float, on: Boolean, icon: Int, label: String, action: Action) =
    RoundButton(
        scene, size, icon, label, action,
        disc = if (on) R.drawable.widget_circle_strong else R.drawable.widget_circle_soft,
        discColor = if (on) scene.colors.accent else scene.colors.text,
        iconColor = if (on) scene.colors.accent else scene.colors.textSoft,
    )

@Composable
private fun RoundButton(
    scene: Scene,
    size: Float,
    icon: Int,
    label: String,
    action: Action,
    disc: Int = R.drawable.widget_circle_soft,
    discColor: Color = scene.colors.text,
    iconColor: Color = scene.colors.text,
) {
    Box(
        modifier = GlanceModifier.size(size.dp).clickable(action, R.drawable.widget_ripple),
        contentAlignment = Alignment.Center,
    ) {
        // A picture of a disc rather than a rounded box, which is square before Android 12.
        Tinted(disc, discColor, GlanceModifier.fillMaxSize())
        Tinted(icon, iconColor, GlanceModifier.size((size * 0.54f).dp), label)
    }
}

@Composable
private fun Tinted(drawable: Int, color: Color, modifier: GlanceModifier, label: String? = null) {
    Image(
        provider = ImageProvider(drawable),
        contentDescription = label,
        modifier = modifier,
        colorFilter = ColorFilter.tint(ColorProvider(color)),
    )
}

/** Brings the running app forward: MainActivity is singleTop. */
private fun openApp(): Action = actionStartActivity<MainActivity>()

private fun transport(command: PlaybackService.Command): Action =
    actionRunCallback<TransportCallback>(actionParametersOf(TransportCallback.CommandKey to command.name))
