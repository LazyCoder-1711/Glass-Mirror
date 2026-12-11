package com.glassmirror

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

object GC {
    val bgTop = Color(0xFF070B1E)
    val bgMid = Color(0xFF1B1042)
    val bgBot = Color(0xFF06202F)
    val accent = Color(0xFF6FE7FF)
    val accent2 = Color(0xFFB690FF)
    val warm = Color(0xFFFF9E7A)
    val textHi = Color.White.copy(alpha = 0.95f)
    val textLo = Color.White.copy(alpha = 0.58f)
    val good = Color(0xFF5CF2A5)
    val warn = Color(0xFFFFD166)
    val bad = Color(0xFFFF6B7A)
}

@Composable
fun GlassTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(), content = content)
}

/** Slowly drifting colour orbs that the glass cards sit on top of. */
@Composable
fun AuroraBackground() {
    val t = rememberInfiniteTransition(label = "aurora")
    val p1 by t.animateFloat(0f, 1f, infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Reverse), label = "p1")
    val p2 by t.animateFloat(0f, 1f, infiniteRepeatable(tween(19000, easing = LinearEasing), RepeatMode.Reverse), label = "p2")
    val p3 by t.animateFloat(0f, 1f, infiniteRepeatable(tween(23000, easing = LinearEasing), RepeatMode.Reverse), label = "p3")
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(GC.bgTop, GC.bgMid, GC.bgBot)))
        fun orb(c: Color, cx: Float, cy: Float, r: Float) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(c.copy(alpha = 0.55f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = r,
                ),
                radius = r,
                center = Offset(cx, cy),
            )
        }
        orb(GC.accent, size.width * (0.15f + 0.6f * p1), size.height * (0.12f + 0.2f * p2), size.width * 0.8f)
        orb(GC.accent2, size.width * (0.9f - 0.6f * p2), size.height * (0.45f + 0.15f * p3), size.width * 0.9f)
        orb(GC.warm, size.width * (0.2f + 0.5f * p3), size.height * (0.88f - 0.2f * p1), size.width * 0.7f)
    }
}

/** Frosted-glass surface: translucent fill, top sheen and a specular rim light. */
@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.17f), Color.White.copy(alpha = 0.05f))))
            .drawWithContent {
                drawRect(
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.12f), Color.Transparent),
                        endY = size.height * 0.4f,
                    )
                )
                drawContent()
            }
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.6f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.28f))
                ),
                shape,
            )
            .padding(18.dp),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        color = GC.textHi,
        fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = 10.dp),
    )
}

@Composable
fun SettingRow(title: String, subtitle: String? = null, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = GC.textHi, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) Text(subtitle, color = GC.textLo, fontSize = 12.sp)
        }
        trailing()
    }
}

@Composable
fun Labeled(title: String, value: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, color = GC.textHi, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (value != null) Text(value, color = GC.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
fun GlassSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onChange: (Float) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var w by remember { mutableFloatStateOf(1f) }
    var last by remember { mutableFloatStateOf(value) }
    val cur by rememberUpdatedState(onChange)
    val span = range.endInclusive - range.start

    fun fromX(x: Float): Float {
        var f = (x / w).coerceIn(0f, 1f)
        if (steps > 0) {
            val n = steps + 1
            f = (f * n).roundToInt() / n.toFloat()
        }
        return range.start + f * span
    }

    fun emit(v: Float) {
        if (v != last) {
            last = v
            if (steps > 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        cur(v)
    }

    val frac = ((value - range.start) / span).coerceIn(0f, 1f)
    val animFrac by animateFloatAsState(frac, spring(stiffness = Spring.StiffnessMediumLow), label = "slider")

    Box(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .onSizeChanged { w = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(range.endInclusive, steps) { detectTapGestures { o -> emit(fromX(o.x)) } }
            .pointerInput(range.endInclusive, steps) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    emit(fromX(change.position.x))
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val knobR = 13.dp.toPx()
            val trackH = 6.dp.toPx()
            val cy = size.height / 2
            val x = knobR + animFrac * (size.width - 2 * knobR)
            drawRoundRect(
                Color.White.copy(alpha = 0.16f),
                topLeft = Offset(0f, cy - trackH / 2),
                size = Size(size.width, trackH),
                cornerRadius = CornerRadius(trackH / 2),
            )
            drawRoundRect(
                brush = Brush.horizontalGradient(listOf(GC.accent, GC.accent2), startX = 0f, endX = size.width),
                topLeft = Offset(0f, cy - trackH / 2),
                size = Size(x, trackH),
                cornerRadius = CornerRadius(trackH / 2),
            )
            drawCircle(Color.Black.copy(alpha = 0.25f), knobR + 1.dp.toPx(), Offset(x, cy + 2.dp.toPx()))
            drawCircle(
                brush = Brush.verticalGradient(
                    listOf(Color.White, Color(0xFFCFE0FF)),
                    startY = cy - knobR,
                    endY = cy + knobR,
                ),
                radius = knobR,
                center = Offset(x, cy),
            )
            drawCircle(Color.White.copy(alpha = 0.9f), knobR, Offset(x, cy), style = Stroke(1.5.dp.toPx()))
        }
    }
}

@Composable
fun GlassToggle(checked: Boolean, onChange: (Boolean) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val x by animateDpAsState(
        targetValue = if (checked) 22.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "toggleX",
    )
    val c by animateColorAsState(
        if (checked) GC.accent.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.18f),
        label = "toggleColor",
    )
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .width(52.dp)
            .height(30.dp)
            .clip(shape)
            .background(c)
            .border(1.dp, Color.White.copy(alpha = 0.35f), shape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onChange(!checked)
            }
            .padding(3.dp)
    ) {
        Box(
            Modifier
                .offset(x = x)
                .size(24.dp)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFD6E4FF))))
        )
    }
}

@Composable
fun GlassSegment(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val outer = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(outer)
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.18f), outer)
            .padding(3.dp)
    ) {
        options.forEachIndexed { i, label ->
            val sel = i == selected
            val bg by animateColorAsState(
                if (sel) Color.White.copy(alpha = 0.24f) else Color.Transparent,
                label = "seg$i",
            )
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(13.dp))
                    .background(bg)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        if (!sel) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(i)
                        }
                    }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (sel) GC.textHi else GC.textLo,
                    fontSize = 13.sp,
                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun GlassButton(text: String, modifier: Modifier = Modifier, primary: Boolean = false, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val sc by animateFloatAsState(
        if (pressed) 0.94f else 1f,
        spring(dampingRatio = 0.55f, stiffness = 600f),
        label = "btnScale",
    )
    val shape = RoundedCornerShape(50)
    val fill = if (primary) {
        Brush.linearGradient(listOf(GC.accent.copy(alpha = 0.9f), GC.accent2.copy(alpha = 0.9f)))
    } else {
        Brush.linearGradient(listOf(Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.08f)))
    }
    Box(
        modifier
            .graphicsLayer {
                scaleX = sc
                scaleY = sc
            }
            .clip(shape)
            .background(fill)
            .border(
                1.dp,
                Brush.linearGradient(listOf(Color.White.copy(alpha = 0.6f), Color.White.copy(alpha = 0.1f))),
                shape,
            )
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (primary) Color(0xFF05101F) else GC.textHi,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
        )
    }
}
