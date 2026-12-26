package app.ungovee.ble

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Wraps the 20-byte frames of [Protocol] for one connection. */
interface FrameCipher {
    fun wrap(frame: ByteArray): ByteArray

    /** Null when the packet is not a readable frame. */
    fun unwrap(packet: ByteArray): ByteArray?
}

object PlainCipher : FrameCipher {
    override fun wrap(frame: ByteArray) = frame
    override fun unwrap(packet: ByteArray) = packet.takeIf(Protocol::isValid)
}

/**
 * First encrypted generation: AES-ECB over bytes 0..15 and RC4, restarted for every frame, over the last four.
 * The starting key is a constant that every Govee light and app shares, not a personal secret.
 */
class AesRc4Cipher(key: ByteArray) : FrameCipher {
    private val aesKey = SecretKeySpec(key, "AES")
    private val schedule = IntArray(256) { it }.also { s ->
        var j = 0
        for (i in 0..255) {
            j = (j + s[i] + (key[i % key.size].toInt() and 0xFF)) and 0xFF
            val t = s[i]; s[i] = s[j]; s[j] = t
        }
    }

    private fun aes(mode: Int, block: ByteArray) =
        Cipher.getInstance("AES/ECB/NoPadding").run { init(mode, aesKey); doFinal(block) }

    private fun rc4(data: ByteArray): ByteArray {
        val s = schedule.copyOf()
        var i = 0
        var j = 0
        return ByteArray(data.size) { n ->
            i = (i + 1) and 0xFF
            j = (j + s[i]) and 0xFF
            val t = s[i]; s[i] = s[j]; s[j] = t
            (data[n].toInt() xor s[(s[i] + s[j]) and 0xFF]).toByte()
        }
    }

    override fun wrap(frame: ByteArray) =
        aes(Cipher.ENCRYPT_MODE, frame.copyOf(16)) + rc4(frame.copyOfRange(16, frame.size))

    override fun unwrap(packet: ByteArray): ByteArray? {
        if (packet.size != Protocol.FRAME_SIZE) return null
        val plain = aes(Cipher.DECRYPT_MODE, packet.copyOf(16)) + rc4(packet.copyOfRange(16, packet.size))
        return plain.takeIf(Protocol::isValid)
    }

    companion object {
        private const val HANDSHAKE = 0xE7

        fun shared() = AesRc4Cipher("MakingLifeSmarte".toByteArray(Charsets.US_ASCII))

        /** Step 1 asks the light for a session key, step 2 confirms it. */
        fun handshake(step: Int, random: SecureRandom = SecureRandom()): ByteArray {
            val fill = ByteArray(17).also(random::nextBytes)
            return Protocol.frame(HANDSHAKE, step, *IntArray(17) { fill[it].toInt() and 0xFF })
        }

        fun isReply(frame: ByteArray, step: Int) =
            frame[0].toInt() and 0xFF == HANDSHAKE && frame[1].toInt() == step

        fun sessionKey(reply: ByteArray): ByteArray = reply.copyOfRange(2, 18)
    }
}

/** Second encrypted generation: AES-GCM with a counter in front of every packet. */
class AesGcmCipher private constructor(
    private val key: SecretKeySpec,
    private val sendIv: ByteArray,
    private val receiveIv: ByteArray,
) : FrameCipher {
    private var counter = 0

    @Synchronized
    override fun wrap(frame: ByteArray): ByteArray {
        val count = (++counter).bigEndian()
        return count + gcm(Cipher.ENCRYPT_MODE, key, sendIv + count, count, frame)
    }

    override fun unwrap(packet: ByteArray): ByteArray? {
        if (packet.size <= 4 + TAG_BYTES) return null
        val count = packet.copyOf(4)
        return runCatching {
            gcm(Cipher.DECRYPT_MODE, key, receiveIv + count, count, packet.copyOfRange(4, packet.size))
        }.getOrNull()?.takeIf(Protocol::isValid)
    }

    /** Our half of the handshake, waiting for the light's reply. */
    class Handshake(random: SecureRandom = SecureRandom()) {
        private val iv = ByteArray(12).also(random::nextBytes)
        private val sendIv = ByteArray(8).also(random::nextBytes)

        val request: ByteArray
            get() {
                val header = REQUEST + iv + byteArrayOf(TAG_BYTES.toByte())
                return header + gcm(Cipher.ENCRYPT_MODE, HANDSHAKE_KEY, iv, header, sendIv)
            }

        fun isReply(packet: ByteArray) =
            packet.size > 15 + TAG_BYTES && packet.copyOf(3).contentEquals(REPLY)

        fun finish(reply: ByteArray): AesGcmCipher {
            val plain = gcm(
                Cipher.DECRYPT_MODE, HANDSHAKE_KEY,
                iv = reply.copyOfRange(3, 15), aad = reply.copyOf(15),
                input = reply.copyOfRange(15, reply.size),
            )
            val identity = plain.copyOfRange(8, plain.size).copyOf(16)
            val deviceKey = Cipher.getInstance("AES/ECB/NoPadding")
                .run { init(Cipher.ENCRYPT_MODE, DEVICE_KEY); doFinal(identity) }
            return AesGcmCipher(SecretKeySpec(deviceKey, "AES"), sendIv, plain.copyOf(8))
        }
    }

    companion object {
        private const val TAG_BYTES = 16
        private val REQUEST = byteArrayOf(0xE7.toByte(), 0x11, 0x01)
        private val REPLY = byteArrayOf(0xE7.toByte(), 0x11, 0x00)

        // Constants shared by every Govee light and app, published by the projects credited in README.md.
        private val HANDSHAKE_KEY = SecretKeySpec("fc03783c7c42cb83e202a1643648aff6".hex(), "AES")
        private val DEVICE_KEY = SecretKeySpec("ae028b630bae6ecc4bff1b249e22f955".hex(), "AES")

        private fun gcm(mode: Int, key: SecretKeySpec, iv: ByteArray, aad: ByteArray, input: ByteArray) =
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(mode, key, GCMParameterSpec(TAG_BYTES * 8, iv))
                updateAAD(aad)
                doFinal(input)
            }

        private fun Int.bigEndian() =
            byteArrayOf((this ushr 24).toByte(), (this ushr 16).toByte(), (this ushr 8).toByte(), toByte())

        private fun String.hex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
