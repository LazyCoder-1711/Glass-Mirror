package com.glassmirror

import android.graphics.Paint as APaint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.util.Calendar
import kotlinx.coroutines.delay

private val OLED = 0xFFD9F4FF.toInt()

// Approximate digit heights (px) of the U8g2 fonts used by the firmware.
private val HELV_ASC = intArrayOf(6, 8, 9, 10, 13, 17)
private val LOGI_ASC = intArrayOf(16, 20, 24, 28, 32, 38, 42, 50)

/** Approximation of what the OLED shows. Same layout rules as the firmware, but with system fonts. */
@Composable
fun OledPreview(
    s: DeviceSettings,
    media: MediaInfo,
    art: ArtResult?,
    weather: String,
    connected: Boolean,
    modifier: Modifier = Modifier,
) {
    val artImage = remember(art) { art?.preview?.asImageBitmap() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(80)
        }
    }
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .clip(shape)
            .background(Color.Black)
            .border(1.dp, Color.White.copy(alpha = 0.25f), shape)
    ) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(2f)) {
            val k = size.width / 128f
            val t = now // read here so only the draw phase re-runs
            scale(k, k, pivot = Offset.Zero) {
                drawOled(s, media, artImage, weather, connected, t)
            }
            // pixel grid
            val line = Color.Black.copy(alpha = 0.35f)
            for (i in 1 until 128) drawLine(line, Offset(i * k, 0f), Offset(i * k, size.height), strokeWidth = k * 0.12f)
            for (j in 1 until 64) drawLine(line, Offset(0f, j * k), Offset(size.width, j * k), strokeWidth = k * 0.12f)
        }
    }
}

private fun timeText(s: DeviceSettings, c: Calendar, sec: Boolean): String {
    var h = c.get(Calendar.HOUR_OF_DAY)
    val m = c.get(Calendar.MINUTE)
    val sc = c.get(Calendar.SECOND)
    if (!s.hour24) {
        h %= 12
        if (h == 0) h = 12
    }
    val hs = if (s.hour24) "%02d".format(h) else h.toString()
    return if (sec) "%s:%02d:%02d".format(hs, m, sc) else "%s:%02d".format(hs, m)
}

private fun fitClock(p: APaint, s: DeviceSettings, c: Calendar, maxH: Int, maxW: Float): Pair<String, Int> {
    var idx = s.clockSize.coerceIn(0, sizeCount(s.clockStyle) - 1)
    var sec = s.showSeconds
    var text = timeText(s, c, sec)
    val table = if (s.clockStyle == 1) LOGI_ASC else HELV_ASC
    while (true) {
        val asc = table[idx]
        p.textSize = asc / 0.72f
        if ((asc <= maxH && p.measureText(text) <= maxW) || (idx == 0 && !sec)) return text to asc
        if (sec) {
            sec = false
            text = timeText(s, c, false)
            continue
        }
        idx--
    }
}

private fun DrawScope.scrollText(text: String, x: Float, y: Float, w: Float, p: APaint, now: Long) {
    if (text.isEmpty()) return
    val tw = p.measureText(text)
    clipRect(x, 0f, x + w, 64f) {
        val nc = drawContext.canvas.nativeCanvas
        if (tw <= w) {
            nc.drawText(text, x, y, p)
        } else {
            val period = tw + 24f
            val phase = ((now / 45) % (period.toInt() + 30)).toInt()
            val off = if (phase < 30) 0f else (phase - 30).toFloat()
            nc.drawText(text, x - off, y, p)
            nc.drawText(text, x - off + period, y, p)
        }
    }
}

