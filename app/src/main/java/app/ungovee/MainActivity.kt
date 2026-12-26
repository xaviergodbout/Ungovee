package app.ungovee

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.ungovee.ble.ColorMode
import app.ungovee.ble.FoundLight
import app.ungovee.ble.Security
import app.ungovee.control.LightController
import app.ungovee.control.Reach
import app.ungovee.data.Light
import app.ungovee.ui.AddScreen
import app.ungovee.ui.BluetoothAccess
import app.ungovee.ui.HomeActions
import app.ungovee.ui.HomeScreen
import app.ungovee.ui.LightActions
import app.ungovee.ui.LightItem
import app.ungovee.ui.LightScreen
import app.ungovee.ui.NearbyLight
import app.ungovee.ui.QuickAccessScreen
import app.ungovee.ui.WallpaperTheme
import app.ungovee.widget.MainLightTile
import app.ungovee.widget.Widgets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private sealed interface Screen {
    data object Home : Screen
    data object Add : Screen
    data object QuickAccess : Screen
    data class Details(val id: String) : Screen
}

class MainActivity : ComponentActivity() {
    private val store get() = ungovee.store
    private val controller get() = ungovee.controller

    private val access = MutableStateFlow(BluetoothAccess.READY)
    private val found = mutableStateMapOf<String, FoundLight>()
    private var scanError by mutableStateOf<String?>(null)
    private var screen by mutableStateOf<Screen>(Screen.Home)

