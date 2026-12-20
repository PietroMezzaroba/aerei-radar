package com.pietro.aereiradar

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

enum class Status { NO_DONGLE, NEEDS_PERMISSION, STARTING, LISTENING, ERROR }

data class RadarState(
    val status: Status = Status.NO_DONGLE,
    val error: String? = null,
    val demo: Boolean = false,
    val messageRate: Int = 0,
    val gain: Double = 0.0,
    val lossy: Boolean = false,
    val aircraft: List<Aircraft> = emptyList(),
    val trails: Map<String, List<TrailPoint>> = emptyMap(),
)

/** What was received between opening and closing the dongle, for the log. */
private class Session {
    private val start = android.os.SystemClock.elapsedRealtime()
    private val names = LinkedHashMap<String, String>()
    private val placed = HashSet<String>()
    private var firstMessages = -1L
    private var last: Snapshot? = null
    private var bestRate = 0
    private var farthestKm = 0.0

    fun add(s: Snapshot, rate: Int, me: Position?) {
        if (firstMessages < 0) firstMessages = s.messages
        last = s
        bestRate = maxOf(bestRate, rate)
        for (a in s.aircraft) {
            names[a.hex] = a.callsign ?: names[a.hex] ?: a.hex
            if (a.hasPosition) placed += a.hex
            farthestKm = maxOf(farthestKm, a.distanceKm(me) ?: 0.0)
        }
    }

    fun summary(): String {
        val s = last ?: return "nothing received"
        val seconds = (android.os.SystemClock.elapsedRealtime() - start) / 1000
        return "$seconds s, ${names.size} aircraft in all, ${placed.size} placed, ${s.messages - firstMessages} messages, " +
            "best $bestRate msg/s, farthest ${farthestKm.toInt()} km, gain ${s.gain} dB, " +
            "${s.dropped} of ${s.samples} samples dropped" +
            if (names.isEmpty()) "" else ": " + names.values.take(40).joinToString(" ")
    }
}

/**
 * Owns the dongle: finds it, asks for permission, runs the native receiver and publishes one snapshot per second.
 * Everything that touches the native side runs on a single thread, so start and stop can never overlap.
 */
class Receiver(private val context: Context) {
    private external fun nativeStart(fd: Int): Int
    private external fun nativeStartFile(path: String): Int
    private external fun nativeStop()
    private external fun nativeSetPosition(lat: Double, lon: Double)
    private external fun nativeError(): String
    private external fun nativeSnapshot(): String
    private external fun nativeLogFile(path: String)
    private external fun nativeLog(text: String)

