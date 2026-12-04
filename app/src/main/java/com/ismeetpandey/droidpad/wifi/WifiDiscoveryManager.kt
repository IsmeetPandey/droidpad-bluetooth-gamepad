package com.ismeetpandey.droidpad.wifi

import android.content.Context
import android.net.wifi.WifiManager
import com.ismeetpandey.droidpad.hid.DiscoveredHost
import com.ismeetpandey.droidpad.hid.WifiXInputProtocol
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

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
    private val sessionGen = AtomicLong(0L)
    private val lockGuard = Any()
    private var multicastLock: WifiManager.MulticastLock? = null
    @Volatile
    private var socket: DatagramSocket? = null
    @Volatile
    private var listenThread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val gen = sessionGen.incrementAndGet()
        val lock = acquireMulticastLock()
        val thread = Thread({
            val buf = ByteArray(512)
            var localSock: DatagramSocket? = null
            try {
                if (!running.get() || sessionGen.get() != gen) return@Thread
                val sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = SOCKET_TIMEOUT_MS
                    bind(InetSocketAddress(WifiXInputProtocol.DISCOVERY_PORT))
                }
                localSock = sock
                val registered = synchronized(lockGuard) {
                    if (running.get() && sessionGen.get() == gen) {
                        socket = sock
                        true
                    } else {
                        false
                    }
                }
                if (!registered) return@Thread

                sendProbePacket(sock)
                var lastProbeMs = System.currentTimeMillis()
                while (running.get() && sessionGen.get() == gen) {
                    val now = System.currentTimeMillis()
                    if (now - lastProbeMs >= PROBE_INTERVAL_MS) {
                        sendProbePacket(sock)
                        lastProbeMs = now
                    }
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        sock.receive(packet)
                        if (!running.get() || sessionGen.get() != gen) break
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
                if (running.get() && sessionGen.get() == gen) {
                    onError("LAN discovery unavailable: ${e.message ?: "socket error"}")
                }
            } finally {
                runCatching { localSock?.close() }
                releaseMulticastLock(lock)
                synchronized(lockGuard) {
                    if (sessionGen.get() == gen) {
                        if (socket === localSock) {
                            socket = null
                        }
                        if (listenThread === Thread.currentThread()) {
                            listenThread = null
                        }
                        running.set(false)
                    }
                }
            }
        }, "DroidPad-WifiDiscovery").apply {
            isDaemon = true
        }
        synchronized(lockGuard) {
            if (running.get() && sessionGen.get() == gen) {
                listenThread = thread
                thread.start()
            } else {
                releaseMulticastLock(lock)
            }
        }
    }

    fun probeNow() {
        val sock: DatagramSocket?
        val isRunning: Boolean
        synchronized(lockGuard) {
            isRunning = running.get()
            sock = socket
        }
        if (!isRunning || sock == null) return
        Thread({
            runCatching { sendProbePacket(sock) }
        }, "DroidPad-WifiProbe").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        val sockToClose: DatagramSocket?
        val threadToInterrupt: Thread?
        val lockToRelease: WifiManager.MulticastLock?
        synchronized(lockGuard) {
            sessionGen.incrementAndGet()
            running.set(false)
            sockToClose = socket
            socket = null
            threadToInterrupt = listenThread
            listenThread = null
            lockToRelease = multicastLock
            multicastLock = null
        }
        runCatching { sockToClose?.close() }
        threadToInterrupt?.interrupt()
        if (threadToInterrupt != null && threadToInterrupt !== Thread.currentThread()) {
            runCatching { threadToInterrupt.join(250L) }
        }
        releaseMulticastLock(lockToRelease)
    }

    private fun sendProbePacket(sock: DatagramSocket) {
        val data = WifiXInputProtocol.DISCOVER_PROBE.toByteArray(Charsets.UTF_8)
        for (broadcastAddr in collectBroadcastTargets()) {
            val pkt = DatagramPacket(data, data.size, broadcastAddr, WifiXInputProtocol.DISCOVERY_PORT)
            runCatching { sock.send(pkt) }
        }
    }

    private fun collectBroadcastTargets(): List<InetAddress> {
        val targets = linkedMapOf<String, InetAddress>()
        runCatching {
            val global = InetAddress.getByName("255.255.255.255")
            global.hostAddress?.let { targets[it] = global }
        }
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                val active = runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)
                if (!active) continue
                for (ifaceAddr in iface.interfaceAddresses) {
                    val bcast = ifaceAddr.broadcast
                    if (bcast is Inet4Address && !bcast.isLoopbackAddress) {
                        bcast.hostAddress?.let { targets[it] = bcast }
                    }
                }
            }
        }
        return targets.values.toList()
    }

    private fun acquireMulticastLock(): WifiManager.MulticastLock? {
        synchronized(lockGuard) {
            val existing = multicastLock
            if (existing?.isHeld == true) return existing
            return runCatching {
                val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
                val lock = wm.createMulticastLock("DroidPadDiscovery").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                multicastLock = lock
                lock
            }.getOrNull()
        }
    }

    private fun releaseMulticastLock(lock: WifiManager.MulticastLock?) {
        if (lock == null) return
        synchronized(lockGuard) {
            runCatching {
                if (lock.isHeld) {
                    lock.release()
                }
            }
            if (multicastLock === lock) {
                multicastLock = null
            }
        }
    }
}
