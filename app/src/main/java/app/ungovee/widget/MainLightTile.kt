package app.ungovee.widget

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.ungovee.MainActivity
import app.ungovee.R
import app.ungovee.control.ToggleService
import app.ungovee.ungovee

/** The Quick Settings tile that switches the main light. */
class MainLightTile : TileService() {
    override fun onStartListening() = render()

    /** Without this, a new tile can stay greyed out until the main light next changes. */
    override fun onTileAdded() = requestUpdate(this)

    override fun onClick() {
        val light = ungovee.store.main
        if (light == null || !ungovee.controller.hasPermission()) {
            openApp()
            return
        }
        startForegroundService(ToggleService.toggle(this, light.id))
        // Show the result at once. The app corrects the tile if the light turns out to be unreachable.
        render(on = !light.state.isOn)
    }

    private fun render(on: Boolean? = null) {
        val tile = qsTile ?: return
        val light = ungovee.store.main
        val isOn = on ?: (light?.state?.isOn == true)
        tile.label = light?.name ?: getString(R.string.tile_label)
        tile.subtitle = when {
            light == null -> getString(R.string.choose_light)
            isOn -> getString(R.string.on_percent, light.state.brightness)
            else -> getString(R.string.off)
        }
        tile.icon = Icon.createWithResource(this, if (isOn) R.drawable.ic_bulb else R.drawable.ic_bulb_outline)
        tile.state = if (isOn) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        fun requestUpdate(context: Context) =
            requestListeningState(context, ComponentName(context, MainLightTile::class.java))

        /** Android 13 and later can add the tile from inside the app. */
        fun canRequest() = Build.VERSION.SDK_INT >= 33

        fun request(context: Context) {
            if (Build.VERSION.SDK_INT < 33) return
            context.getSystemService(StatusBarManager::class.java)?.requestAddTileService(
                ComponentName(context, MainLightTile::class.java),
                context.getString(R.string.tile_label),
                Icon.createWithResource(context, R.drawable.ic_bulb),
                context.mainExecutor,
            ) { }
        }
    }
}
