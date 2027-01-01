package com.tiritibambix.sharesonic.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.toArgb
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.tiritibambix.sharesonic.ui.player.vibrantOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/*
 * The widget's pictures. The cover is downloaded once, away from the drawing, and kept as a
 * file named after the artwork: a widget never waits for the network and never shows the
 * picture of another track.
 */

private const val COVER_PX = 320
/** Corner radius of the cover, as a part of its side. */
private const val COVER_CORNER = 0.11f

/** [color]: the artwork's vivid colour, null when it has none. */
class WidgetArt(val color: Int?)

private fun coverDir(context: Context) = File(context.filesDir, "widget")

private fun coverFile(context: Context, url: String): File =
    File(coverDir(context), "cover_${Integer.toHexString(url.withoutToken().hashCode())}.png")

/** Have the cover at [url] ready for [readWidgetCover]. Null when it can't be had. */
suspend fun cacheWidgetCover(context: Context, url: String): WidgetArt? = withContext(Dispatchers.IO) {
    val file = coverFile(context, url)
    val cover = readWidgetCover(context, url) ?: run {
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(COVER_PX)
            .allowHardware(false)
            .build()
        val loaded = ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)
            ?.bitmap ?: return@withContext null
        roundedSquare(loaded).also { picture ->
            runCatching {
                file.parentFile?.mkdirs()
                // Written aside then swapped in: a widget may be reading.
                val temp = File(file.path + ".tmp")
                temp.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
                check(temp.renameTo(file))
            }.onFailure { return@withContext null }
            coverDir(context).listFiles()?.forEach { if (it != file) it.delete() }
        }
    }
    WidgetArt(vibrantOf(cover)?.toArgb())
}

/** The cover kept for [url], null when there is none. No network. */
fun readWidgetCover(context: Context, url: String): Bitmap? {
    val file = coverFile(context, url)
    if (!file.exists()) return null
    return runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
}

/** [source] cropped to a square with round corners. Drawn in the picture because widgets can
 *  only round a view since Android 12. */
private fun roundedSquare(source: Bitmap): Bitmap {
    val side = COVER_PX.toFloat()
    val scale = side / minOf(source.width, source.height)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(scale, scale)
                postTranslate((side - source.width * scale) / 2f, (side - source.height * scale) / 2f)
            })
        }
    }
    return Bitmap.createBitmap(COVER_PX, COVER_PX, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawRoundRect(0f, 0f, side, side, side * COVER_CORNER, side * COVER_CORNER, paint)
    }
}

/**
 * The widget's background: [base] with a halo of [glow] behind the cover, like the player's.
 *
 * @param width and the other lengths are in dp, [scale] is the number of pixels drawn for each.
 * @param corner 0 when the system rounds the widget itself.
 */
fun widgetBackdrop(
    width: Float,
    height: Float,
    scale: Float,
    base: Int,
    glow: Int?,
    glowX: Float,
    glowY: Float,
    corner: Float,
): Bitmap {
    val w = (width * scale).toInt().coerceAtLeast(1)
    val h = (height * scale).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = base }
    val radius = corner * scale
    canvas.drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), radius, radius, paint)
    if (glow != null) {
        // Fades to the same colour without opacity, over the base drawn above.
        val clear = glow and 0x00FFFFFF
        val half = clear or (0x73 shl 24)
        paint.shader = RadialGradient(
            glowX * scale,
            glowY * scale,
            maxOf(w, h) * 0.95f,
            intArrayOf(glow, half, clear),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), radius, radius, paint)
    }
    return bitmap
}
