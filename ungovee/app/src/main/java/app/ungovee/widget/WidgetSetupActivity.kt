package app.ungovee.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.ungovee.MainActivity
import app.ungovee.ui.WallpaperTheme
import app.ungovee.ui.WidgetSetupScreen
import app.ungovee.ungovee

/** Asks which light a one-light widget controls. */
class WidgetSetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // If the user backs out, the launcher drops the new widget.
        setResult(RESULT_CANCELED)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val store = ungovee.store
        setContent {
            WallpaperTheme {
                val lights by store.lights.collectAsState()
                WidgetSetupScreen(
                    lights, store.widgetLight(widgetId),
                    onPick = { id ->
                        store.setWidgetLight(widgetId, id)
                        Widgets.updateSingle(this, AppWidgetManager.getInstance(this), widgetId)
                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
                        finish()
                    },
                    onOpenApp = {
                        startActivity(Intent(this, MainActivity::class.java))
                        finish()
                    },
                )
            }
        }
    }
}
