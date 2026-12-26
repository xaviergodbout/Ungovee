package app.ungovee.control

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import app.ungovee.ble.Advertisement
import app.ungovee.ble.ColorMode
import app.ungovee.ble.GoveeLink
import app.ungovee.ble.GoveeLink.Ack
import app.ungovee.ble.LightScanner
import app.ungovee.ble.ModelProfile
import app.ungovee.ble.ModelTable
import app.ungovee.ble.Protocol
import app.ungovee.ble.Protocol.Look
import app.ungovee.ble.UnsupportedLightException
import app.ungovee.data.Light
import app.ungovee.data.LightState
import app.ungovee.data.LightStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** What the app currently knows about reaching a light. */
enum class Reach { UNKNOWN, NEARBY, CONNECTING, CONNECTED, FAILED }

/** A set of changes. A newer change replaces an older one of the same kind that was not sent yet. */
data class Change(
    val power: Boolean? = null,
    val brightness: Int? = null,
    val look: Look? = null,
    val refresh: Boolean = false,
    val blink: Boolean = false,
) {
    fun then(next: Change) = Change(
        power = next.power ?: power,
        brightness = next.brightness ?: brightness,
        look = next.look ?: look,
        refresh = refresh || next.refresh,
        blink = blink || next.blink,
    )

    fun applyTo(s: LightState) = LightState(power ?: s.isOn, brightness ?: s.brightness, look ?: s.look)
}

/**
 * The only thing that talks to lights. The app, the widgets and the tile all share one instance.
 *
 * Changes show up in [LightStore] at once and are sent in the background. If sending fails, the light goes
 * back to its last confirmed state.
 */
