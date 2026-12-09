package za.co.brents.lanspeed.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.min

data class Progress(val phase: String, val mbps: Double = 0.0, val fraction: Double = 0.0, val elapsed: Double = 0.0)

data class TestResult(
    val whenMs: Long = System.currentTimeMillis(),
    val location: String = "",
    val localName: String = "",
    val localLinkType: String = "",
    val localLinkMbps: Int = 0,
    val localLinkDesc: String = "",
    val peerName: String = "",
    val peerIp: String = "",
    val peerPlatform: String = "",
    val peerLinkType: String = "",
    val peerLinkMbps: Int = 0,
    val peerLinkDesc: String = "",
    val seconds: Int = 10,
    val streams: Int = 1,
    val pingAvg: Double = 0.0,
    val pingMin: Double = 0.0,
    val pingMax: Double = 0.0,
    val jitter: Double = 0.0,
    val downloadMbps: Double = 0.0,
    val downloadMin: Double = 0.0,
    val uploadMbps: Double = 0.0,
    val uploadMin: Double = 0.0,
    val verdict: List<String> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("whenMs", whenMs); put("location", location); put("localName", localName)
        put("localLinkType", localLinkType); put("localLinkMbps", localLinkMbps); put("localLinkDesc", localLinkDesc)
        put("peerName", peerName); put("peerIp", peerIp); put("peerPlatform", peerPlatform)
        put("peerLinkType", peerLinkType); put("peerLinkMbps", peerLinkMbps); put("peerLinkDesc", peerLinkDesc)
        put("seconds", seconds); put("streams", streams)
        put("pingAvg", pingAvg); put("pingMin", pingMin); put("pingMax", pingMax); put("jitter", jitter)
        put("downloadMbps", downloadMbps); put("downloadMin", downloadMin)
        put("uploadMbps", uploadMbps); put("uploadMin", uploadMin)
        put("verdict", JSONArray(verdict))
    }

    companion object {
        fun fromJson(o: JSONObject) = TestResult(
            whenMs = o.optLong("whenMs"), location = o.optString("location"), localName = o.optString("localName"),
            localLinkType = o.optString("localLinkType"), localLinkMbps = o.optInt("localLinkMbps"),
            localLinkDesc = o.optString("localLinkDesc"), peerName = o.optString("peerName"),
            peerIp = o.optString("peerIp"), peerPlatform = o.optString("peerPlatform"),
            peerLinkType = o.optString("peerLinkType"), peerLinkMbps = o.optInt("peerLinkMbps"),
            peerLinkDesc = o.optString("peerLinkDesc"), seconds = o.optInt("seconds"), streams = o.optInt("streams"),
            pingAvg = o.optDouble("pingAvg", 0.0), pingMin = o.optDouble("pingMin", 0.0),
            pingMax = o.optDouble("pingMax", 0.0), jitter = o.optDouble("jitter", 0.0),
            downloadMbps = o.optDouble("downloadMbps", 0.0), downloadMin = o.optDouble("downloadMin", 0.0),
            uploadMbps = o.optDouble("uploadMbps", 0.0), uploadMin = o.optDouble("uploadMin", 0.0),
            verdict = o.optJSONArray("verdict")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
        )
    }
}

object SpeedTest {

