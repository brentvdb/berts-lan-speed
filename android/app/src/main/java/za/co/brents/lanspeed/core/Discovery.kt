package za.co.brents.lanspeed.core

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

/** Broadcasts beacons on UDP 47800 and reports other devices running the app. */
class Discovery(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val onPeer: (JSONObject, String) -> Unit,
) {
    private var socket: DatagramSocket? = null
    private var lock: WifiManager.MulticastLock? = null
    private val jobs = mutableListOf<Job>()
    var status = ""
        private set

    fun start() {
        // Android drops incoming broadcast packets on Wi-Fi unless we hold this lock.
        try {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            lock = wm.createMulticastLock("berts-lan-speed").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (ignored: Exception) {
        }

        val s = DatagramSocket(null)
        s.reuseAddress = true
        s.broadcast = true
        status = try {
            s.bind(InetSocketAddress(Proto.UDP_PORT))
            "Discovery on UDP ${Proto.UDP_PORT}"
        } catch (ignored: Exception) {
            s.bind(InetSocketAddress(0))
            "UDP ${Proto.UDP_PORT} busy – replies only"
        }
        socket = s

        jobs += scope.launch(Dispatchers.IO) { receiveLoop(s) }
        jobs += scope.launch(Dispatchers.IO) {
            while (isActive) {
                val data = Proto.beacon(ctx, LinkInfo.current(ctx)).toString().toByteArray()
                for (addr in LinkInfo.broadcastAddresses(ctx)) send(data, addr, Proto.UDP_PORT)
                delay(2000)
            }
        }
        probe()
    }

    fun probe() {
        scope.launch(Dispatchers.IO) {
            val data = Proto.probe(ctx).toString().toByteArray()
            for (addr in LinkInfo.broadcastAddresses(ctx)) send(data, addr, Proto.UDP_PORT)
        }
    }

    private fun send(data: ByteArray, addr: InetAddress, port: Int) {
        try {
            socket?.send(DatagramPacket(data, data.size, addr, port))
        } catch (ignored: Exception) {
        }
    }

    private fun receiveLoop(s: DatagramSocket) {
        val buf = ByteArray(4096)
        val myId = Proto.deviceId(ctx)
        while (!s.isClosed) {
            val pkt = DatagramPacket(buf, buf.size)
            try {
                s.receive(pkt)
            } catch (ignored: Exception) {
                if (s.isClosed) break else continue
            }
            val msg = try {
                JSONObject(String(pkt.data, 0, pkt.length, Charsets.UTF_8))
            } catch (ignored: Exception) {
                continue
            }
            if (msg.optString("app") != Proto.APP || msg.optString("id") == myId) continue
            when (msg.optString("type")) {
                "probe" -> {
                    val data = Proto.beacon(ctx, LinkInfo.current(ctx)).toString().toByteArray()
                    send(data, pkt.address, pkt.port)
                }
                "beacon" -> onPeer(msg, pkt.address.hostAddress ?: continue)
            }
        }
    }

    fun stop() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        try { socket?.close() } catch (ignored: Exception) {}
        try { lock?.release() } catch (ignored: Exception) {}
    }
}