class LightController(
    private val context: Context,
    private val store: LightStore,
    private val models: ModelTable,
    private val scanner: LightScanner,
    private val scope: CoroutineScope,
) {
    private val sessions = ConcurrentHashMap<String, Session>()

    /** Phones support only a handful of connections, and opening many at once makes all of them slow. */
    private val connecting = Semaphore(2)

    private val _reach = MutableStateFlow<Map<String, Reach>>(emptyMap())
    val reach: StateFlow<Map<String, Reach>> = _reach.asStateFlow()

    private val _errors = MutableStateFlow<Map<String, String>>(emptyMap())
    val errors: StateFlow<Map<String, String>> = _errors.asStateFlow()

    fun profile(light: Light): ModelProfile = light.resolve(models.profile(light.model, light.pact))

    fun setPower(id: String, on: Boolean) = submit(id, Change(power = on))
    fun toggle(id: String) = store[id]?.let { setPower(id, !it.state.isOn) }

    // Changing how a light looks also switches it on, because the change would be invisible otherwise.
    fun setBrightness(id: String, percent: Int) =
        submit(id, Change(power = true, brightness = percent.coerceIn(1, 100)))

    fun setColor(id: String, rgb: Int) = submit(id, Change(power = true, look = Look.Color(rgb)))
    fun setTemperature(id: String, kelvin: Int) = submit(id, Change(power = true, look = Look.White(kelvin)))

    fun refresh(id: String) = submit(id, Change(refresh = true))

    /** Flashes the light so the user can tell which one it is. */
    fun blink(id: String) = submit(id, Change(blink = true))

    fun setAll(on: Boolean) = store.lights.value.forEach { setPower(it.id, on) }

    private fun submit(id: String, change: Change) {
        val light = store[id] ?: return
        session(id).submit(light.state, change)
    }

    private fun session(id: String) = sessions.getOrPut(id) { Session(id) }

    /** Keeps the connection open while the user has this light's screen open. */
    fun hold(id: String, held: Boolean) = session(id).hold(held)

    /** Waits until nothing is left to send. */
    suspend fun awaitIdle() = sessions.values.forEach { it.awaitIdle() }

    fun forget(id: String) {
        sessions.remove(id)?.close()
        store.remove(id)
        _reach.update { it - id }
        _errors.update { it - id }
    }

    /** Takes in what a light broadcasts while nobody is connected to it. */
    fun onBroadcast(address: String, ad: Advertisement) {
        val light = store[address] ?: return
        val session = sessions[address]
        if (session?.isBusy == true) return
        setReach(address, Reach.NEARBY)
        // A light can repeat its previous state for a moment after a command.
        val settled = session == null || SystemClock.elapsedRealtime() - session.lastActivity > 4_000
        if (settled) _errors.update { it - address }
        if (settled || light.pact != ad.pact) {
            store.update(address) {
                it.copy(
                    pact = ad.pact ?: it.pact,
                    state = if (settled && ad.isOn != null) it.state.copy(isOn = ad.isOn) else it.state,
                )
            }
        }
    }

    private fun setReach(id: String, reach: Reach) = _reach.update { it + (id to reach) }

    fun hasPermission() = PERMISSIONS.all {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    private inner class Session(private val id: String) {
        private var pending: Change? = null
        private var worker: Job? = null
        private var idler: Job? = null
        private var confirmed: LightState? = null
        private var held = false

        @Volatile private var link: GoveeLink? = null
        @Volatile var lastActivity = 0L
            private set

        /** Some lights never confirm a command. Waiting for each one would make the sliders lag. */
        private var silentCommands = 0

        val isBusy: Boolean @Synchronized get() = worker != null || link?.isOpen == true

        @Synchronized
        fun submit(before: LightState, change: Change) {
            if (confirmed == null) confirmed = before
            store.update(id) { it.copy(state = change.applyTo(it.state)) }
            _errors.update { it - id }
            pending = pending?.then(change) ?: change
            if (worker == null) worker = scope.launch { work() }
        }

        @Synchronized
        private fun take(): Change? {
            val next = pending
            pending = null
            if (next == null) {
                worker = null
                confirmed = null
                restartIdler()
            }
            return next
        }

        suspend fun awaitIdle() {
            val job = synchronized(this) { worker }
            job?.join()
        }

        @Synchronized
        fun hold(on: Boolean) {
            held = on
            if (worker == null) restartIdler()
        }

        @Synchronized
        fun close() {
            pending = null
            worker?.cancel()
            idler?.cancel()
            link?.close()
            link = null
        }

        /**
         * Lights drop a silent connection after about ten seconds, and stay invisible to other phones while
         * one is open. So poll while the light's screen is open, and hang up soon after it closes.
         */
        private fun restartIdler() {
            idler?.cancel()
            idler = scope.launch {
                val current = link ?: return@launch
                val closeAt = SystemClock.elapsedRealtime() + LINGER_MS
                while (current.isOpen && (held || SystemClock.elapsedRealtime() < closeAt)) {
                    delay(2_000)
                    // If this fails, the link is already closed and the next command reconnects.
                    // Not cancellable, so that a new command never overlaps a request that is still running.
                    val power = withContext(NonCancellable) {
                        runCatching { current.ask(Protocol.readPower()) }.getOrNull()
                    }
                    if (power != null) onPolled(power.isOn())
                }
                hangUp(current)
            }
        }

        /** Ignored once the user has asked for something newer. */
        @Synchronized
        private fun onPolled(on: Boolean) {
            if (worker == null) store.update(id) { it.copy(state = it.state.copy(isOn = on)) }
        }

        @Synchronized
        private fun hangUp(which: GoveeLink) {
            if (link !== which || worker != null) return
            which.close()
            link = null
            lastActivity = SystemClock.elapsedRealtime()
            setReach(id, Reach.NEARBY)
        }

        private suspend fun work() {
            try {
                idler?.cancel()
                idler?.join()
                while (true) {
                    val change = take() ?: return
                    send(change)
                    lastActivity = SystemClock.elapsedRealtime()
                    synchronized(this) { confirmed = confirmed?.let(change::applyTo) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        }

        @Synchronized
        private fun fail(e: Exception) {
            confirmed?.let { last -> store.update(id) { it.copy(state = last) } }
            pending = null
            worker = null
            confirmed = null
            link?.close()
            link = null
            lastActivity = SystemClock.elapsedRealtime()
            setReach(id, Reach.FAILED)
            _errors.update { it + (id to describe(e)) }
        }

        private suspend fun send(change: Change) {
            val reused = link?.isOpen == true
            try {
                deliver(connect(), change)
            } catch (e: IOException) {
                // A kept-open connection may have died unnoticed. That deserves one fresh try.
                if (!reused) throw e
                link?.close()
                link = null
                deliver(connect(), change)
            }
        }

        @SuppressLint("MissingPermission")
        private suspend fun connect(): GoveeLink {
            link?.takeIf { it.isOpen }?.let { return it }
            if (!hasPermission()) throw PermissionException()
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter == null || !adapter.isEnabled) throw BluetoothOffException()
            setReach(id, Reach.CONNECTING)
            val hint = store[id]?.security
            val opened = connecting.withPermit {
                try {
                    GoveeLink.open(context, adapter.getRemoteDevice(id), 6_000, hint)
                } catch (e: UnsupportedLightException) {
                    throw e
                } catch (e: IOException) {
                    // Android may need to hear the light before it can connect, so listen for it first.
                    val device = scanner.findOrNull(id) ?: throw OutOfRangeException()
                    GoveeLink.open(context, device, 10_000, null)
                }
            }
            link = opened
            silentCommands = 0
            store.update(id) { it.copy(security = opened.security ?: it.security) }
            setReach(id, Reach.CONNECTED)
            return opened
        }

        private suspend fun LightScanner.findOrNull(address: String) = try {
            find(address, 5_000)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

        private suspend fun command(link: GoveeLink, frame: ByteArray): Ack {
            val ack = link.command(frame, if (silentCommands >= 2) 0 else 400)
            if (ack == Ack.SILENT) {
                silentCommands++
                delay(40)
            } else {
                silentCommands = 0
            }
            return ack
        }

        private suspend fun deliver(link: GoveeLink, change: Change) {
            val light = store[id] ?: return
            val profile = profile(light)

            // Switch on first so the rest is visible, and switch off last.
            if (change.power == true) command(link, Protocol.power(true))
            change.look?.let { sendLook(link, it, profile) }
            change.brightness?.let { command(link, Protocol.brightness(it, profile.brightness)) }
            if (change.power == false) command(link, Protocol.power(false))

            if (change.blink) {
                val on = store[id]?.state?.isOn ?: true
                repeat(4) { i ->
                    command(link, Protocol.power(if (i % 2 == 0) !on else on))
                    delay(450)
                }
            }
            if (change.refresh) read(link)
        }

        private suspend fun sendLook(link: GoveeLink, look: Look, profile: ModelProfile) {
            fun frame(mode: ColorMode) = when (look) {
                is Look.Color -> Protocol.color(look.rgb, mode, profile.segments)
                is Look.White -> Protocol.temperature(look.kelvin, mode, profile.segments)
            }
            if (profile.colorMode != ColorMode.AUTO) {
                frame(profile.colorMode)?.let { command(link, it) }
                return
            }
            // A light ignores or refuses the dialects it does not speak, so trying them in turn is harmless.
            for (mode in listOf(ColorMode.RGBIC, ColorMode.BULB, ColorMode.LEGACY)) {
                val ack = link.command(frame(mode)!!, 400)
                if (ack == Ack.ACCEPTED) {
                    store.update(id) { it.copy(learnedColorMode = mode) }
                    return
                }
            }
        }

        private suspend fun read(link: GoveeLink) {
            val power = link.ask(Protocol.readPower())?.isOn()
            val level = link.ask(Protocol.readBrightness())?.let { it[2].toInt() and 0xFF }
            val mode = link.ask(Protocol.readMode())
            mode?.let(Protocol::reportedDialect)?.let { dialect ->
                store.update(id) { it.copy(learnedColorMode = dialect) }
            }
            // Resolve after learning, because the dialect also decides the brightness scale.
            val profile = profile(store[id] ?: return)
            val look = when {
                mode == null -> null
                Protocol.isSegmentColor(mode) ->
                    link.ask(Protocol.readSegments())?.let(Protocol::parseFirstSegment)?.let { Look.Color(it) }
                else -> Protocol.parseMode(mode)
            }
            val raw = level != null && level > 100 && profile.brightness == ModelProfile.PERCENT
            val range = if (raw) ModelProfile.RAW else profile.brightness
            val report = Change(
                power = power,
                brightness = level?.takeIf { it > 0 }?.let { Protocol.rawToPercent(it, range) },
                look = look,
            )
            synchronized(this) {
                confirmed = confirmed?.let(report::applyTo)
                // Do not overwrite something the user changed while we were reading.
                val shown = pending?.let(report::then) ?: report
                store.update(id) { it.copy(state = shown.applyTo(it.state), rawBrightness = it.rawBrightness || raw) }
            }
        }

        private fun ByteArray.isOn() = this[2].toInt() and 0x01 == 1
    }

    private fun describe(e: Exception) = when (e) {
        is PermissionException -> "Allow Bluetooth access first"
        is BluetoothOffException -> "Turn on Bluetooth"
        is OutOfRangeException -> "Not in range, or in use by another app"
        is UnsupportedLightException -> "This device has no Bluetooth light controls"
        else -> "Could not reach the light"
    }

    private class PermissionException : IOException()
    private class BluetoothOffException : IOException()
    private class OutOfRangeException : IOException()

    companion object {
        val PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        private const val LINGER_MS = 8_000L
    }
}
