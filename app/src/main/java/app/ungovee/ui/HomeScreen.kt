package app.ungovee.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ungovee.control.Reach
import app.ungovee.data.Light
import kotlin.math.roundToInt

/** Whether the app can use Bluetooth right now. */
enum class BluetoothAccess { READY, NO_PERMISSION, OFF }

/** A light together with what the screens need to know about reaching it. */
data class LightItem(val light: Light, val reach: Reach, val error: String?, val isMain: Boolean) {
    val status: String
        get() = when {
            error != null -> error
            reach == Reach.CONNECTING -> "Connecting…"
            light.state.isOn -> "On, ${light.state.brightness}%"
            else -> "Off"
        }
}

interface HomeActions {
    fun open(id: String)
    fun setPower(id: String, on: Boolean)
    fun setBrightness(id: String, percent: Int)
    fun setAll(on: Boolean)
    fun addLight()
    fun openQuickAccess()
    fun fixBluetooth()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(lights: List<LightItem>, access: BluetoothAccess, actions: HomeActions) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Lights") },
                actions = {
                    IconButton(onClick = actions::openQuickAccess) {
                        Icon(Icons.Outlined.Widgets, "Widgets and quick toggle")
                    }
                },
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = {
            if (lights.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = actions::addLight,
                    icon = { Icon(Icons.Rounded.Add, null) },
                    text = { Text("Add light") },
                )
            }
        },
    ) { inner ->
        LazyColumn(
            Modifier.fillMaxSize().padding(top = inner.calculateTopPadding()),
            contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, inner.calculateBottomPadding() + 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (access != BluetoothAccess.READY) item("bluetooth") { BluetoothCard(access, actions::fixBluetooth) }
            if (lights.isEmpty()) {
                item("empty") { EmptyHome(actions::addLight) }
            } else {
                if (lights.size > 1) item("all") { AllLightsCard(lights, actions::setAll) }
                items(lights, key = { it.light.id }) { LightCard(it, actions, Modifier.animateItem()) }
            }
        }
    }
}

@Composable
fun BluetoothCard(access: BluetoothAccess, onFix: () -> Unit) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Bluetooth, null)
                Text(
                    if (access == BluetoothAccess.OFF) "Bluetooth is off" else "Allow nearby devices",
                    Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleMedium,
                )
            }
            Text(
                if (access == BluetoothAccess.OFF) "Turn it on to control your lights."
                else "Android asks for this before an app can use Bluetooth. Ungovee uses it only to find and " +
                    "control your lights, and it has no internet access.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onFix) { Text(if (access == BluetoothAccess.OFF) "Turn on" else "Allow") }
        }
    }
}

@Composable
private fun EmptyHome(onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(128.dp).clip(MaterialTheme.shapes.extraLarge)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Lightbulb, null, Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Spacer(Modifier.height(28.dp))
        Text("Add your first light", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Plug in your Govee light and keep your phone close to it.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        Button(onAdd, contentPadding = PaddingValues(horizontal = 28.dp, vertical = 16.dp)) { Text("Find lights") }
    }
}

@Composable
private fun AllLightsCard(lights: List<LightItem>, onSetAll: (Boolean) -> Unit) {
    val on = lights.count { it.light.state.isOn }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.fillMaxWidth().padding(20.dp, 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("All lights", style = MaterialTheme.typography.titleLarge)
                Text(
                    when (on) {
                        0 -> "All off"
                        lights.size -> "All on"
                        else -> "$on of ${lights.size} on"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Switch(on > 0, onSetAll, Modifier.semantics { contentDescription = "All lights" })
        }
    }
}

@Composable
private fun LightCard(item: LightItem, actions: HomeActions, modifier: Modifier = Modifier) {
    val light = item.light
    val on = light.state.isOn
    val background by animateColorAsState(
        if (on) tinted(light.state.rgb) else MaterialTheme.colorScheme.surfaceContainer,
    )
    Card(
        onClick = { actions.open(light.id) },
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(background),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LightBadge(light)
                Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            light.name, Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (item.isMain) {
                            Icon(
                                Icons.Rounded.Star, "Main light", Modifier.padding(start = 6.dp).size(16.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    Text(
                        item.status, style = MaterialTheme.typography.bodyMedium,
                        color = if (item.error != null) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    on, { actions.setPower(light.id, it) },
                    Modifier.semantics { contentDescription = light.name },
                )
            }
            AnimatedVisibility(on) {
                ThickSlider(
                    value = light.state.brightness.toFloat(), range = 1f..100f,
                    onChange = { actions.setBrightness(light.id, it.roundToInt()) },
                    label = "${light.name} brightness", valueText = "${light.state.brightness}%",
                    modifier = Modifier.padding(top = 16.dp),
                    icon = Icons.Rounded.LightMode, fill = light.state.rgb.toColor(), height = 48.dp,
                )
            }
        }
    }
}

/** A bulb in the light's current color. */
@Composable
fun LightBadge(light: Light) {
    val on = light.state.isOn
    val color by animateColorAsState(
        if (on) light.state.rgb.toColor() else MaterialTheme.colorScheme.surfaceContainerHighest,
    )
    Box(Modifier.size(48.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
        Icon(
            if (on) Icons.Rounded.Lightbulb else Icons.Outlined.Lightbulb, null,
            tint = if (on) color.contrasting() else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
