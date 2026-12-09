package za.co.brents.lanspeed.core

import android.content.Context
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object History {
    private fun file(ctx: Context) = File(ctx.filesDir, "history.json")

    fun load(ctx: Context): List<TestResult> = try {
        val a = JSONArray(file(ctx).readText())
        List(a.length()) { TestResult.fromJson(a.getJSONObject(it)) }.sortedByDescending { it.whenMs }
    } catch (ignored: Exception) {
        emptyList()
    }

    fun save(ctx: Context, items: List<TestResult>) {
        try {
            val a = JSONArray()
            items.forEach { a.put(it.toJson()) }
            file(ctx).writeText(a.toString())
        } catch (ignored: Exception) {
        }
    }

    fun toCsv(items: List<TestResult>): String {
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        fun f(v: Double, d: Int) = String.format(Locale.US, "%.${d}f", v)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        sb.append("When,Location,From,FromLink,FromLinkMbps,To,ToIP,ToLink,ToLinkMbps,Seconds,Streams,")
        sb.append("PingAvgMs,PingMinMs,PingMaxMs,JitterMs,DownloadMbps,DownloadSlowest1s,UploadMbps,UploadSlowest1s,Verdict\n")
        for (r in items) {
            sb.append(
                listOf(
                    q(fmt.format(Date(r.whenMs))), q(r.location), q(r.localName), q(r.localLinkType), r.localLinkMbps.toString(),
                    q(r.peerName), q(r.peerIp), q(r.peerLinkType), r.peerLinkMbps.toString(),
                    r.seconds.toString(), r.streams.toString(),
                    f(r.pingAvg, 2), f(r.pingMin, 2), f(r.pingMax, 2), f(r.jitter, 2),
                    f(r.downloadMbps, 1), f(r.downloadMin, 1), f(r.uploadMbps, 1), f(r.uploadMin, 1),
                    q(r.verdict.joinToString(" ")),
                ).joinToString(",")
            ).append('\n')
        }
        return sb.toString()
    }
}
