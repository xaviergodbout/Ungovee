package app.ungovee.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A tall slider that is easy to hit with a thumb.
 *
 * @param track a gradient for the whole track; without one, the part up to the value is filled with [fill]
 */
@Composable
fun ThickSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    label: String,
    valueText: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    fill: Color = MaterialTheme.colorScheme.primary,
    track: Brush? = null,
    height: Dp = 56.dp,
) {
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    val handle = if (track != null) Color.White else fill.contrasting()
    val change by rememberUpdatedState(onChange)
    val span = range.endInclusive - range.start
    val fraction = ((value - range.start) / span).coerceIn(0f, 1f)

    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(MaterialTheme.shapes.medium)
            .semantics {
                contentDescription = label
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                setProgress { change(it.coerceIn(range.start, range.endInclusive)); true }
            }
            .pointerInput(range) {
                val inset = HANDLE_INSET.toPx()
                fun report(x: Float) {
                    val f = ((x - inset) / (size.width - 2 * inset)).coerceIn(0f, 1f)
                    change(range.start + f * span)
                }
                detectTapGestures { report(it.x) }
            }
            .pointerInput(range) {
                val inset = HANDLE_INSET.toPx()
                // Only horizontal drags, so that the page can still be scrolled from here.
                detectHorizontalDragGestures { pointer, _ ->
                    pointer.consume()
                    val f = ((pointer.position.x - inset) / (size.width - 2 * inset)).coerceIn(0f, 1f)
                    change(range.start + f * span)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.matchParentSize()) {
            val inset = HANDLE_INSET.toPx()
            val x = inset + fraction * (size.width - 2 * inset)
            if (track != null) {
                drawRect(track)
            } else {
                drawRect(base)
                drawRoundRect(fill, size = Size(x + inset, size.height), cornerRadius = CornerRadius(20.dp.toPx()))
            }
            val w = 4.dp.toPx()
            val h = size.height * 0.45f
            if (track != null) {
                // A dark edge keeps the handle visible on the pale end of a gradient.
                drawRoundRect(
                    Color.Black.copy(alpha = 0.35f), Offset(x - w, size.height / 2 - h / 2 - w / 2),
                    Size(w * 2, h + w), CornerRadius(w),
                )
            }
            drawRoundRect(
                handle, Offset(x - w / 2, size.height / 2 - h / 2), Size(w, h), CornerRadius(w / 2),
            )
        }
        if (icon != null && fraction > 0.14f) {
            Icon(icon, null, Modifier.padding(start = 16.dp).size(24.dp), tint = handle)
        }
    }
}

private val HANDLE_INSET = 14.dp

/** Hue around the circle, saturation from the center outwards. Brightness has its own slider. */
@Composable
fun ColorWheel(rgb: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val change by rememberUpdatedState(onChange)
    val hueRing = remember { (0..12).map { Color.hsv((it * 30f) % 360f, 1f, 1f) } }
    val shown = Hsv.of(rgb)
    // Keep the exact spot under the finger: the light reports a rounded color back.
    var spot by remember { mutableStateOf(shown.hue to shown.saturation) }
    if (Hsv.toRgb(spot.first, spot.second) != rgb) spot = shown.hue to shown.saturation

    Canvas(
        modifier
            .semantics {
                contentDescription = "Color wheel"
                stateDescription = "Hue ${shown.hue.roundToInt()}°, saturation ${(shown.saturation * 100).roundToInt()}%"
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val radius = min(size.width, size.height) / 2f
                    fun report(p: Offset) {
                        val dx = p.x - size.width / 2f
                        val dy = p.y - size.height / 2f
                        val hue = ((atan2(dy, dx) * 180 / PI).toFloat() + 360f) % 360f
                        spot = hue to (hypot(dx, dy) / radius).coerceIn(0f, 1f)
                        change(Hsv.toRgb(spot.first, spot.second))
                    }
                    val down = awaitFirstDown()
                    if (hypot(down.position.x - size.width / 2f, down.position.y - size.height / 2f) > radius) {
                        return@awaitEachGesture
                    }
                    down.consume()
                    report(down.position)
                    drag(down.id) {
                        it.consume()
                        report(it.position)
                    }
                }
            }
    ) {
        val radius = min(size.width, size.height) / 2f
        drawCircle(Brush.sweepGradient(hueRing, center), radius)
        drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), center, radius), radius)
        val angle = spot.first * PI.toFloat() / 180f
        val reach = spot.second * (radius - 18.dp.toPx())
        val at = center + Offset(cos(angle) * reach, sin(angle) * reach)
        drawCircle(Color.Black.copy(alpha = 0.25f), 19.dp.toPx(), at)
        drawCircle(rgb.toColor(), 16.dp.toPx(), at)
        drawCircle(Color.White, 16.dp.toPx(), at, style = Stroke(4.dp.toPx()))
    }
}

class Hsv(val hue: Float, val saturation: Float) {
    companion object {
        fun of(rgb: Int): Hsv {
            val r = (rgb shr 16 and 0xFF) / 255f
            val g = (rgb shr 8 and 0xFF) / 255f
            val b = (rgb and 0xFF) / 255f
            val max = maxOf(r, g, b)
            val d = max - minOf(r, g, b)
            val hue = when {
                d == 0f -> 0f
                max == r -> 60 * (((g - b) / d + 6) % 6)
                max == g -> 60 * ((b - r) / d + 2)
                else -> 60 * ((r - g) / d + 4)
            }
            return Hsv(hue, if (max == 0f) 0f else d / max)
        }

        fun toRgb(hue: Float, saturation: Float): Int {
            fun channel(n: Int): Int {
                val k = (n + hue / 60f) % 6
                return ((1 - saturation * minOf(k, 4 - k, 1f).coerceAtLeast(0f)) * 255).roundToInt()
            }
            return (channel(5) shl 16) or (channel(3) shl 8) or channel(1)
        }
    }
}
