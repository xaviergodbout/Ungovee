package app.ungovee.ble

import kotlin.math.roundToInt

/**
 * The plaintext Govee Bluetooth light protocol.
 *
 * Every frame is 20 bytes: a type byte, a command byte, up to 17 bytes of data, and an XOR checksum.
 * Layouts follow the MIT-licensed govee-ble-local project and the community write-ups listed in README.md.
 */
object Protocol {
    const val FRAME_SIZE = 20

    const val WRITE = 0x33
    const val READ = 0xAA

    const val CMD_POWER = 0x01
    const val CMD_BRIGHTNESS = 0x04
    const val CMD_MODE = 0x05
    const val CMD_SEGMENTS = 0xA5

    private const val SUB_LEGACY = 0x02
    private const val SUB_LEGACY_RGBIC = 0x0B
    private const val SUB_BULB = 0x0D
    private const val SUB_RGBIC = 0x15

    fun frame(vararg bytes: Int): ByteArray {
        require(bytes.size < FRAME_SIZE) { "Too many bytes for one frame" }
        val out = ByteArray(FRAME_SIZE)
        bytes.forEachIndexed { i, b -> out[i] = b.toByte() }
        out[FRAME_SIZE - 1] = checksum(out)
        return out
    }

    fun checksum(frame: ByteArray): Byte {
        var x = 0
        for (i in 0 until FRAME_SIZE - 1) x = x xor frame[i].toInt()
        return x.toByte()
    }

    fun isValid(frame: ByteArray) = frame.size == FRAME_SIZE && frame.last() == checksum(frame)

    fun power(on: Boolean) = frame(WRITE, CMD_POWER, if (on) 1 else 0)

    fun brightness(percent: Int, range: IntRange) =
        frame(WRITE, CMD_BRIGHTNESS, percentToRaw(percent, range))

    fun readPower() = frame(READ, CMD_POWER)
    fun readBrightness() = frame(READ, CMD_BRIGHTNESS)
    fun readMode() = frame(READ, CMD_MODE, 1)
    fun readSegments() = frame(READ, CMD_SEGMENTS, 1)

    /** The frame that sets the whole light to [rgb], or null when [mode] has no color. */
    fun color(rgb: Int, mode: ColorMode, segments: Int): ByteArray? {
        val c = rgb.channels()
        return when (mode) {
            ColorMode.RGBIC -> frame(WRITE, CMD_MODE, SUB_RGBIC, 1, *c, 0, 0, 0, 0, 0, *mask(segments))
            ColorMode.HEXA -> frame(WRITE, CMD_MODE, SUB_RGBIC, 1, *c, 0, 0, *mask(segments))
            ColorMode.BULB, ColorMode.BULB_WHITE -> frame(WRITE, CMD_MODE, SUB_BULB, *c)
            ColorMode.LEGACY -> frame(WRITE, CMD_MODE, SUB_LEGACY, *c)
            ColorMode.LEGACY_RGBIC -> frame(WRITE, CMD_MODE, SUB_LEGACY_RGBIC, *c, *mask(segments))
            ColorMode.KELVIN_ONLY, ColorMode.NONE, ColorMode.AUTO -> null
        }
    }

    /** The frame that sets the whole light to a white of [kelvin], or null when [mode] has none. */
    fun temperature(kelvin: Int, mode: ColorMode, segments: Int): ByteArray? {
        val k = intArrayOf(kelvin shr 8 and 0xFF, kelvin and 0xFF)
        val tint = Kelvin.toRgb(kelvin).channels()
        val white = intArrayOf(0xFF, 0xFF, 0xFF)
        return when (mode) {
            ColorMode.RGBIC -> frame(WRITE, CMD_MODE, SUB_RGBIC, 1, *white, *k, *tint, *mask(segments))
            ColorMode.HEXA -> frame(WRITE, CMD_MODE, SUB_RGBIC, 1, *tint, *k, *mask(segments))
            ColorMode.BULB -> frame(WRITE, CMD_MODE, SUB_BULB, *tint, *k, *tint)
            ColorMode.BULB_WHITE -> frame(WRITE, CMD_MODE, SUB_BULB, *white, *k, *tint)
            ColorMode.LEGACY -> frame(WRITE, CMD_MODE, SUB_LEGACY, *white, 1, *tint)
            ColorMode.LEGACY_RGBIC -> frame(WRITE, CMD_MODE, SUB_LEGACY_RGBIC, *tint, *mask(segments))
            ColorMode.KELVIN_ONLY -> frame(WRITE, CMD_MODE, SUB_RGBIC, 4, *k)
            ColorMode.NONE, ColorMode.AUTO -> null
        }
    }

    /** Selects every segment: at least two bytes, and never more than the frame has room for. */
    private fun mask(segments: Int): IntArray {
        val count = if (segments <= 0) 15 else segments.coerceAtMost(56)
        val size = maxOf(2, (count + 7) / 8)
        return IntArray(size) { i ->
            val bits = (count - i * 8).coerceIn(0, 8)
            (1 shl bits) - 1
        }
    }

    /** Some models take a percentage, others a raw level such as 20..254. */
    fun percentToRaw(percent: Int, range: IntRange): Int {
        val p = percent.coerceIn(1, 100)
        if (range.first == 1 && range.last == 100) return p
        val step = (range.last - range.first) / 99f
        return (range.first + (p - 1) * step).roundToInt().coerceIn(range.first, range.last)
    }

