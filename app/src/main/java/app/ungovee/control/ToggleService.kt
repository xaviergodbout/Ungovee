package app.ungovee.control

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import app.ungovee.R
import app.ungovee.ungovee
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Switches lights for the widgets and the tile.
 *
 * Connecting over Bluetooth takes a few seconds. A foreground service keeps Android from ending the app
 * halfway. It stops by itself, usually before its notification would appear.
 */
class ToggleService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        val controller = ungovee.controller
        when (intent?.action) {
            ACTION_TOGGLE -> intent.getStringExtra(EXTRA_LIGHT)?.let(controller::toggle)
            ACTION_TOGGLE_ALL -> controller.setAll(on = ungovee.store.lights.value.none { it.state.isOn })
        }
        scope.launch {
            controller.awaitIdle()
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    /** Android 14 and later limit this kind of service to about three minutes, far more than it needs. */
    override fun onTimeout(startId: Int) = stopSelf()

    private fun goForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_bulb)
            .setContentTitle(getString(R.string.switching))
            .build()
        val type =
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        startForeground(1, notification, type)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_TOGGLE = "app.ungovee.TOGGLE"
        const val ACTION_TOGGLE_ALL = "app.ungovee.TOGGLE_ALL"
        const val EXTRA_LIGHT = "light"
        private const val CHANNEL = "switching"

        fun toggle(context: Context, lightId: String): Intent =
            Intent(context, ToggleService::class.java).setAction(ACTION_TOGGLE).putExtra(EXTRA_LIGHT, lightId)
    }
}
