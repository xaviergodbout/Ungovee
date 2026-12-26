package app.ungovee

import app.ungovee.ble.Advertisement
import app.ungovee.ble.AesGcmCipher
import app.ungovee.ble.AesRc4Cipher
import app.ungovee.ble.ColorMode
import app.ungovee.ble.Kelvin
import app.ungovee.ble.LightType
import app.ungovee.ble.LightTypes
import app.ungovee.ble.ModelProfile
import app.ungovee.ble.ModelTable
import app.ungovee.ble.Protocol
import app.ungovee.ble.Protocol.Look
import app.ungovee.ble.Security
import app.ungovee.control.Change
import app.ungovee.data.Light
import app.ungovee.data.LightState
import app.ungovee.ui.Hsv
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
private fun String.bytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

class ProtocolTest {
    // The power, color and keep-alive frames below were published from captures of the official app.
    @Test fun power() {
        assertEquals("3301010000000000000000000000000000000033", Protocol.power(true).hex())
        assertEquals("3301000000000000000000000000000000000032", Protocol.power(false).hex())
        assertEquals("aa010000000000000000000000000000000000ab", Protocol.readPower().hex())
    }

    @Test fun colorDialects() {
        fun color(mode: ColorMode, segments: Int = 15) = Protocol.color(0xFF8000, mode, segments)!!.hex().dropLast(2)
        assertEquals("33051501ff80000000000000ff7f0000000000", color(ColorMode.RGBIC))
        assertEquals("33050dff800000000000000000000000000000", color(ColorMode.BULB))
        assertEquals("330502ff800000000000000000000000000000", color(ColorMode.LEGACY))
        assertEquals("33051501ff80000000ffff0f00000000000000", color(ColorMode.HEXA, 20))
        assertNull(Protocol.color(0xFF8000, ColorMode.KELVIN_ONLY, 0))
    }

    @Test fun temperatureDialects() {
        fun white(mode: ColorMode, segments: Int = 15) = Protocol.temperature(2700, mode, segments)!!.hex().dropLast(2)
        // 2700 K is 0x0A8C and its tint is FFAE54.
        assertEquals("33051501ffffff0a8cffae54ff7f0000000000", white(ColorMode.RGBIC))
        assertEquals("33050dffae540a8cffae540000000000000000", white(ColorMode.BULB))
        assertEquals("330502ffffff01ffae54000000000000000000", white(ColorMode.LEGACY))
        assertEquals("330515040a8c00000000000000000000000000", white(ColorMode.KELVIN_ONLY))
    }

    @Test fun everyModelMakesValidFrames() {
        table.lines.forEach { model ->
            val p = table.models.profile(model, null)
            for (frame in listOf(
                Protocol.color(0x123456, p.colorMode, p.segments),
                Protocol.temperature(p.kelvin.first, p.colorMode, p.segments),
                Protocol.brightness(100, p.brightness),
            )) if (frame != null) assertTrue(model, Protocol.isValid(frame))
        }
        assertTrue(table.models.size > 350)
    }

    @Test fun brightnessScales() {
        assertEquals(50, Protocol.percentToRaw(50, 1..100))
        assertEquals(20, Protocol.percentToRaw(1, 20..254))
        assertEquals(254, Protocol.percentToRaw(100, 20..254))
        for (p in 1..100) assertEquals(p, Protocol.rawToPercent(Protocol.percentToRaw(p, 20..254), 20..254))
    }

    @Test fun modeReports() {
        assertEquals(Look.Color(0xFF0000), Protocol.parseMode(Protocol.frame(0xAA, 5, 0x0D, 0xFF, 0, 0)))
        assertEquals(Look.White(2700), Protocol.parseMode(Protocol.frame(0xAA, 5, 0x0D, 0xFF, 0xAE, 0x54, 0x0A, 0x8C)))
        assertEquals(Look.White(2700), Protocol.parseMode(Protocol.frame(0xAA, 5, 0x15, 1, 0x0A, 0x8C)))
        val segments = Protocol.frame(0xAA, 5, 0x15, 1)
        assertTrue(Protocol.isSegmentColor(segments))
        assertNull(Protocol.parseMode(Protocol.frame(0xAA, 5, 4, 9)))
        assertEquals(0x0A0B0C, Protocol.parseFirstSegment(Protocol.frame(0xAA, 0xA5, 1, 100, 10, 11, 12)))
    }

    @Test fun olderGenerationUsesLegacyFrames() {
        val old = table.models.profile("H6159", "1.1")
        assertEquals(ColorMode.LEGACY, old.colorMode)
        assertEquals(ModelProfile.RAW, old.brightness)
        assertEquals(ColorMode.BULB, table.models.profile("H6159", "2.1").colorMode)
        assertEquals(ColorMode.AUTO, table.models.profile("H9999", null).colorMode)
    }

