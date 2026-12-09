package za.co.brents.lanspeed.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress

data class LinkSnap(val type: String, val mbps: Int, val desc: String, val ip: String?) {
    val text: String
        get() {
            val t = when (type) { "ethernet" -> "Ethernet"; "wifi" -> "Wi-Fi"; "other" -> "Other"; else -> "Link" }
            val s = when {
                mbps <= 0 -> "speed unknown"
                mbps >= 1000 && mbps % 1000 == 0 -> "${mbps / 1000} Gbps"
                else -> "$mbps Mbps"
            }
            return "$t · $s"
        }

    companion object {
        val UNKNOWN = LinkSnap("unknown", 0, "", null)
    }
}

object LinkInfo {
    fun current(ctx: Context): LinkSnap {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return LinkSnap.UNKNOWN
        val caps = cm.getNetworkCapabilities(net) ?: return LinkSnap.UNKNOWN
        val lp = cm.getLinkProperties(net)
        val ip = lp?.linkAddresses?.firstOrNull { it.address is Inet4Address }?.address?.hostAddress

        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val wi = wm.connectionInfo
                val band = when (wi?.frequency ?: 0) {
                    in 2400..2500 -> "2.4 GHz"
                    in 4900..5900 -> "5 GHz"
                    in 5925..7125 -> "6 GHz"
                    else -> ""
                }
                val rssi = wi?.rssi ?: 0
                val parts = listOfNotNull(
                    band.ifEmpty { null },
                    if (rssi != 0 && rssi > -127) "$rssi dBm" else null,
                )
                LinkSnap("wifi", (wi?.linkSpeed ?: 0).coerceAtLeast(0), parts.joinToString(" · "), ip)
            }
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> {
                val iface = lp?.interfaceName ?: "eth0"
                val mbps = try {
                    File("/sys/class/net/$iface/speed").readText().trim().toInt().coerceAtLeast(0)
                } catch (ignored: Exception) {
                    0
                }
                LinkSnap("ethernet", mbps, iface, ip)
            }
            else -> LinkSnap("other", 0, "", ip)
        }
    }

    /** 255.255.255.255 plus the directed broadcast of the active network (e.g. 192.168.1.255). */
    fun broadcastAddresses(ctx: Context): List<InetAddress> {
        val out = mutableListOf<InetAddress>(InetAddress.getByName("255.255.255.255"))
        try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val lp = cm.getLinkProperties(cm.activeNetwork) ?: return out
            for (la in lp.linkAddresses) {
                val a = la.address as? Inet4Address ?: continue
                val prefix = la.prefixLength
                if (prefix !in 1..30) continue
                val ip = a.address.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }
                val mask = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
                val bc = (ip or mask.inv()) and 0xFFFFFFFFL
                val bytes = byteArrayOf(
                    (bc shr 24).toByte(), (bc shr 16).toByte(), (bc shr 8).toByte(), bc.toByte()
                )
                out.add(InetAddress.getByAddress(bytes))
            }
        } catch (ignored: Exception) {
        }
        return out
    }
}
