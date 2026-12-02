package com.ismeetpandey.droidpad.wifi

import android.content.Context
import android.net.wifi.WifiManager
import com.ismeetpandey.droidpad.hid.DiscoveredHost
import com.ismeetpandey.droidpad.hid.WifiXInputProtocol
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Listens for `DROIDPAD_XINPUT_V2` LAN beacons on UDP port 41891 and emits `DROIDPAD_DISCOVER_V2`
 * probes while holding a scoped [WifiManager.MulticastLock].
 */
class WifiDiscoveryManager(
    context: Context,
    private val onHostDiscovered: (DiscoveredHost) -> Unit,
    private val onError: (String) -> Unit
) {
    companion object {
        private const val PROBE_INTERVAL_MS = 2000L
        private const val SOCKET_TIMEOUT_MS = 1000
    }

    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    private val lockGuard = Any()
    private var multicastLock: WifiManager.MulticastLock? = null
    @Volatile
    private var socket: DatagramSocket? = null
    @Volatile
    private var listenThread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        acquireMulticastLock()
        listenThread = Thread({
            val buf = ByteArray(512)
            try {
                val sock = DatagramSocket(WifiXInputProtocol.DISCOVERY_PORT).apply {
                    broadcast = true
                    reuseAddress = true
                    soTimeout = SOCKET_TIMEOUT_MS
                }
                socket = sock
                sendProbePacket(sock)
                var lastProbeMs = System.currentTimeMillis()
                while (running.get()) {
                    val now = System.currentTimeMillis()
                    if (now - lastProbeMs >= PROBE_INTERVAL_MS) {
                        sendProbePacket(sock)
                        lastProbeMs = now
                    }
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        sock.receive(packet)
                        val senderIp = packet.address?.hostAddress ?: continue
                        val payload = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val host = WifiXInputProtocol.parseDiscoveryBeacon(payload, senderIp)
                        if (host != null) {
                            onHostDiscovered(host)
                        }
                    } catch (_: SocketTimeoutException) {
                        // Normal poll tick.
                    }
                }
            } catch (e: Exception) {
                if (running.get()) {
                    onError("LAN discovery unavailable: ${e.message ?: "socket error"}")
                }
            } finally {
                closeSocketQuietly()
                releaseMulticastLock()
                running.set(false)
            }
        }, "DroidPad-WifiDiscovery").apply {
            isDaemon = true
            start()
        }
    }

    fun probeNow() {
        val sock = socket ?: return
        Thread({
            runCatching { sendProbePacket(sock) }
        }, "DroidPad-WifiProbe").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        closeSocketQuietly()
        listenThread?.interrupt()
        listenThread = null
        releaseMulticastLock()
    }

    private fun sendProbePacket(sock: DatagramSocket) {
        val data = WifiXInputProtocol.DISCOVER_PROBE.toByteArray(Charsets.UTF_8)
        val broadcastAddr = InetAddress.getByName("255.255.255.255")
        val pkt = DatagramPacket(data, data.size, broadcastAddr, WifiXInputProtocol.DISCOVERY_PORT)
        runCatching { sock.send(pkt) }
    }

    private fun acquireMulticastLock() {
        synchronized(lockGuard) {
            if (multicastLock?.isHeld == true) return
            runCatching {
                val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
                val lock = wm.createMulticastLock("DroidPadDiscovery").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                multicastLock = lock
            }
        }
    }

    private fun releaseMulticastLock() {
        synchronized(lockGuard) {
            runCatching {
                multicastLock?.takeIf { it.isHeld }?.release()
            }
            multicastLock = null
        }
    }

    private fun closeSocketQuietly() {
        runCatching { socket?.close() }
        socket = null
    }
}