    @Test fun stripH6181() {
        val new = table.models.profile("H6181", "10.1")
        assertEquals(ColorMode.BULB, new.colorMode)
        assertEquals(ModelProfile.PERCENT, new.brightness)
        assertEquals(new, table.models.profile("H6181", "10.2"))
        val old = table.models.profile("H6181", "1.1")
        assertEquals(ColorMode.LEGACY, old.colorMode)
        assertEquals(ModelProfile.RAW, old.brightness)
        // Without a revision in the broadcast, the light's own report settles it.
        val light = Light("AA:BB", "Strip", "H6181", null)
        val base = table.models.profile("H6181", null)
        assertEquals(new, light.resolve(base))
        assertEquals(old, light.copy(learnedColorMode = ColorMode.LEGACY).resolve(base))
    }

    // The expected frames are the official app's own, captured by the govee_btled project on an H6001.
    @Test fun bulbH6001() {
        val p = table.models.profile("H6001", null)
        assertEquals("33050200ff00", Protocol.color(0x00FF00, p.colorMode, 0)!!.hex().take(12))
        assertEquals("3304fe00000000000000000000000000000000c9", Protocol.brightness(100, p.brightness).hex())
        assertEquals("33041400000000000000000000000000000000" + "23", Protocol.brightness(1, p.brightness).hex())
        assertEquals("330502ffffff01", Protocol.temperature(4000, p.colorMode, 0)!!.hex().take(14))
        // Firmware 3 answers in the newer dialect but keeps the 20..254 brightness scale.
        val newer = Light("AA:BB", "Bulb", "H6001", null, learnedColorMode = ColorMode.BULB).resolve(p)
        assertEquals(ColorMode.BULB, newer.colorMode)
        assertEquals(ModelProfile.RAW, newer.brightness)
    }

    @Test fun bulbH6008() {
        val p = table.models.profile("H6008", "2.1")
        assertEquals(ColorMode.BULB, p.colorMode)
        assertEquals(ModelProfile.PERCENT, p.brightness)
        assertEquals(2700..6500, p.kelvin)
    }

    @Test fun lightTypes() {
        val file = listOf("src/main/res/raw/types.txt", "app/src/main/res/raw/types.txt").map(::File).first { it.exists() }
        val types = file.useLines { LightTypes(it) }
        assertEquals(LightType.STRIP, types.of("H6181"))
        assertEquals(LightType.BULB, types.of("H6008"))
        assertEquals(LightType.BULB, types.of("H6001"))
        // Listed by itself, so it does not fall under H61*.
        assertEquals(LightType.TV_BACKLIGHT, types.of("H6199"))
        assertEquals(LightType.OTHER, types.of("H9999"))
    }

    @Test fun reportsRevealTheDialect() {
        assertEquals(ColorMode.BULB, Protocol.reportedDialect(Protocol.frame(0xAA, 5, 0x0D, 255)))
        assertEquals(ColorMode.LEGACY, Protocol.reportedDialect(Protocol.frame(0xAA, 5, 2, 255)))
        assertNull(Protocol.reportedDialect(Protocol.frame(0xAA, 5, 4, 9)))
        // A multicolor model never switches dialect because of one odd report.
        val rgbic = table.models.profile("H6076", "2.1")
        val light = Light("AA:BB", "Lamp", "H6076", "2.1", learnedColorMode = ColorMode.LEGACY)
        assertEquals(rgbic, light.resolve(rgbic))
    }

    @Test fun ownedLightsAreFound() {
        for (name in listOf("ihoment_H6181_3F45", "Govee_H6181_3F45", "GBK_H6181_3F45", "H6181_3F45")) {
            assertEquals("H6181", Advertisement.parse(name, emptyMap())!!.model)
        }
        assertEquals("H6008", Advertisement.modelFromName("ihoment_H6008_ABC5"))
        assertEquals("H6001", Advertisement.modelFromName("Minger_H6001_1A2B"))
        assertNull(Advertisement.modelFromName("HELLO_1234"))
    }

    @Test fun advertisements() {
        val ad = Advertisement.parse("ihoment_H6159_1A2B", mapOf(0x8803 to "ec00020101".bytes()))!!
        assertEquals("H6159", ad.model)
        assertEquals("2.1", ad.pact)
        assertEquals(true, ad.isOn)
        assertFalse(ad.encrypted)
        assertTrue(Advertisement.parse("GVH60A65357", mapOf(0x8843 to "ec00010200".bytes()))!!.encrypted)
        assertEquals("H60A6", Advertisement.modelFromName("GVH60A65357"))
        assertEquals("H6188", Advertisement.modelFromName("GVH6188_1A2B"))
        assertEquals("H6188", Advertisement.modelFromName("GV61881A2B"))
        assertNull(Advertisement.parse("My headphones", emptyMap()))
        assertNull(Advertisement.parse("Govee_H6076_1234", emptyMap())!!.pact)
        assertFalse(Advertisement.looksLikeLight("H5075"))
    }

