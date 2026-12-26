package app.ungovee.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ungovee.ble.ColorMode
import app.ungovee.ble.Kelvin
import app.ungovee.ble.ModelProfile
import app.ungovee.ble.Protocol.Look
import kotlin.math.roundToInt

interface LightActions {
    fun back()
    fun setPower(on: Boolean)
    fun setBrightness(percent: Int)
    fun setColor(rgb: Int)
    fun setTemperature(kelvin: Int)
    fun retry()
    fun makeMain()
    fun blink()
    fun rename(name: String)
    fun setColorMode(mode: ColorMode?)
    fun remove()
}

private enum class Sheet { RENAME, COLOR_MODE, REMOVE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LightScreen(item: LightItem, profile: ModelProfile, actions: LightActions) {
    val light = item.light
    val state = light.state
    var menu by remember { mutableStateOf(false) }
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(light.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(actions::back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(actions::makeMain) {
                        if (item.isMain) {
                            Icon(Icons.Rounded.Star, "This is the main light", tint = MaterialTheme.colorScheme.primary)
                        } else {
                            Icon(Icons.Rounded.StarBorder, "Make this the main light")
                        }
                    }
                    IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        fun pick(action: () -> Unit) {
                            menu = false
                            action()
                        }
                        DropdownMenuItem({ Text("Flash this light") }, { pick(actions::blink) })
                        DropdownMenuItem({ Text("Rename") }, { pick { sheet = Sheet.RENAME } })
                        DropdownMenuItem({ Text("Fix wrong colors") }, { pick { sheet = Sheet.COLOR_MODE } })
                        DropdownMenuItem({ Text("Remove") }, { pick { sheet = Sheet.REMOVE } })
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { inner ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val bars = inner.calculateTopPadding() + inner.calculateBottomPadding()
            val sizes = Sizes.fitting(maxHeight - bars, LocalDensity.current)
            // Scrolls only where even the smallest sizes do not fit, such as in landscape.
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(inner)
                    .padding(horizontal = 20.dp).padding(bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(sizes.gap),
            ) {
                PowerButton(state.isOn, state.rgb, sizes.power, actions::setPower)
                StatusLine(item, actions::retry)
                Section("Brightness", "${state.brightness}%") {
                    ThickSlider(
                        value = state.brightness.toFloat(), range = 1f..100f,
                        onChange = { actions.setBrightness(it.roundToInt()) },
                        label = "Brightness", valueText = "${state.brightness}%",
                        icon = Icons.Rounded.LightMode,
                    )
                }
                LookSection(state.look, profile, sizes, actions)
            }
        }
    }

    when (sheet) {
        Sheet.RENAME -> NameDialog("Rename light", light.name, "Save", { sheet = null }) {
            sheet = null
            actions.rename(it)
        }
        Sheet.COLOR_MODE -> ColorModeDialog(light.chosenColorMode, { sheet = null }) {
            sheet = null
            actions.setColorMode(it)
        }
        Sheet.REMOVE -> AlertDialog(
            onDismissRequest = { sheet = null },
            title = { Text("Remove ${light.name}?") },
            text = { Text("You can add it again at any time.") },
            confirmButton = { TextButton({ sheet = null; actions.remove() }) { Text("Remove") } },
            dismissButton = { TextButton({ sheet = null }) { Text("Cancel") } },
        )
        null -> Unit
    }
}

/** Sizes of the parts that can shrink, so that every control fits on the screen at once. */
private class Sizes(val power: Dp, val wheel: Dp, val gap: Dp) {
    companion object {
        private val POWER = 200.dp
        private val WHEEL = 252.dp

        fun fitting(height: Dp, density: Density): Sizes {
            val title = with(density) { 24.sp.toDp() }
            // Error message, brightness title and slider, White/Color tabs, preset colors, bottom margin.
            // Always leaves room for the error, so that the wheel does not move when one appears.
            val fixed = 60.dp + (title + 10.dp + 56.dp) + 48.dp + 48.dp + 16.dp
            fun room(gap: Dp) = height - fixed - gap * 5
            val gap = if (room(20.dp) >= POWER + WHEEL) 20.dp else 16.dp
            val scale = (room(gap) / (POWER + WHEEL)).coerceIn(0.6f, 1f)
            return Sizes(POWER * scale, WHEEL * scale, gap)
        }
    }
}

/** @param size height of the button with its glow */
@Composable
private fun PowerButton(on: Boolean, rgb: Int, size: Dp, onPower: (Boolean) -> Unit) {
    val color by animateColorAsState(
        if (on) rgb.toColor() else MaterialTheme.colorScheme.surfaceContainerHighest,
    )
    val glow by animateColorAsState(if (on) rgb.toColor().copy(alpha = 0.45f) else Color.Transparent)
    // Round when off, a soft square when on.
    val corner by animateDpAsState(size * (if (on) 0.22f else 0.33f))
    Box(
        Modifier.fillMaxWidth().height(size).drawBehind {
            val radius = size.toPx() * 0.62f
            drawCircle(Brush.radialGradient(listOf(glow, Color.Transparent), center, radius), radius)
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(size * 0.66f).clip(RoundedCornerShape(corner)).background(color)
                .semantics {
                    contentDescription = "Power"
                    stateDescription = if (on) "On" else "Off"
                }
                .clickable(role = Role.Switch) { onPower(!on) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.PowerSettingsNew, null, Modifier.size(size * 0.28f),
                tint = if (on) color.contrasting() else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatusLine(item: LightItem, onRetry: () -> Unit) {
    if (item.error == null) {
        Text(
            item.status, style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(item.error, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onRetry) { Text("Try again", color = MaterialTheme.colorScheme.onErrorContainer) }
        }
    }
}

@Composable
private fun Section(title: String, value: String?, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 4.dp).padding(bottom = 10.dp)) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (value != null) {
                Text(
                    value, style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        content()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LookSection(look: Look, profile: ModelProfile, sizes: Sizes, actions: LightActions) {
    if (!profile.hasColor && !profile.hasTemperature) return
    // Which tab is open. It follows the light until the user picks one.
    var tab by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val showColor = when {
        !profile.hasColor -> false
        !profile.hasTemperature -> true
        else -> tab ?: (look is Look.Color)
    }
    if (profile.hasColor && profile.hasTemperature) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("White" to false, "Color" to true).forEachIndexed { i, (label, value) ->
                SegmentedButton(
                    showColor == value, { tab = value }, SegmentedButtonDefaults.itemShape(i, 2),
                ) { Text(label) }
            }
        }
    }
    AnimatedContent(showColor) { color ->
        if (color) ColorPanel((look as? Look.Color)?.rgb, sizes, actions::setColor)
        else WhitePanel((look as? Look.White)?.kelvin, profile.kelvin, actions::setTemperature)
    }
}

@Composable
private fun WhitePanel(kelvin: Int?, range: IntRange, onPick: (Int) -> Unit) {
    val stops = remember(range) {
        (0..8).map { Kelvin.toRgb(range.first + (range.last - range.first) * it / 8).toColor() }
    }
    val shown = (kelvin ?: 4000).coerceIn(range)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Section("Temperature", kelvin?.let { "$it K" }) {
            ThickSlider(
                value = shown.toFloat(), range = range.first.toFloat()..range.last.toFloat(),
                onChange = { onPick(Kelvin.snap(it.roundToInt())) },
                label = "Color temperature", valueText = "$shown kelvin",
                track = Brush.horizontalGradient(stops),
            )
        }
        Swatches(
            WHITES.filter { it.second in range }.map { (name, k) -> Triple(name, Kelvin.toRgb(k), k) },
            selected = kelvin, onPick = onPick,
        )
    }
}

@Composable
private fun ColorPanel(rgb: Int?, sizes: Sizes, onPick: (Int) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(sizes.gap)) {
        ColorWheel(rgb ?: 0xFFFFFF, onPick, Modifier.widthIn(max = sizes.wheel).fillMaxWidth().aspectRatio(1f))
        Swatches(COLORS.map { (name, c) -> Triple(name, c, c) }, selected = rgb, onPick = onPick)
    }
}

/** @param options name, color to show, value to report */
@Composable
private fun Swatches(options: List<Triple<String, Int, Int>>, selected: Int?, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        options.forEach { (name, rgb, value) ->
            val ring = if (selected == value) MaterialTheme.colorScheme.primary else Color.Transparent
            Box(
                Modifier.weight(1f, fill = false).widthIn(max = 48.dp).aspectRatio(1f).clip(CircleShape)
                    .selectable(selected == value, role = Role.RadioButton) { onPick(value) }
                    .semantics { contentDescription = name }
                    .border(3.dp, ring, CircleShape).padding(6.dp)
                    .background(rgb.toColor(), CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            )
        }
    }
}

private val WHITES = listOf(
    "Candle" to 2000, "Warm" to 2700, "Soft" to 3500, "Neutral" to 4500, "Cool" to 5500, "Daylight" to 6500,
)

private val COLORS = listOf(
    "Red" to 0xFF0000, "Orange" to 0xFF6A00, "Green" to 0x00FF3C, "Cyan" to 0x00E5FF,
    "Blue" to 0x0032FF, "Purple" to 0x9000FF, "Pink" to 0xFF2D9B,
)

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true,
            )
        },
        confirmButton = { TextButton({ onDone(name.trim()) }, enabled = name.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ColorModeDialog(current: ColorMode?, onDismiss: () -> Unit, onPick: (ColorMode?) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Fix wrong colors") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Govee models use different color commands. If on and off work but colors do not, try these " +
                        "one at a time.",
                    Modifier.padding(bottom = 12.dp),
                )
                COLOR_MODES.forEach { (label, mode) ->
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                            .selectable(current == mode, role = Role.RadioButton) { onPick(mode) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(current == mode, null)
                        Text(label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
    )
}

private val COLOR_MODES = listOf(
    "Automatic" to null,
    "Multicolor strips and lamps" to ColorMode.RGBIC,
    "Bulbs and single-color strips" to ColorMode.BULB,
    "Older lights" to ColorMode.LEGACY,
    "Older multicolor strips" to ColorMode.LEGACY_RGBIC,
    "Glide panels" to ColorMode.HEXA,
)