    private val askPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        checkAccess()
        if (access.value == BluetoothAccess.NO_PERMISSION && !shouldAskAgain()) {
            // Android stops showing the question after two refusals. Only its settings can help then.
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            )
        }
        // The widgets open the app until the permission is granted, so give them their real buttons now.
        Widgets.updateAll(this)
    }

    private val turnOnBluetooth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        checkAccess()
    }

    private val bluetoothChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = checkAccess()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        openFrom(intent)
        checkAccess()
        lifecycleScope.launch {
            // Listen only while the app is on screen.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                access.collectLatest { if (it == BluetoothAccess.READY) scan() }
            }
        }
        setContent { WallpaperTheme { Content() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    private fun openFrom(intent: Intent) {
        if (intent.action == TileService.ACTION_QS_TILE_PREFERENCES) screen = Screen.QuickAccess
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(bluetoothChanges, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        checkAccess()
    }

    override fun onStop() {
        unregisterReceiver(bluetoothChanges)
        super.onStop()
    }

    private fun checkAccess() {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        access.value = when {
            !controller.hasPermission() -> BluetoothAccess.NO_PERMISSION
            adapter?.isEnabled != true -> BluetoothAccess.OFF
            else -> BluetoothAccess.READY
        }
    }

    private fun shouldAskAgain() = LightController.PERMISSIONS.any(::shouldShowRequestPermissionRationale)

    @SuppressLint("MissingPermission")
    private fun fixBluetooth() = when (access.value) {
        BluetoothAccess.NO_PERMISSION -> askPermission.launch(LightController.PERMISSIONS)
        BluetoothAccess.OFF -> turnOnBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        BluetoothAccess.READY -> Unit
    }

    private suspend fun scan() {
        while (true) {
            try {
                scanError = null
                ungovee.scanner.lights().collect { light ->
                    found[light.address] = light
                    controller.onBroadcast(light.address, light.advertisement)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                scanError = "Android paused scanning. Trying again shortly."
            }
            // Android blocks apps that restart scans too often, so leave plenty of time.
            delay(10_000)
        }
    }

    private fun add(id: String, name: String) {
        val light = found[id] ?: return
        val ad = light.advertisement
        store.add(
            Light(
                id = id, name = name, model = ad.model, pact = ad.pact,
                security = when {
                    ad.pact == null -> null
                    ad.encrypted -> Security.AES_RC4
                    else -> Security.PLAIN
                },
            )
        )
        screen = Screen.Details(id)
    }

    @Composable
    private fun Content() {
        val lights by store.lights.collectAsState()
        val mainId by store.mainId.collectAsState()
        val reach by controller.reach.collectAsState()
        val errors by controller.errors.collectAsState()
        val access by access.collectAsState()
        val items = lights.map {
            LightItem(it, reach[it.id] ?: Reach.UNKNOWN, errors[it.id], isMain = it.id == mainId)
        }

        BackHandler(screen != Screen.Home) { screen = Screen.Home }
        AnimatedContent(screen) { current ->
            when (current) {
                Screen.Home -> HomeScreen(items, access, homeActions)
                Screen.Add -> AddScreen(
                    found = found.values.sortedBy { it.address }.map {
                        NearbyLight(
                            id = it.address, model = it.advertisement.model,
                            type = ungovee.types.of(it.advertisement.model), rssi = it.rssi,
                            added = lights.any { l -> l.id == it.address },
                            known = ungovee.models.knows(it.advertisement.model),
                        )
                    },
                    access = access, scanError = scanError,
                    onBack = { screen = Screen.Home }, onFixBluetooth = ::fixBluetooth, onAdd = ::add,
                )
                Screen.QuickAccess -> QuickAccessScreen(
                    lights = lights, mainId = mainId, canAddTile = MainLightTile.canRequest(),
                    onBack = { screen = Screen.Home }, onMain = store::setMain,
                    onAddTile = { MainLightTile.request(this@MainActivity) },
                    onAddSingleWidget = { explainIfRefused(Widgets.pinSingle(this@MainActivity, it)) },
                    onAddListWidget = { explainIfRefused(Widgets.pinAllLights(this@MainActivity)) },
                )
                is Screen.Details -> {
                    val item = items.firstOrNull { it.light.id == current.id }
                    if (item == null) {
                        LaunchedEffect(Unit) { screen = Screen.Home }
                    } else {
                        DisposableEffect(current.id) {
                            controller.hold(current.id, true)
                            controller.refresh(current.id)
                            onDispose { controller.hold(current.id, false) }
                        }
                        LightScreen(item, controller.profile(item.light), remember(current.id) { LightDetails(current.id) })
                    }
                }
            }
        }
    }

    private fun explainIfRefused(accepted: Boolean) {
        if (!accepted) {
            Toast.makeText(this, "Long-press your home screen to add the widget", Toast.LENGTH_LONG).show()
        }
    }

    private val homeActions = object : HomeActions {
        override fun open(id: String) { screen = Screen.Details(id) }
        override fun setPower(id: String, on: Boolean) = controller.setPower(id, on)
        override fun setBrightness(id: String, percent: Int) = controller.setBrightness(id, percent)
        override fun setAll(on: Boolean) = controller.setAll(on)
        override fun addLight() { screen = Screen.Add }
        override fun openQuickAccess() { screen = Screen.QuickAccess }
        override fun fixBluetooth() = this@MainActivity.fixBluetooth()
    }

    private inner class LightDetails(private val id: String) : LightActions {
        override fun back() { screen = Screen.Home }
        override fun setPower(on: Boolean) = controller.setPower(id, on)
        override fun setBrightness(percent: Int) = controller.setBrightness(id, percent)
        override fun setColor(rgb: Int) = controller.setColor(id, rgb)
        override fun setTemperature(kelvin: Int) = controller.setTemperature(id, kelvin)
        override fun retry() = controller.refresh(id)
        override fun makeMain() = store.setMain(id)
        override fun blink() = controller.blink(id)
        override fun rename(name: String) = store.update(id) { it.copy(name = name) }
        override fun setColorMode(mode: ColorMode?) =
            store.update(id) { it.copy(chosenColorMode = mode, learnedColorMode = null) }
        override fun remove() { screen = Screen.Home; controller.forget(id) }
    }
}