    private fun connect(ip: String, port: Int, header: JSONObject): Socket {
        val s = Socket()
        try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(ip, port), 5000)
            s.getOutputStream().write(Proto.line(header))
            return s
        } catch (e: java.net.SocketTimeoutException) {
            s.close()
            throw Exception("No answer from $ip:$port. Is Bert's LAN Speed open on that device and allowed through its firewall?")
        } catch (e: Exception) {
            s.close()
            throw e
        }
    }

    private fun hdr(cmd: String, seconds: Int = 0) = JSONObject().put("cmd", cmd).put("seconds", seconds)

    suspend fun info(ip: String, port: Int = Proto.TCP_PORT): JSONObject = withContext(Dispatchers.IO) {
        connect(ip, port, hdr("info")).use { s ->
            s.soTimeout = 5000
            val obj = JSONObject(Proto.readLine(s.getInputStream()))
            if (obj.optString("app") != Proto.APP) throw Exception("That device didn't answer like Bert's LAN Speed.")
            obj
        }
    }

    suspend fun run(
        ctx: Context, ip: String, port: Int, seconds: Int, streams: Int, location: String,
        onProgress: (Progress) -> Unit,
    ): TestResult = withContext(Dispatchers.IO) {
        onProgress(Progress("Connecting"))
        val peer = info(ip, port)

        // Latency
        val rtts = mutableListOf<Double>()
        var local = LinkInfo.current(ctx)
        connect(ip, port, hdr("echo")).use { s ->
            s.soTimeout = 2000
            val input = s.getInputStream()
            val out = s.getOutputStream()
            for (i in 0 until 20) {
                ensureActive()
                val t = System.nanoTime()
                out.write('p'.code)
                out.flush()
                if (input.read() < 0) break
                rtts.add((System.nanoTime() - t) / 1e6)
                onProgress(Progress("Latency", fraction = (i + 1) / 20.0))
                delay(50)
            }
            if (local.ip != s.localAddress?.hostAddress) local = local.copy(ip = s.localAddress?.hostAddress)
        }

        val (down, downMin) = download(ip, port, seconds, streams, onProgress)
        val (up, upMin) = upload(ip, port, seconds, streams, onProgress)

        var r = TestResult(
            location = location,
            localName = Proto.deviceName(ctx),
            localLinkType = local.type, localLinkMbps = local.mbps, localLinkDesc = local.desc,
            peerName = peer.optString("name", ip), peerIp = ip, peerPlatform = peer.optString("platform"),
            peerLinkType = peer.optString("linkType", "unknown"), peerLinkMbps = peer.optInt("linkMbps"),
            peerLinkDesc = peer.optString("linkDesc"),
            seconds = seconds, streams = streams,
            pingAvg = if (rtts.isEmpty()) 0.0 else rtts.average(),
            pingMin = rtts.minOrNull() ?: 0.0,
            pingMax = rtts.maxOrNull() ?: 0.0,
            jitter = if (rtts.size > 1) rtts.zipWithNext { a, b -> abs(b - a) }.average() else 0.0,
            downloadMbps = down, downloadMin = downMin, uploadMbps = up, uploadMin = upMin,
        )
        r = r.copy(verdict = Verdict.compute(r))
        onProgress(Progress("Done", fraction = 1.0))
        r
    }

    private suspend fun download(
        ip: String, port: Int, secs: Int, streams: Int, onProgress: (Progress) -> Unit,
    ): Pair<Double, Double> = coroutineScope {
        val total = AtomicLong(0)
        val t0 = System.nanoTime()
        val workers = (0 until streams).map {
            async(Dispatchers.IO) {
                connect(ip, port, hdr("download", secs)).use { s ->
                    s.soTimeout = (secs + 15) * 1000
                    val input = s.getInputStream()
                    val buf = ByteArray(Proto.CHUNK)
                    while (true) {
                        ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        total.addAndGet(n.toLong())
                    }
                }
            }
        }
        val perSecond = java.util.Collections.synchronizedList(mutableListOf<Double>())
        val sampler = launch { sample("Download", total, t0, secs, perSecond, onProgress) }
        workers.awaitAll()
        sampler.cancelAndJoin()
        val elapsed = (System.nanoTime() - t0) / 1e9
        Pair(if (elapsed > 0) total.get() * 8 / elapsed / 1e6 else 0.0, slowestSecond(perSecond))
    }

    private suspend fun upload(
        ip: String, port: Int, secs: Int, streams: Int, onProgress: (Progress) -> Unit,
    ): Pair<Double, Double> = coroutineScope {
        val sent = AtomicLong(0)
        val t0 = System.nanoTime()
        val workers = (0 until streams).map {
            async(Dispatchers.IO) {
                connect(ip, port, hdr("upload", secs)).use { s ->
                    val out = s.getOutputStream()
                    val p = Proto.payload
                    val end = System.nanoTime() + secs * 1_000_000_000L
                    while (System.nanoTime() < end) {
                        ensureActive()
                        out.write(p)
                        sent.addAndGet(p.size.toLong())
                    }
                    out.flush()
                    s.shutdownOutput()
                    s.soTimeout = 15_000
                    try {
                        JSONObject(Proto.readLine(s.getInputStream()))
                    } catch (ignored: Exception) {
                        null
                    }
                }
            }
        }
        val perSecond = java.util.Collections.synchronizedList(mutableListOf<Double>())
        val sampler = launch { sample("Upload", sent, t0, secs, perSecond, onProgress) }
        val replies = workers.awaitAll()
        sampler.cancelAndJoin()
        val avg = if (replies.all { it != null && it.optLong("ms") > 0 }) {
            replies.sumOf { it!!.optLong("bytes") } * 8.0 / replies.maxOf { it!!.optLong("ms") } / 1000.0
        } else {
            val elapsed = (System.nanoTime() - t0) / 1e9
            if (elapsed > 0) sent.get() * 8 / elapsed / 1e6 else 0.0
        }
        Pair(avg, slowestSecond(perSecond))
    }

    /** Reports live speed every 250 ms and records whole-second speeds for the "slowest second" figure. */
    private suspend fun sample(
        phase: String, counter: AtomicLong, t0: Long, secs: Int,
        perSecond: MutableList<Double>, onProgress: (Progress) -> Unit,
    ) {
        var lastBytes = 0L
        var lastT = 0.0
        var secBytes = 0L
        var secT = 0.0
        while (true) {
            delay(250)
            val now = (System.nanoTime() - t0) / 1e9
            val bytes = counter.get()
            val dt = now - lastT
            val mbps = if (dt > 0) (bytes - lastBytes) * 8 / dt / 1e6 else 0.0
            lastBytes = bytes
            lastT = now
            if (now - secT >= 1.0) {
                perSecond.add((bytes - secBytes) * 8 / (now - secT) / 1e6)
                secBytes = bytes
                secT = now
            }
            onProgress(Progress(phase, mbps, min(1.0, now / secs), now))
        }
    }

    /** Slowest whole second, ignoring the first (TCP ramp-up) and last (partial). */
    private fun slowestSecond(perSecondLive: List<Double>): Double {
        val perSecond = synchronized(perSecondLive) { perSecondLive.toList() }
        if (perSecond.isEmpty()) return 0.0
        val core = if (perSecond.size > 3) perSecond.subList(1, perSecond.size - 1) else perSecond
        return core.minOrNull() ?: 0.0
    }
}
