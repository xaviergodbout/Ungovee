package app.ungovee.ble

/** What the app knows about one Govee model. */
data class ModelProfile(
    val model: String,
    val colorMode: ColorMode,
    val brightness: IntRange,
    val kelvin: IntRange,
    val segments: Int,
    val hasColor: Boolean,
    val hasTemperature: Boolean,
) {
    companion object {
        val PERCENT = 1..100
        val RAW = 20..254

        fun unknown(model: String) =
            ModelProfile(model, ColorMode.AUTO, PERCENT, 2000..9000, 15, hasColor = true, hasTemperature = true)
    }
}

/** The table in `res/raw/models.csv`. */
class ModelTable(csv: Sequence<String>) {
    private class Row(val profile: ModelProfile, val pact: String)

    private val rows: Map<String, Row> = csv
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line ->
            val c = line.trim().split(',')
            Row(
                ModelProfile(
                    model = c[0],
                    colorMode = ColorMode.valueOf(c[1]),
                    brightness = c[2].toInt()..c[3].toInt(),
                    kelvin = c[4].toInt()..c[5].toInt(),
                    segments = c[6].toInt(),
                    hasColor = c[7] == "1",
                    hasTemperature = c[8] == "1",
                ),
                pact = c[9],
            )
        }
        .associateBy { it.profile.model }

    val size get() = rows.size

    fun knows(model: String) = model in rows

    /**
     * [pact] is the protocol revision the light broadcasts, such as "2.1". A few bulbs and strips were
     * sold in two generations under one model number, and the older one speaks the legacy dialect.
     */
    fun profile(model: String, pact: String?): ModelProfile {
        val row = rows[model] ?: return ModelProfile.unknown(model)
        val olderGeneration = row.pact != "*" && pact != null && isOlder(pact, row.pact)
        return if (olderGeneration && row.profile.colorMode == ColorMode.BULB) {
            row.profile.copy(colorMode = ColorMode.LEGACY, brightness = ModelProfile.RAW)
        } else {
            row.profile
        }
    }

    private fun isOlder(pact: String, than: String): Boolean {
        val (type, code) = pact.split('.').map(String::toInt)
        val (firstType, firstCode) = than.split('.').map(String::toInt)
        return type < firstType || (type == firstType && code < firstCode)
    }
}