    @Test fun aesRc4RoundTrip() {
        val cipher = AesRc4Cipher.shared()
        val frame = Protocol.power(true)
        val packet = cipher.wrap(frame)
        assertEquals(20, packet.size)
        assertArrayEquals(frame, cipher.unwrap(packet))
        assertNull(AesRc4Cipher(ByteArray(16)).unwrap(packet))
        // Check both halves against the platform's own ciphers.
        val key = SecretKeySpec("MakingLifeSmarte".toByteArray(), "AES")
        val aes = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val rc4 = Cipher.getInstance("RC4").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.encoded, "RC4")) }
        assertArrayEquals(aes.doFinal(frame.copyOf(16)) + rc4.doFinal(frame.copyOfRange(16, 20)), packet)
    }

    /** Plays the light's side of the second-generation handshake. */
    @Test fun aesGcmHandshake() {
        val shared = SecretKeySpec("fc03783c7c42cb83e202a1643648aff6".bytes(), "AES")
        val deviceKeyKey = SecretKeySpec("ae028b630bae6ecc4bff1b249e22f955".bytes(), "AES")
        fun gcm(mode: Int, key: SecretKeySpec, iv: ByteArray, aad: ByteArray, data: ByteArray) =
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(mode, key, GCMParameterSpec(128, iv)); updateAAD(aad); doFinal(data)
            }

        val phone = AesGcmCipher.Handshake()
        val request = phone.request
        assertEquals("e71101", request.copyOf(3).hex())
        val phoneIv = gcm(
            Cipher.DECRYPT_MODE, shared, request.copyOfRange(3, 15), request.copyOf(16), request.copyOfRange(16, request.size),
        )
        val lightIv = ByteArray(8).also { SecureRandom().nextBytes(it) }
        val identity = "H1270".toByteArray() + ByteArray(6) { it.toByte() }
        val head = "e71100".bytes() + ByteArray(12) { 7 }
        val reply = head + gcm(Cipher.ENCRYPT_MODE, shared, head.copyOfRange(3, 15), head, lightIv + identity)
        assertTrue(phone.isReply(reply))
        val cipher = phone.finish(reply)

        val key = SecretKeySpec(
            Cipher.getInstance("AES/ECB/NoPadding").run {
                init(Cipher.ENCRYPT_MODE, deviceKeyKey); doFinal(identity.copyOf(16))
            }, "AES",
        )
        for (expected in 1..2) {
            val packet = cipher.wrap(Protocol.power(true))
            val count = packet.copyOf(4)
            assertEquals("0000000$expected", count.hex())
            assertArrayEquals(
                Protocol.power(true),
                gcm(Cipher.DECRYPT_MODE, key, phoneIv + count, count, packet.copyOfRange(4, packet.size)),
            )
        }
        val count = "00000001".bytes()
        val ack = Protocol.frame(0x33, 1, 0)
        assertArrayEquals(ack, cipher.unwrap(count + gcm(Cipher.ENCRYPT_MODE, key, lightIv + count, count, ack)))
        assertNull(cipher.unwrap(ByteArray(40)))
    }

    @Test fun savedLightsSurviveAReload() {
        val lights = listOf(
            Light("AA:BB", "Desk", "H6159", "2.1", LightState(true, 40, Look.Color(0x00FF3C)), security = Security.PLAIN),
            Light("CC:DD", "Lamp \"big\"", "H60A6", null, chosenColorMode = ColorMode.RGBIC, rawBrightness = true),
        )
        assertEquals(lights, Light.listFromJson(Light.listToJson(lights)))
    }

    @Test fun newerChangesReplaceOlderOnes() {
        val change = Change(power = true, brightness = 10).then(Change(brightness = 60)).then(Change(refresh = true))
        assertEquals(Change(power = true, brightness = 60, refresh = true), change)
        assertEquals(LightState(true, 60), change.applyTo(LightState()))
    }

    @Test fun colorsConvertBothWays() {
        for (rgb in listOf(0xFF0000, 0xFF6A00, 0x00FF3C, 0x00E5FF, 0x0032FF, 0x9000FF, 0xFF2D9B)) {
            val hsv = Hsv.of(rgb)
            val back = Hsv.toRgb(hsv.hue, hsv.saturation)
            for (shift in listOf(0, 8, 16)) {
                assertEquals((rgb shr shift and 0xFF).toDouble(), (back shr shift and 0xFF).toDouble(), 1.0)
            }
        }
        assertEquals(2700, Kelvin.fromRgb(Kelvin.toRgb(2700)))
        assertNotNull(Kelvin.toRgb(99999))
    }

    private object table {
        private val file = listOf("src/main/res/raw/models.csv", "app/src/main/res/raw/models.csv").map(::File).first { it.exists() }
        val models = file.useLines { ModelTable(it) }
        val lines = file.readLines().filter { !it.startsWith("#") }.map { it.substringBefore(',') }
    }
}
