package app.ungovee.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.ungovee.R
import app.ungovee.ble.LightType

/** A light the scan found. */
data class NearbyLight(
    val id: String, val model: String, val type: LightType, val rssi: Int, val added: Boolean, val known: Boolean,
)

private val LightType.icon: Int
    get() = when (this) {
        LightType.BULB -> R.drawable.ic_type_bulb
        LightType.STRIP -> R.drawable.ic_type_strip
        LightType.BARS -> R.drawable.ic_type_bars
        LightType.TV_BACKLIGHT -> R.drawable.ic_type_tv
        LightType.FLOOR_LAMP -> R.drawable.ic_type_floor
        LightType.TABLE_LAMP -> R.drawable.ic_type_table
        LightType.CEILING -> R.drawable.ic_type_ceiling
        LightType.PANELS -> R.drawable.ic_type_panels
        LightType.STRING -> R.drawable.ic_type_string
        LightType.CURTAIN -> R.drawable.ic_type_curtain
        LightType.OUTDOOR -> R.drawable.ic_type_outdoor
        LightType.OTHER -> R.drawable.ic_type_other
    }

private val LightType.label: String
    get() = when (this) {
        LightType.BULB -> "Bulb"
        LightType.STRIP -> "LED strip"
        LightType.BARS -> "Light bars"
        LightType.TV_BACKLIGHT -> "TV backlight"
        LightType.FLOOR_LAMP -> "Floor lamp"
        LightType.TABLE_LAMP -> "Table lamp"
        LightType.CEILING -> "Ceiling light"
        LightType.PANELS -> "Wall panels"
        LightType.STRING -> "String lights"
        LightType.CURTAIN -> "Curtain lights"
        LightType.OUTDOOR -> "Outdoor light"
        LightType.OTHER -> "Light"
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddScreen(
    found: List<NearbyLight>,
    access: BluetoothAccess,
    scanError: String?,
    onBack: () -> Unit,
    onFixBluetooth: () -> Unit,
    onAdd: (id: String, name: String) -> Unit,
) {
    var naming by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        topBar = {
            LargeTopAppBar(
                title = { Text("Add a light") },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
    ) { inner ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                16.dp, inner.calculateTopPadding() + 4.dp, 16.dp, inner.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (access != BluetoothAccess.READY) {
                item { BluetoothCard(access, onFixBluetooth) }
                return@LazyColumn
            }
            item {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (scanError == null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text(
                        scanError ?: if (found.isEmpty()) "Looking for lights nearby…" else "Still looking…",
                        Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(found, key = { it.id }) { light ->
                FoundCard(light, Modifier.animateItem()) { naming = light.id }
            }
            item {
                Text(
                    "A light shows up only when no other phone or app is connected to it. If yours is missing, " +
                        "close the Govee app on every phone nearby and bring this phone closer.",
                    Modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    found.firstOrNull { it.id == naming }?.let { light ->
        NameDialog("Name this light", "Govee ${light.model}", "Add", { naming = null }) {
            naming = null
            onAdd(light.id, it)
        }
    }
}

@Composable
private fun FoundCard(light: NearbyLight, modifier: Modifier, onAdd: () -> Unit) {
    Card(
        onClick = onAdd, modifier = modifier, enabled = !light.added, shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.fillMaxWidth().padding(20.dp, 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(light.type.icon), null, Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text("Govee ${light.model}", style = MaterialTheme.typography.titleMedium)
                Text(
                    // The end of the address is also in the name that the Govee app shows.
                    listOfNotNull(
                        light.type.label,
                        when {
                            light.rssi > -60 -> "Very close"
                            light.rssi > -78 -> "Nearby"
                            else -> "Weak signal"
                        },
                        light.id.takeLast(5),
                        "Untested model".takeIf { !light.known },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (light.added) Icon(Icons.Rounded.Check, "Already added") else Icon(Icons.Rounded.Add, "Add")
        }
    }
}
