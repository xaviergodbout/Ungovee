package app.ungovee

import android.app.Application
import android.content.Context
import app.ungovee.ble.LightScanner
import app.ungovee.ble.LightTypes
import app.ungovee.ble.ModelTable
import app.ungovee.control.LightController
import app.ungovee.data.LightStore
import app.ungovee.widget.MainLightTile
import app.ungovee.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

class UngoveeApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val store by lazy { LightStore(this) }
    val scanner by lazy { LightScanner(this) }
    val controller by lazy { LightController(this, store, models, scanner, scope) }
    val models by lazy {
        resources.openRawResource(R.raw.models).bufferedReader().useLines { ModelTable(it) }
    }

    val types by lazy {
        resources.openRawResource(R.raw.types).bufferedReader().useLines { LightTypes(it) }
    }

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        // Whatever changed a light, the widgets and the tile follow. Dragging a slider changes it many
        // times a second, so wait for a short pause.
        scope.launch {
            combine(store.lights, store.mainId) { lights, main -> lights to main }
                .debounce(150)
                .collect {
                    Widgets.updateAll(this@UngoveeApp)
                    MainLightTile.requestUpdate(this@UngoveeApp)
                }
        }
    }
}

val Context.ungovee: UngoveeApp get() = applicationContext as UngoveeApp
