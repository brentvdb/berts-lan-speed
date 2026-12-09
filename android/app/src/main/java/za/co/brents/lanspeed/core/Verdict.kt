package za.co.brents.lanspeed.core

import kotlin.math.max
import kotlin.math.min

/** Plain-English diagnosis – same rules as PROTOCOL.md §3 and the Windows app. */
object Verdict {
    fun compute(r: TestResult): List<String> {
        val o = mutableListOf<String>()
        val d = r.downloadMbps
        val u = r.uploadMbps
        val mx = max(d, u)
        val mn = min(d, u)
        val wired = r.localLinkType == "ethernet" && r.peerLinkType == "ethernet"
        val wifi = r.localLinkType == "wifi" || r.peerLinkType == "wifi"

        when {
            mx in 80.0..100.0 -> o += when {
                r.localLinkMbps >= 1000 && r.peerLinkMbps >= 1000 ->
                    "Capped at ~100 Mbps even though both devices link at 1 Gbps or faster: something BETWEEN them " +
                        "(a switch uplink, patch lead or wall cable) is running at 100 Mbps."
                r.localLinkMbps == 100 || r.peerLinkMbps == 100 ->
                    "Capped at ~100 Mbps: one of the devices has negotiated a 100 Mbps link. Check its cable " +
                        "(all 4 pairs), the port, and that Speed & Duplex is set to Auto."
                else -> "Capped at ~100 Mbps: a link in the path is running at Fast Ethernet (100 Mbps)."
            }
            wired && mx >= 2000 -> o += "Multi-gig path – healthy."
            wired && mx >= 850 -> o += "Full gigabit path – healthy."
            wifi -> o += "Wi-Fi is in the path: results depend on signal strength, band (5/6 GHz is faster than 2.4 GHz) and channel congestion."
            wired && mx < 80 -> o += "Slow wired path: check for a damaged cable, a duplex mismatch, or a faulty or overloaded switch."
            wired -> o += "Below gigabit on a wired path: check cables and switch ports along the way, or a busy device."
        }
        if (mx > 0 && mn < 0.5 * mx) {
            val slow = if (d < u) "Download" else "Upload"
            val fast = if (d < u) "upload" else "download"
            o += "$slow is much slower than $fast: possible duplex mismatch, or a one-sided Wi-Fi problem."
        }
        if (wired && r.pingAvg > 5) o += "Latency is high for a wired LAN (${"%.1f".format(r.pingAvg)} ms)."
        if (o.isEmpty()) o += "No obvious problems."
        return o
    }
}
