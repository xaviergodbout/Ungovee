package app.ungovee.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Lights, the quick-toggle choice, and which light each home screen widget controls. */
class LightStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("ungovee", Context.MODE_PRIVATE)

    private val _lights = MutableStateFlow(
        prefs.getString(LIGHTS, null)?.let { json -> runCatching { Light.listFromJson(json) }.getOrNull() }.orEmpty()
    )
    val lights: StateFlow<List<Light>> = _lights.asStateFlow()

    private val _mainId = MutableStateFlow(prefs.getString(MAIN, null))

    /** The light behind the Quick Settings tile. */
    val mainId: StateFlow<String?> = _mainId.asStateFlow()

    val main: Light? get() = _mainId.value?.let(::get)

    operator fun get(id: String): Light? = _lights.value.firstOrNull { it.id == id }

    @Synchronized
    private fun save(lights: List<Light>) {
        if (lights == _lights.value) return
        _lights.value = lights
        prefs.edit { putString(LIGHTS, Light.listToJson(lights)) }
    }

    @Synchronized
    fun add(light: Light) {
        save(_lights.value.filter { it.id != light.id } + light)
        if (main == null) setMain(light.id)
    }

    @Synchronized
    fun update(id: String, change: (Light) -> Light) = save(_lights.value.map { if (it.id == id) change(it) else it })

    @Synchronized
    fun remove(id: String) {
        save(_lights.value.filter { it.id != id })
        if (_mainId.value == id) setMain(_lights.value.firstOrNull()?.id)
    }

    @Synchronized
    fun setMain(id: String?) {
        _mainId.value = id
        prefs.edit { putString(MAIN, id) }
    }

    fun widgetLight(widgetId: Int): String? = prefs.getString(WIDGET + widgetId, null)

    fun setWidgetLight(widgetId: Int, lightId: String?) =
        prefs.edit { if (lightId == null) remove(WIDGET + widgetId) else putString(WIDGET + widgetId, lightId) }

    private companion object {
        const val LIGHTS = "lights"
        const val MAIN = "main"
        const val WIDGET = "widget_"
    }
}
