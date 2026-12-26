package app.ungovee.data

import app.ungovee.ble.ColorMode
import app.ungovee.ble.Kelvin
import app.ungovee.ble.ModelProfile
import app.ungovee.ble.Protocol
import app.ungovee.ble.Security
import org.json.JSONArray
import org.json.JSONObject

data class LightState(
    val isOn: Boolean = false,
    val brightness: Int = 100,
    val look: Protocol.Look = Protocol.Look.White(4000),
) {
    /** The color to paint in the app, as 0xRRGGBB. */
    val rgb: Int
        get() = when (look) {
            is Protocol.Look.Color -> look.rgb
            is Protocol.Look.White -> Kelvin.toRgb(look.kelvin)
        }
}

/** A light the user added. */
data class Light(
    /** Bluetooth address. */
    val id: String,
    val name: String,
    val model: String,
    val pact: String?,
    val state: LightState = LightState(),
    /** Chosen by the user in the light's settings. Wins over everything else. */
    val chosenColorMode: ColorMode? = null,
    /** Learned from the light itself: by trying, or from the dialect of its own reports. */
    val learnedColorMode: ColorMode? = null,
    /** True once an unlisted light reported a level above 100. */
    val rawBrightness: Boolean = false,
    val security: Security? = null,
) {
    fun resolve(base: ModelProfile): ModelProfile {
        // Some models were sold with either of these dialects, so the light's own answer beats the table.
        val twoDialects = setOf(ColorMode.BULB, ColorMode.LEGACY)
        val corrected = learnedColorMode?.takeIf { it in twoDialects && base.colorMode in twoDialects }
        val mode = chosenColorMode
            ?: corrected
            ?: base.colorMode.takeIf { it != ColorMode.AUTO }
            ?: learnedColorMode
        return base.copy(
            colorMode = mode ?: ColorMode.AUTO,
            brightness = if (rawBrightness || corrected == ColorMode.LEGACY) ModelProfile.RAW else base.brightness,
            hasColor = if (chosenColorMode != null) chosenColorMode != ColorMode.KELVIN_ONLY else base.hasColor,
            hasTemperature = chosenColorMode != null || base.hasTemperature,
        )
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("model", model)
        .putOpt("pact", pact)
        .put("on", state.isOn)
        .put("brightness", state.brightness)
        .put(if (state.look is Protocol.Look.White) "kelvin" else "rgb", when (val look = state.look) {
            is Protocol.Look.White -> look.kelvin
            is Protocol.Look.Color -> look.rgb
        })
        .putOpt("chosenColorMode", chosenColorMode?.name)
        .putOpt("learnedColorMode", learnedColorMode?.name)
        .put("rawBrightness", rawBrightness)
        .putOpt("security", security?.name)

    companion object {
        fun fromJson(o: JSONObject) = Light(
            id = o.getString("id"),
            name = o.getString("name"),
            model = o.getString("model"),
            pact = o.text("pact"),
            state = LightState(
                isOn = o.optBoolean("on"),
                brightness = o.optInt("brightness", 100),
                look = if (o.has("rgb")) Protocol.Look.Color(o.getInt("rgb"))
                else Protocol.Look.White(o.optInt("kelvin", 4000)),
            ),
            chosenColorMode = o.enum<ColorMode>("chosenColorMode"),
            learnedColorMode = o.enum<ColorMode>("learnedColorMode"),
            rawBrightness = o.optBoolean("rawBrightness"),
            security = o.enum<Security>("security"),
        )

        fun listFromJson(json: String): List<Light> =
            JSONArray(json).let { a -> List(a.length()) { fromJson(a.getJSONObject(it)) } }

        fun listToJson(lights: List<Light>): String = JSONArray(lights.map { it.toJson() }).toString()

        private fun JSONObject.text(key: String) = if (has(key)) getString(key) else null

        private inline fun <reified T : Enum<T>> JSONObject.enum(key: String): T? =
            text(key)?.let { name -> enumValues<T>().firstOrNull { it.name == name } }
    }
}
