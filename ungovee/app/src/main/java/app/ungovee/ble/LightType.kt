package app.ungovee.ble

/** What kind of light a model is. Only decides which icon and name the app shows. */
enum class LightType {
    BULB, STRIP, BARS, TV_BACKLIGHT, FLOOR_LAMP, TABLE_LAMP, CEILING, PANELS, STRING, CURTAIN, OUTDOOR, OTHER
}

/** The list in `res/raw/types.txt`. */
class LightTypes(lines: Sequence<String>) {
    private val types: Map<String, LightType> = lines
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .flatMap { line ->
            val type = LightType.valueOf(line.substringBefore(':'))
            line.substringAfter(':').trim().split(' ').map { it to type }
        }
        .toMap()

    fun of(model: String): LightType = types[model] ?: types[model.take(3) + "*"] ?: LightType.OTHER
}