    fun rawToPercent(raw: Int, range: IntRange): Int {
        if (range.first == 1 && range.last == 100) return raw.coerceIn(1, 100)
        val step = (range.last - range.first) / 99f
        return (1 + (raw.coerceIn(range.first, range.last) - range.first) / step).roundToInt().coerceIn(1, 100)
    }

    /** What a mode report says about the current color. */
    sealed interface Look {
        data class Color(val rgb: Int) : Look
        data class White(val kelvin: Int) : Look
    }

    /** Reads an `AA 05` report. Null means it does not say, for example while a scene is running. */
    fun parseMode(frame: ByteArray): Look? {
        fun at(i: Int) = frame[i].toInt() and 0xFF
        fun rgbAt(i: Int) = (at(i) shl 16) or (at(i + 1) shl 8) or at(i + 2)
        fun kelvinAt(i: Int) = ((at(i) shl 8) or at(i + 1)).takeIf { it in 1000..10000 }
        return when (at(2)) {
            SUB_BULB -> kelvinAt(6)?.let { Look.White(it) } ?: rgbAt(3).takeIf { it != 0 }?.let { Look.Color(it) }
            SUB_LEGACY ->
                if (at(6) == 1) Kelvin.fromRgb(rgbAt(7))?.let { Look.White(it) }
                else rgbAt(3).takeIf { it != 0 }?.let { Look.Color(it) }
            SUB_RGBIC -> kelvinAt(4)?.let { Look.White(it) }
            else -> null
        }
    }

    /** The dialect an `AA 05` report is written in, for the two that share model numbers. */
    fun reportedDialect(modeFrame: ByteArray): ColorMode? = when (modeFrame[2].toInt() and 0xFF) {
        SUB_BULB -> ColorMode.BULB
        SUB_LEGACY -> ColorMode.LEGACY
        else -> null
    }

    /** True when an `AA 05` report shows a plain color whose value has to be read from the segments. */
    fun isSegmentColor(modeFrame: ByteArray) =
        modeFrame[2].toInt() and 0xFF == SUB_RGBIC && parseMode(modeFrame) == null

    /** Color of the first segment in an `AA A5 01` report: group, brightness, then red, green, blue. */
    fun parseFirstSegment(frame: ByteArray): Int? {
        fun at(i: Int) = frame[i].toInt() and 0xFF
        return ((at(4) shl 16) or (at(5) shl 8) or at(6)).takeIf { at(2) == 1 && it != 0 }
    }

    private fun Int.channels() = intArrayOf(this shr 16 and 0xFF, this shr 8 and 0xFF, this and 0xFF)
}

/** How a model expects its color frames. */
enum class ColorMode {
    /** Not known yet: try the common ones and keep the first that the light accepts. */
    AUTO,
    RGBIC,
    BULB,
    BULB_WHITE,
    LEGACY,
    LEGACY_RGBIC,
    HEXA,
    KELVIN_ONLY,
    NONE,
}

object Kelvin {
    /** The color Govee pairs with each step of 100 K from 1000 K to 10000 K. */
    private val TINTS = intArrayOf(
        0xFF3300, 0xFF4500, 0xFF5200, 0xFF5D00, 0xFF6600, 0xFF6F00, 0xFF7600, 0xFF7C00, 0xFF8200,
        0xFF8700, 0xFF8D0B, 0xFF921D, 0xFF9829, 0xFF9D33, 0xFFA23C, 0xFFA645, 0xFFAA4D, 0xFFAE54,
        0xFFB25B, 0xFFB662, 0xFFB969, 0xFFBD6F, 0xFFC076, 0xFFC37C, 0xFFC682, 0xFFC987, 0xFFCB8D,
        0xFFCE92, 0xFFD097, 0xFFD39C, 0xFFD5A1, 0xFFD7A6, 0xFFD9AB, 0xFFDBAF, 0xFFDDB4, 0xFFDFB8,
        0xFFE1BC, 0xFFE2C0, 0xFFE4C4, 0xFFE5C8, 0xFFE7CC, 0xFFE8D0, 0xFFEAD3, 0xFFEBD7, 0xFFEDDA,
        0xFFEEDE, 0xFFEFE1, 0xFFF0E4, 0xFFF1E7, 0xFFF3EA, 0xFFF4ED, 0xFFF5F0, 0xFFF6F3, 0xFFF7F7,
        0xFFF8F8, 0xFFF9FB, 0xFFF9FD, 0xFEFAFF, 0xFCF8FF, 0xFAF7FF, 0xF7F5FF, 0xF5F4FF, 0xF3F3FF,
        0xF1F1FF, 0xEFF0FF, 0xEEEFFF, 0xECEEFF, 0xEAEDFF, 0xE9ECFF, 0xE7EAFF, 0xE5E9FF, 0xE4E9FF,
        0xE3E8FF, 0xE1E7FF, 0xE0E6FF, 0xDFE5FF, 0xDDE4FF, 0xDCE3FF, 0xDBE2FF, 0xDAE2FF, 0xD9E1FF,
        0xD8E0FF, 0xD7DFFF, 0xD6DFFF, 0xD5DEFF, 0xD4DDFF, 0xD3DDFF, 0xD2DCFF, 0xD1DCFF, 0xD0DBFF,
        0xCFDAFF
    )

    fun toRgb(kelvin: Int): Int =
        TINTS[((kelvin.coerceIn(1000, 10000) - 1000) / 100f).roundToInt()]

    fun fromRgb(rgb: Int): Int? = TINTS.indexOf(rgb).takeIf { it >= 0 }?.let { 1000 + it * 100 }

    fun snap(kelvin: Int) = (kelvin / 100f).roundToInt() * 100
}
