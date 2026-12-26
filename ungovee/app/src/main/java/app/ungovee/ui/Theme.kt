package app.ungovee.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val shapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

private val typography = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Medium),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Medium),
    )
}

@Composable
fun UngoveeTheme(colors: ColorScheme, content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = colors, shapes = shapes, typography = typography, content = content)

/** 0xRRGGBB to a Compose color. */
fun Int.toColor() = Color(this or (0xFF shl 24))

/** Blends a light's own color into the wallpaper palette, so the app stays calm next to vivid lights. */
@Composable
fun tinted(rgb: Int, amount: Float = 0.22f): Color =
    lerp(MaterialTheme.colorScheme.surfaceContainerHigh, rgb.toColor(), amount)

/** Black or white, whichever reads better on this color. */
fun Color.contrasting() = if (luminance() > 0.35f) Color(0xFF1C1B1F) else Color.White
