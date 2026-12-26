package app.ungovee.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.ungovee.data.Light

/** Where the user sets up the tile and the widgets. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAccessScreen(
    lights: List<Light>,
    mainId: String?,
    canAddTile: Boolean,
    onBack: () -> Unit,
    onMain: (String) -> Unit,
    onAddTile: () -> Unit,
    onAddSingleWidget: (String) -> Unit,
    onAddListWidget: () -> Unit,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            LargeTopAppBar(
                title = { Text("Quick access") },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
    ) { inner ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                16.dp, inner.calculateTopPadding() + 4.dp, 16.dp, inner.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Panel("Quick Settings tile", "Swipe down from the top of the screen to switch your main light.") {
                    if (lights.isEmpty()) Muted("Add a light first.")
                    LightChoices(lights, mainId, onMain)
                    if (canAddTile) {
                        FilledTonalButton(onAddTile) { Text("Add tile") }
                    } else {
                        Muted("To add the tile, open Quick Settings, tap edit, and drag Main light into place.")
                    }
                }
            }
            item {
                Panel("One-light widget", "A single switch for one light.") {
                    if (choosing) LightChoices(lights, null) { choosing = false; onAddSingleWidget(it) }
                    else FilledTonalButton({ choosing = true }, enabled = lights.isNotEmpty()) { Text("Add widget") }
                }
            }
            item {
                Panel("All-lights widget", "Every light with its own switch, and one switch for all of them.") {
                    FilledTonalButton(onAddListWidget, enabled = lights.isNotEmpty()) { Text("Add widget") }
                }
            }
        }
    }
}

@Composable
private fun Muted(text: String) = Text(
    text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun Panel(title: String, text: String, content: @Composable () -> Unit) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Muted(text)
            content()
        }
    }
}

@Composable
fun LightChoices(lights: List<Light>, selected: String?, onPick: (String) -> Unit) {
    Column {
        lights.forEach { light ->
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                    .selectable(light.id == selected, role = Role.RadioButton) { onPick(light.id) }
                    .padding(vertical = 14.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(light.id == selected, null)
                Text(light.name, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** Shown when a one-light widget is added or reconfigured from the home screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetSetupScreen(lights: List<Light>, selected: String?, onPick: (String) -> Unit, onOpenApp: () -> Unit) {
    Scaffold(topBar = { LargeTopAppBar(title = { Text("Choose a light") }) }) { inner ->
        LazyColumn(
            contentPadding = PaddingValues(
                16.dp, inner.calculateTopPadding() + 4.dp, 16.dp, inner.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (lights.isEmpty()) {
                item {
                    Panel("No lights yet", "Add a light in the app first, then add the widget again.") {
                        FilledTonalButton(onOpenApp) { Text("Open app") }
                    }
                }
            }
            items(lights, key = { it.id }) { light ->
                Card(
                    { onPick(light.id) }, shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        if (light.id == selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainer,
                    ),
                ) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        LightBadge(light)
                        Text(light.name, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}