    private val usb = context.getSystemService(UsbManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val _state = MutableStateFlow(RadarState())
    val state: StateFlow<RadarState> = _state

    private var connection: UsbDeviceConnection? = null
    private var device: UsbDevice? = null
    private var active = false
    private var loop: Job? = null
    private var forget: Job? = null
    private var permissionAsked = false
    private var session: Session? = null
    private var me: Position? = null
    private val trails = HashMap<String, ArrayList<TrailPoint>>()

    private val events = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                PERMISSION -> scope.launch {
                    if (usb.hasPermission(findDongle() ?: return@launch)) connect()
                    else _state.update { it.copy(status = Status.NEEDS_PERMISSION) }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> scope.launch { connect() }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val gone = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)?.deviceName
                    scope.launch {
                        // Compare names: after a bad contact the same dongle is already back under a new one
                        if (device != null && device?.deviceName == gone) {
                            nativeLog("app: dongle $gone unplugged")
                            disconnect()
                        }
                        if (findDongle() == null) permissionAsked = false
                        connect()
                    }
                }
            }
        }
    }

    init {
        nativeLogFile(File(context.filesDir, "radar.log").path)
        nativeLog("app: started, version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        val filter = IntentFilter(PERMISSION).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(context, events, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun findDongle(): UsbDevice? =
        usb.deviceList.values.firstOrNull { it.vendorId == 0x0bda && (it.productId == 0x2838 || it.productId == 0x2832) }

    /** The app is visible: receive if there is a dongle. */
    fun resume() {
        scope.launch {
            active = true
            if (!_state.value.demo) connect()
        }
    }

    /** The app is no longer visible: release the dongle and save battery. */
    fun pause() {
        scope.launch {
            active = false
            disconnect()
            _state.update { it.copy(demo = false, status = if (findDongle() == null) Status.NO_DONGLE else Status.STARTING) }
        }
    }

    fun retry() {
        scope.launch {
            permissionAsked = false
            disconnect()
            connect()
        }
    }

    fun setPosition(p: Position) {
        scope.launch {
            me = p
            nativeSetPosition(p.lat, p.lon)
        }
    }

    /** Debug builds only: plays a 2.4 MS/s IQ recording instead of the dongle. */
    fun playRecording(path: String) {
        scope.launch {
            disconnect()
            if (nativeStartFile(path) < 0) fail(nativeError())
            else {
                _state.update { it.copy(status = Status.LISTENING, demo = true, error = null) }
                startLoop()
            }
        }
    }

    private fun connect() {
        if (!active || connection != null) return
        val found = findDongle()
        if (found == null) {
            _state.update { it.copy(status = Status.NO_DONGLE, error = null) }
            return
        }
        if (!usb.hasPermission(found)) {
            _state.update { it.copy(status = Status.NEEDS_PERMISSION, error = null) }
            if (!permissionAsked) {
                permissionAsked = true
                // Mutable: the system adds the device and the answer to the intent
                val intent = Intent(PERMISSION).setPackage(context.packageName)
                usb.requestPermission(found, PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_MUTABLE))
            }
            return
        }
        disconnect()
        _state.update { it.copy(status = Status.STARTING, error = null, demo = false) }
        val c = try {
            usb.openDevice(found)
        } catch (e: Exception) {
            nativeLog("app: openDevice: $e")
            null
        }
        if (c == null) return fail("Android non mi lascia aprire la chiavetta")
        connection = c
        device = found
        nativeLog("app: opening ${found.manufacturerName} ${found.productName} at ${found.deviceName}")
        if (nativeStart(c.fileDescriptor) < 0) {
            val why = nativeError()
            disconnect()
            return fail(why)
        }
        _state.update { it.copy(status = Status.LISTENING) }
        startLoop()
    }

    private fun fail(why: String) {
        nativeLog("app: failed: $why")
        _state.update { it.copy(status = Status.ERROR, error = why, demo = false) }
    }

    private fun disconnect() {
        loop?.cancel()
        loop = null
        endSession()
        nativeStop()
        connection?.close()
        connection = null
        device = null
        // Old aircraft must not stay on the map looking live
        if (forget == null && _state.value.aircraft.isNotEmpty()) forget = scope.launch {
            delay(60_000)
            trails.clear()
            _state.update { it.copy(aircraft = emptyList(), trails = emptyMap(), messageRate = 0) }
            forget = null
        }
    }

    private fun endSession() {
        session?.let { nativeLog("app: session over: ${it.summary()}") }
        session = null
    }

    private fun startLoop() {
        loop?.cancel()
        forget?.cancel()
        forget = null
        session = Session()
        loop = scope.launch {
            val history = ArrayDeque<Pair<Long, Long>>()   // elapsed ms, messages
            var lastSamples = -1L
            var lastDropped = -1L
            var stalled = 0
            var ticks = 0
            while (isActive) {
                val s = parseSnapshot(nativeSnapshot())
                val now = android.os.SystemClock.elapsedRealtime()
                history.addLast(now to s.messages)
                while (history.size > 6) history.removeFirst()
                val span = now - history.first().first
                val rate = if (span > 0) ((s.messages - history.first().second) * 1000 / span).toInt() else 0

                session?.add(s, rate, me)
                if (ticks++ % 10 == 5) nativeLog(
                    "app: ${s.aircraft.size} aircraft, ${s.aircraft.count { it.hasPosition }} placed, $rate msg/s, " +
                        "gain ${s.gain} dB, ${s.dropped} of ${s.samples} samples dropped"
                )
                updateTrails(s.aircraft)
                _state.update {
                    it.copy(
                        messageRate = rate,
                        gain = s.gain,
                        lossy = lastDropped >= 0 && s.dropped > lastDropped,
                        aircraft = s.aircraft,
                        trails = trails.mapValues { (_, v) -> v.toList() },
                    )
                }

                stalled = if (s.samples == lastSamples) stalled + 1 else 0
                lastSamples = s.samples
                lastDropped = s.dropped
                if (s.state == STATE_FILE_END) {
                    _state.update { it.copy(messageRate = 0) }
                    endSession()
                    break
                }
                if (s.state == STATE_LOST || stalled >= 5) {
                    nativeLog("app: stream interrupted (state ${s.state}, stalled $stalled s), reconnecting")
                    val lost = connection
                    scope.launch { recover(lost) }
                    break
                }
                delay(1000)
            }
        }
    }

    /** The stream died but nobody unplugged the dongle: try again, then give up and say so. */
    private suspend fun recover(lost: UsbDeviceConnection?) {
        if (connection !== lost) return   // already reconnected by the USB events
        disconnect()
        repeat(3) {
            delay(1500)
            if (!active || connection != null) return
            connect()
            if (_state.value.status != Status.ERROR) return
        }
    }

    private fun updateTrails(aircraft: List<Aircraft>) {
        trails.keys.retainAll(aircraft.mapTo(HashSet()) { it.hex })
        for (a in aircraft) {
            if (a.lat == null || a.lon == null) continue
            val t = trails.getOrPut(a.hex) { ArrayList() }
            val last = t.lastOrNull()
            if (last == null || distanceKm(last.lat, last.lon, a.lat, a.lon) > 0.2) {
                t += TrailPoint(a.lat, a.lon, AltitudeScale.band(a))
                if (t.size > 600) t.removeAt(0)
            }
        }
    }

    companion object {
        private const val PERMISSION = "com.pietro.aereiradar.USB_PERMISSION"
        private const val STATE_LOST = 2
        private const val STATE_FILE_END = 3

        init { System.loadLibrary("aereiradar") }
    }
}
