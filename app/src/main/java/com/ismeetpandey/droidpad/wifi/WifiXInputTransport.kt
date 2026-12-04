package com.ismeetpandey.droidpad.wifi

import android.content.Context
import android.net.InetAddresses
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.ismeetpandey.droidpad.hid.DiscoveredHost
import com.ismeetpandey.droidpad.hid.GamepadState
import com.ismeetpandey.droidpad.hid.RumbleFeedback
import com.ismeetpandey.droidpad.hid.WifiXInputProtocol
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Low-latency Same-Wi-Fi UDP transport for 20-byte `DP` input packets (120 Hz paced,
 * zero-allocation 20B send buffer, 250 ms keepalive) and 6-byte `DR` rumble/ack packets.
 */
class WifiXInputTransport(
    context: Context,
    private val onRumbleReceived: (RumbleFeedback) -> Unit,
    private val onPacketSent: () -> Unit,
    private val onError: (String) -> Unit
) {
    companion object {
        private const val KEEPALIVE_INTERVAL_MS = 250L
        private const val MIN_INPUT_INTERVAL_NS = 8_333_333L // ~120 Hz
        private const val RX_TIMEOUT_MS = 1000
        private const val MAX_CONSECUTIVE_SEND_ERRORS = 3
    }

    private val appContext = context.applicationContext
    private val wifiLockGuard = Any()
    private var wifiLock: WifiManager.WifiLock? = null

    private val txLock = Any()
    private val pendingLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val txBuffer = ByteArray(WifiXInputProtocol.INPUT_PACKET_BYTES)
    private val seqCounter = AtomicLong(1L)
    private val active = AtomicBoolean(false)
    private val consecutiveSendErrors = AtomicInteger(0)

    @Volatile
    private var targetHost: DiscoveredHost? = null

    @Volatile
    private var targetAddress: InetAddress? = null

    @Volatile
    private var socket: DatagramSocket? = null
    @Volatile
    private var currentSessionActive: AtomicBoolean? = null
    private var rxThread: Thread? = null
    private var ioExecutor: ScheduledExecutorService? = null

    private var pendingState: GamepadState? = null
    private var pendingDeadzone: Float = 0f
    private var pendingFlushScheduled = false
    private var pendingFlushFuture: Future<*>? = null
    @Volatile
    private var lastInputSentNs = 0L

    fun connect(host: DiscoveredHost) {
        disconnect(sendBye = false)
        targetHost = host
        targetAddress = null
        seqCounter.set(1L)
        consecutiveSendErrors.set(0)
        synchronized(pendingLock) {
            pendingState = null
            pendingFlushScheduled = false
            pendingFlushFuture?.cancel(false)
            pendingFlushFuture = null
        }
        lastInputSentNs = 0L

        val sock = try {
            DatagramSocket().apply {
                soTimeout = RX_TIMEOUT_MS
                trafficClass = 0x10 // IPTOS_LOWDELAY
            }
        } catch (e: Exception) {
            onError("Failed to open UDP socket: ${e.message}")
            return
        }
        val sessionActive = AtomicBoolean(true)
        currentSessionActive = sessionActive
        socket = sock
        active.set(true)
        acquireWifiLock()

        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "DroidPad-WifiTx").apply { isDaemon = true }
        }
        ioExecutor = exec

        // Resolve target IP off the calling (UI) thread and send initial keepalive handshake.
        exec.execute {
            if (!sessionActive.get() || !active.get() || socket !== sock) return@execute
            try {
                targetAddress = resolveHostAddress(host.hostIp)
                if (sessionActive.get() && active.get() && socket === sock) {
                    sendPacketInternal(GamepadState(), 0f, WifiXInputProtocol.FLAG_KEEPALIVE)
                }
            } catch (_: Exception) {
                dispatchError("Invalid PC IP address: ${host.hostIp}", sock, sessionActive)
            }
        }

        exec.scheduleAtFixedRate(
            {
                if (sessionActive.get() && active.get() && socket === sock) {
                    sendKeepaliveIfActive()
                }
            },
            KEEPALIVE_INTERVAL_MS,
            KEEPALIVE_INTERVAL_MS,
            TimeUnit.MILLISECONDS
        )

        rxThread = Thread({
            val rxBuf = ByteArray(64)
            while (sessionActive.get() && active.get() && socket === sock) {
                try {
                    val pkt = DatagramPacket(rxBuf, rxBuf.size)
                    sock.receive(pkt)
                    if (!sessionActive.get() || !active.get() || socket !== sock) break
                    val expectedAddr = targetAddress
                    if (expectedAddr != null && (pkt.address != expectedAddr || pkt.port != host.udpPort)) {
                        continue
                    }
                    val rumble = WifiXInputProtocol.parseRumblePacket(pkt.data, pkt.length)
                    if (rumble != null) {
                        consecutiveSendErrors.set(0)
                        onRumbleReceived(rumble)
                    }
                } catch (_: SocketTimeoutException) {
                    // Normal poll tick.
                } catch (e: Exception) {
                    dispatchError("Wi-Fi receive error: ${e.message ?: "closed"}", sock, sessionActive)
                    break
                }
            }
        }, "DroidPad-WifiRx").apply {
            isDaemon = true
            start()
        }
    }

    fun sendState(state: GamepadState, deadzone: Float) {
        if (!active.get()) return
        val exec = ioExecutor ?: return
        val elapsedNs = System.nanoTime() - lastInputSentNs
        val delayNs = (MIN_INPUT_INTERVAL_NS - elapsedNs).coerceAtLeast(0L)
        synchronized(pendingLock) {
            pendingState = state
            pendingDeadzone = deadzone
            if (pendingFlushScheduled) {
                return
            }
            pendingFlushScheduled = true
            pendingFlushFuture = runCatching {
                if (delayNs == 0L) {
                    exec.submit { flushPendingInput() }
                } else {
                    exec.schedule({ flushPendingInput() }, delayNs, TimeUnit.NANOSECONDS)
                }
            }.onFailure {
                pendingFlushScheduled = false
            }.getOrNull()
        }
    }

    fun sendNeutral(flags: Int = WifiXInputProtocol.FLAG_INPUT) {
        if (!active.get()) return
        val exec = ioExecutor ?: return
        synchronized(pendingLock) {
            pendingState = null
            pendingFlushScheduled = false
            pendingFlushFuture?.cancel(false)
            pendingFlushFuture = null
        }
        runCatching {
            exec.execute {
                lastInputSentNs = System.nanoTime()
                sendPacketInternal(GamepadState(), 0f, flags)
            }
        }
    }

    fun disconnect(sendBye: Boolean = true) {
        val exec = ioExecutor
        if (sendBye && active.get() && exec != null && !exec.isShutdown) {
            runCatching {
                exec.submit {
                    sendPacketInternal(GamepadState(), 0f, WifiXInputProtocol.FLAG_DISCONNECT)
                }.get(40L, TimeUnit.MILLISECONDS)
            }
        }
        active.set(false)
        currentSessionActive?.set(false)
        currentSessionActive = null
        synchronized(pendingLock) {
            pendingState = null
            pendingFlushScheduled = false
            pendingFlushFuture?.cancel(false)
            pendingFlushFuture = null
        }
        targetHost = null
        targetAddress = null
        consecutiveSendErrors.set(0)
        ioExecutor?.shutdownNow()
        ioExecutor = null
        runCatching { socket?.close() }
        socket = null
        rxThread?.interrupt()
        rxThread = null
        releaseWifiLock()
    }

    private fun acquireWifiLock() {
        synchronized(wifiLockGuard) {
            val existing = wifiLock
            if (existing?.isHeld == true) return
            runCatching {
                val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                val lock = wm.createWifiLock(mode, "DroidPad:WifiXInput").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                wifiLock = lock
            }
        }
    }

    private fun releaseWifiLock() {
        synchronized(wifiLockGuard) {
            val lock = wifiLock
            wifiLock = null
            if (lock != null) {
                runCatching {
                    if (lock.isHeld) {
                        lock.release()
                    }
                }
            }
        }
    }

    private fun flushPendingInput() {
        val stateToSend: GamepadState?
        val dz: Float
        synchronized(pendingLock) {
            stateToSend = pendingState
            dz = pendingDeadzone
            pendingState = null
            pendingFlushScheduled = false
            pendingFlushFuture = null
        }
        if (stateToSend != null && active.get()) {
            lastInputSentNs = System.nanoTime()
            sendPacketInternal(stateToSend, dz, WifiXInputProtocol.FLAG_INPUT)
        }
    }

    private fun sendKeepaliveIfActive() {
        if (!active.get()) return
        sendPacketInternal(GamepadState(), 0f, WifiXInputProtocol.FLAG_KEEPALIVE)
    }

    private fun sendPacketInternal(state: GamepadState, deadzone: Float, flags: Int) {
        val sock = socket ?: return
        val addr = targetAddress ?: return
        val host = targetHost ?: return
        if (!active.get()) return

        synchronized(txLock) {
            val seq = seqCounter.getAndIncrement()
            WifiXInputProtocol.encodeInputPacketInto(state, deadzone, seq, flags, txBuffer)
            val pkt = DatagramPacket(txBuffer, WifiXInputProtocol.INPUT_PACKET_BYTES, addr, host.udpPort)
            try {
                sock.send(pkt)
                consecutiveSendErrors.set(0)
                if (flags == WifiXInputProtocol.FLAG_INPUT) {
                    onPacketSent()
                }
            } catch (e: IOException) {
                val failures = consecutiveSendErrors.incrementAndGet()
                if (failures > MAX_CONSECUTIVE_SEND_ERRORS) {
                    currentSessionActive?.let {
                        dispatchError("UDP send failed: ${e.message ?: "network error"}", sock, it)
                    }
                }
            } catch (e: Exception) {
                currentSessionActive?.let {
                    dispatchError("UDP send failed: ${e.message ?: "network error"}", sock, it)
                }
            }
            Unit
        }
    }

    private fun resolveHostAddress(hostIp: String): InetAddress {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && InetAddresses.isNumericAddress(hostIp)) {
            return InetAddresses.parseNumericAddress(hostIp)
        }
        return InetAddress.getByName(hostIp)
    }

    private fun dispatchError(message: String, sock: DatagramSocket, sessionActive: AtomicBoolean) {
        if (!sessionActive.get() || !active.get() || socket !== sock) return
        mainHandler.post {
            if (sessionActive.get() && active.get() && socket === sock) {
                onError(message)
            }
        }
    }
}
