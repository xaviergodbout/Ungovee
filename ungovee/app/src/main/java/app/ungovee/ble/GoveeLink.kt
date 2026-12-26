package app.ungovee.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

/** How a light protects its commands. */
enum class Security { PLAIN, AES_RC4, AES_GCM }

/** An open connection to one light. Callers must not run two operations at the same time. */
@SuppressLint("MissingPermission") // LightController checks the permission before it opens a link.
class GoveeLink private constructor(private val context: Context, private val device: BluetoothDevice) {

    private lateinit var gatt: BluetoothGatt
    private lateinit var writer: BluetoothGattCharacteristic
    private var cipher: FrameCipher = PlainCipher

    private val connected = CompletableDeferred<Unit>()
    private val gattLock = Mutex()

    @Volatile private var pending: CompletableDeferred<Int>? = null
    @Volatile private var readValue: ByteArray = ByteArray(0)
    @Volatile var isOpen = false
        private set

    /** How this light talks, or null when it answered nothing that would tell. */
    var security: Security? = null
        private set

    private val packets = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                isOpen = true
                connected.complete(Unit)
            } else {
                isOpen = false
                val error = IOException("The light disconnected (status $status)")
                connected.completeExceptionally(error)
                pending?.completeExceptionally(error)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = finish(status)
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) = finish(status)
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = finish(status)
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            finish(status)

        override fun onCharacteristicRead(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int,
        ) {
            readValue = value
            finish(status)
        }

        @Deprecated("Android 12 calls this one")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT >= 33) return
            @Suppress("DEPRECATION")
            readValue = c.value ?: ByteArray(0)
            finish(status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            packets.tryEmit(value)
        }

        @Deprecated("Android 12 calls this one")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= 33) return
            @Suppress("DEPRECATION")
            c.value?.let { packets.tryEmit(it.copyOf()) }
        }
    }

    private fun finish(status: Int) {
        pending?.complete(status)
    }

    /** Runs one GATT request and waits for its callback. Android allows only one at a time. */
    private suspend fun request(what: String, timeoutMs: Long = 4_000, start: () -> Boolean): Int = gattLock.withLock {
        if (!isOpen) throw IOException("The light is not connected")
        val done = CompletableDeferred<Int>()
        pending = done
        try {
            // The stack can be briefly busy after the previous callback.
            var tries = 0
            while (!start()) {
                if (++tries == 5) throw IOException("Bluetooth refused to $what")
                delay(40)
            }
            withTimeoutOrNull(timeoutMs) { done.await() } ?: throw IOException("Timed out: $what")
        } finally {
            pending = null
        }
    }

    private suspend fun open(timeoutMs: Long, hint: Security?) {
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw IOException("Bluetooth is not available")
        withTimeoutOrNull(timeoutMs) { connected.await() } ?: throw IOException("The light did not answer")
        request("look up services", 8_000) { gatt.discoverServices() }

        val all = gatt.services.flatMap { it.characteristics }
        val control = all.firstOrNull { it.uuid == WRITE_UUID }
        writer = control
            ?: all.firstOrNull { it.uuid == UART_UUID }
            ?: throw UnsupportedLightException()
        val notifier = if (control != null) all.firstOrNull { it.uuid == NOTIFY_UUID } else writer
        val version = if (control != null) all.firstOrNull { it.uuid == VERSION_UUID } else null

        val usesGcm = version != null && isGcm(version)
        if (usesGcm) request("negotiate the packet size") { gatt.requestMtu(247) }
        if (notifier != null) subscribe(notifier)

        when {
            usesGcm -> startGcm()
            notifier == null -> Unit
            hint == Security.AES_RC4 -> tryAesRc4()
            hint == Security.PLAIN -> security = Security.PLAIN
            ask(Protocol.readPower(), 900) != null -> security = Security.PLAIN
            // A light that ignores a plain read probably wants the encrypted channel.
            else -> tryAesRc4()
        }
    }

    private suspend fun isGcm(version: BluetoothGattCharacteristic): Boolean {
        val status = request("read the protocol version") { gatt.readCharacteristic(version) }
        return status == BluetoothGatt.GATT_SUCCESS && readValue.size > 1 && readValue[1].toInt() == 2
    }

    private suspend fun subscribe(c: BluetoothGattCharacteristic) {
        gatt.setCharacteristicNotification(c, true)
        val config = c.getDescriptor(CLIENT_CONFIG_UUID) ?: return
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        request("listen for replies") {
            if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeDescriptor(config, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                config.value = value
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(config)
            }
        }
    }

    private suspend fun tryAesRc4(): Boolean {
        val shared = AesRc4Cipher.shared()
        var key: ByteArray? = null
        for (step in 1..2) {
            val reply = exchange(shared.wrap(AesRc4Cipher.handshake(step)), 2_000) { packet ->
                shared.unwrap(packet)?.takeIf { AesRc4Cipher.isReply(it, step) }
            } ?: return false
            if (step == 1) key = AesRc4Cipher.sessionKey(reply)
        }
        cipher = AesRc4Cipher(key!!)
        security = Security.AES_RC4
        return true
    }

    private suspend fun startGcm() {
        val handshake = AesGcmCipher.Handshake()
        val reply = exchange(handshake.request, 5_000) { it.takeIf(handshake::isReply) }
            ?: throw IOException("The light did not finish the secure handshake")
        cipher = handshake.finish(reply)
        security = Security.AES_GCM
    }

    private suspend fun write(packet: ByteArray) {
        val type =
            if (writer.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            }
        val status = request("send a command") {
            if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeCharacteristic(writer, packet, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    writer.writeType = type
                    writer.value = packet
                    gatt.writeCharacteristic(writer)
                }
            }
        }
        if (status != BluetoothGatt.GATT_SUCCESS) throw IOException("The light refused a command ($status)")
    }

    /** Sends [packet] and returns the first incoming packet that [match] turns into a value. */
    private suspend fun <T : Any> exchange(packet: ByteArray, timeoutMs: Long, match: (ByteArray) -> T?): T? =
        coroutineScope {
            // Start listening before writing, because a reply can arrive before the write returns.
            val reply = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(timeoutMs) {
                    var found: T? = null
                    packets.first { match(it).also { value -> found = value } != null }
                    found
                }
            }
            write(packet)
            reply.await()
        }

    /** Sends a read request and returns the matching report, or null if the light stays silent. */
    suspend fun ask(frame: ByteArray, timeoutMs: Long = 700): ByteArray? =
        exchange(cipher.wrap(frame), timeoutMs) { packet ->
            cipher.unwrap(packet)?.takeIf { it[0] == frame[0] && it[1] == frame[1] }
        }

    enum class Ack { ACCEPTED, REJECTED, SILENT }

    /** Sends a command. Many lights confirm it with `33 <command> 00`; older ones say nothing. */
    suspend fun command(frame: ByteArray, waitMs: Long): Ack {
        if (waitMs <= 0) {
            write(cipher.wrap(frame))
            return Ack.SILENT
        }
        val reply = ask(frame, waitMs) ?: return Ack.SILENT
        return if (reply[2].toInt() == 0) Ack.ACCEPTED else Ack.REJECTED
    }

    fun close() {
        isOpen = false
        if (::gatt.isInitialized) {
            gatt.disconnect()
            gatt.close()
        }
    }

    companion object {
        private val WRITE_UUID = UUID.fromString("00010203-0405-0607-0809-0a0b0c0d2b11")
        private val NOTIFY_UUID = UUID.fromString("00010203-0405-0607-0809-0a0b0c0d2b10")
        private val VERSION_UUID = UUID.fromString("00010203-0405-0607-0809-0a0b0c0d2b12")

        /** The H6104 generation talks over a plain serial characteristic instead. */
        private val UART_UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        private val CLIENT_CONFIG_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /** @param hint the security this light used last time, or null when unknown */
        suspend fun open(context: Context, device: BluetoothDevice, timeoutMs: Long, hint: Security?): GoveeLink {
            val link = GoveeLink(context, device)
            try {
                link.open(timeoutMs, hint)
                return link
            } catch (e: Throwable) {
                link.close()
                throw e
            }
        }
    }
}

class UnsupportedLightException : IOException("This device has no Govee light controls over Bluetooth")