private fun DrawScope.drawOled(
    s: DeviceSettings,
    media: MediaInfo,
    art: ImageBitmap?,
    weather: String,
    connected: Boolean,
    now: Long,
) {
    val nc = drawContext.canvas.nativeCanvas
    val cal = Calendar.getInstance().apply { timeInMillis = now }

    val clockP = APaint(APaint.ANTI_ALIAS_FLAG).apply {
        color = OLED
        typeface = when (s.clockStyle) {
            1 -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
            2 -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            else -> Typeface.DEFAULT_BOLD
        }
    }
    val small = APaint(APaint.ANTI_ALIAS_FLAG).apply {
        color = OLED
        typeface = Typeface.MONOSPACE
        textSize = 10f
    }
    val tiny = APaint(APaint.ANTI_ALIAS_FLAG).apply {
        color = OLED
        typeface = Typeface.MONOSPACE
        textSize = 8.3f
    }

    val title = asciiFold(media.title).let {
        if (it.isBlank() && media.title.isNotBlank()) "(non-Latin title)" else it.ifBlank { "No media" }
    }
    val artist = asciiFold(media.artist)
    val wx = if (s.showWeather) weather else ""
    val apW = if (s.hour24) 0f else 13f
    val ampm = if (cal.get(Calendar.HOUR_OF_DAY) >= 12) "PM" else "AM"
    val btText = if (connected) "BT linked" else "BT waiting"

    when (s.mode) {
        1 -> { // clock only
            val (text, asc) = fitClock(clockP, s, cal, 64, 128f - apW)
            val cw = clockP.measureText(text) + apW
            val wantInfo = s.showDate || wx.isNotEmpty()
            val showInfo = wantInfo && asc + 15 <= 64
            val block = asc + if (showInfo) 14 else 0
            val top = (64 - block) / 2
            val x = when (s.clockAlign) { 0 -> 0f; 1 -> (128f - cw) / 2; else -> 128f - cw }
            nc.drawText(text, x, (top + asc).toFloat(), clockP)
            if (apW > 0) nc.drawText(ampm, x + cw - apW + 1, (top + 7).toFloat(), tiny)
            if (showInfo) {
                val ds = java.text.SimpleDateFormat("EEE dd MMM", java.util.Locale.ENGLISH).format(cal.time)
                val y = (top + asc + 14).toFloat()
                val dW = if (s.showDate) small.measureText(ds) else 0f
                val wW = small.measureText(wx)
                if (dW > 0 && wW > 0) {
                    if (dW + wW + 8 <= 128f) {
                        nc.drawText(ds, 0f, y, small)
                        nc.drawText(wx, 128f - wW, y, small)
                    } else {
                        nc.drawText(wx, (128f - wW) / 2, y, small)
                    }
                } else if (dW > 0) {
                    nc.drawText(ds, (128f - dW) / 2, y, small)
                } else if (wW > 0) {
                    nc.drawText(wx, (128f - wW) / 2, y, small)
                }
            }
        }

        2 -> { // media focus
            var rightLimit = 128f
            val (text, asc) = fitClock(clockP, s, cal, 11, 56f - apW)
            val cw = clockP.measureText(text) + apW
            nc.drawText(text, 128f - cw, asc.toFloat(), clockP)
            if (apW > 0) nc.drawText(ampm, 128f - apW + 1, 7f, tiny)
            rightLimit = 128f - cw - 4
            if (wx.isNotEmpty() && rightLimit > 20f) {
                clipRect(0f, 0f, rightLimit, 12f) { nc.drawText(wx, 0f, 7f, tiny) }
            }
            drawLine(Color(OLED), Offset(0f, 12.5f), Offset(128f, 12.5f), strokeWidth = 1f)
            if (art != null) {
                drawImage(art, dstOffset = IntOffset(0, 15), dstSize = IntSize(48, 48), filterQuality = FilterQuality.None)
                scrollText(title, 52f, 30f, 76f, small, now)
                scrollText(artist, 52f, 44f, 76f, small, now)
                nc.drawText(btText, 52f, 62f, tiny)
            } else {
                scrollText(title, 2f, 34f, 124f, small, now)
                scrollText(artist, 2f, 48f, 124f, small, now)
            }
        }

        else -> { // dashboard
            val wW = if (wx.isNotEmpty()) small.measureText(wx) else 0f
            val maxW = when {
                wW == 0f -> 128f - apW
                s.clockAlign == 1 -> 128f - 2 * (wW + 2) - apW
                else -> 128f - wW - 4 - apW
            }
            val (text, asc) = fitClock(clockP, s, cal, 30, maxW)
            val cw = clockP.measureText(text) + apW
            val x = when (s.clockAlign) { 0 -> 0f; 1 -> (128f - cw) / 2; else -> 128f - cw }
            nc.drawText(text, x, asc.toFloat(), clockP)
            if (apW > 0) nc.drawText(ampm, x + cw - apW + 1, 7f, tiny)
            if (wW > 0) nc.drawText(wx, if (s.clockAlign == 2) 0f else 128f - wW, 9f, small)

            val hdrH = asc + 1
            if (asc <= 16) drawLine(Color(OLED), Offset(0f, hdrH + 1.5f), Offset(128f, hdrH + 1.5f), strokeWidth = 1f)
            val y0 = hdrH + 3
            val bodyH = 64 - y0
            if (art != null && bodyH >= 48) {
                drawImage(art, dstOffset = IntOffset(0, y0), dstSize = IntSize(48, 48), filterQuality = FilterQuality.None)
                scrollText(title, 52f, (y0 + 16).toFloat(), 76f, small, now)
                scrollText(artist, 52f, (y0 + 30).toFloat(), 76f, small, now)
                nc.drawText(btText, 52f, (y0 + 46).toFloat(), tiny)
            } else if (bodyH >= 24) {
                scrollText(title, 2f, (y0 + 10).toFloat(), 124f, small, now)
                scrollText(artist, 2f, (y0 + 23).toFloat(), 124f, small, now)
            } else if (bodyH >= 11) {
                val line = if (artist.isNotEmpty()) "$title - $artist" else title
                scrollText(line, 2f, (y0 + 9).toFloat(), 124f, small, now)
            }
        }
    }
}
