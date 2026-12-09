package za.co.brents.lanspeed

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import za.co.brents.lanspeed.core.Discovery
import za.co.brents.lanspeed.core.History
import za.co.brents.lanspeed.core.LinkInfo
import za.co.brents.lanspeed.core.LinkSnap
import za.co.brents.lanspeed.core.Progress
import za.co.brents.lanspeed.core.Proto
import za.co.brents.lanspeed.core.SpeedTest
import za.co.brents.lanspeed.core.TestResult
import za.co.brents.lanspeed.core.TestServer

data class PeerUi(
    val id: String,
    val ip: String,
    val name: String,
    val platform: String,
    val port: Int,
    val linkType: String,
    val linkMbps: Int,
    val linkDesc: String,
    val lastSeen: Long,
    val manual: Boolean = false,
) {
    val key get() = "$id|$ip"
    val link: LinkSnap get() = LinkSnap(linkType, linkMbps, linkDesc, ip)

    companion object {
        fun from(o: JSONObject, ip: String, manual: Boolean = false) = PeerUi(
            id = o.optString("id", ip),
            ip = ip,
            name = o.optString("name").ifBlank { ip },
            platform = o.optString("platform"),
            port = o.optInt("port", Proto.TCP_PORT).takeIf { it > 0 } ?: Proto.TCP_PORT,
            linkType = o.optString("linkType", "unknown"),
            linkMbps = o.optInt("linkMbps"),
            linkDesc = o.optString("linkDesc"),
            lastSeen = System.currentTimeMillis(),
            manual = manual,
        )
    }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<Application>()

    val peers = mutableStateListOf<PeerUi>()
    var selectedKey by mutableStateOf<String?>(null)

    var localLink by mutableStateOf(LinkSnap.UNKNOWN)
    var serverStatus by mutableStateOf("")
    var discoveryStatus by mutableStateOf("")
    var activity by mutableStateOf("")

    var seconds by mutableStateOf(10)
    var streams by mutableStateOf(1)
    var location by mutableStateOf("")

    var running by mutableStateOf(false)
    var phase by mutableStateOf("")
    var liveMbps by mutableStateOf(0.0)
    var livePhase by mutableStateOf("")
    val downPts = mutableStateListOf<Pair<Double, Double>>()
    val upPts = mutableStateListOf<Pair<Double, Double>>()
    var result by mutableStateOf<TestResult?>(null)
    var error by mutableStateOf<String?>(null)
    var testTarget by mutableStateOf<PeerUi?>(null)

    val history = mutableStateListOf<TestResult>()

    private val discovery: Discovery
    private val server: TestServer
    private var testJob: Job? = null

    init {
        try {
            val pm = ctx.packageManager
            @Suppress("DEPRECATION")
            Proto.appVersion = pm.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0.0"
        } catch (ignored: Exception) {
        }
        history.addAll(History.load(ctx))

        discovery = Discovery(ctx, viewModelScope) { json, ip ->
            viewModelScope.launch(Dispatchers.Main) { onPeer(json, ip) }
        }
        server = TestServer(ctx, viewModelScope) { a ->
            viewModelScope.launch(Dispatchers.Main) { activity = a }
        }
        server.start()
        discovery.start()
        serverStatus = server.status
        discoveryStatus = discovery.status

        viewModelScope.launch {
            var tick = 0
            while (true) {
                if (tick % 5 == 0) localLink = withContext(Dispatchers.IO) { LinkInfo.current(ctx) }
                val now = System.currentTimeMillis()
                peers.removeAll { !it.manual && now - it.lastSeen > 8000 && !(running && it.key == testTarget?.key) }
                tick++
                delay(1000)
            }
        }
    }

    val selected: PeerUi? get() = peers.firstOrNull { it.key == selectedKey }

    private fun onPeer(json: JSONObject, ip: String) {
        val p = PeerUi.from(json, ip)
        val idx = peers.indexOfFirst { it.key == p.key || (it.manual && it.ip == ip) }
        if (idx >= 0) {
            val wasManual = peers[idx].manual
            if (selectedKey == peers[idx].key) selectedKey = p.key
            peers[idx] = p.copy(manual = wasManual)
        } else {
            val at = peers.indexOfFirst { it.name.lowercase() > p.name.lowercase() }.let { if (it < 0) peers.size else it }
            peers.add(at, p)
        }
    }

    fun refresh() = discovery.probe()

    fun addByIp(ip: String, onDone: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val info = SpeedTest.info(ip.trim())
                val p = PeerUi.from(info, ip.trim(), manual = true)
                val idx = peers.indexOfFirst { it.ip == p.ip }
                if (idx >= 0) peers[idx] = p else peers.add(0, p)
                selectedKey = p.key
                onDone(null)
            } catch (e: Exception) {
                onDone(e.message ?: "Couldn't reach $ip")
            }
        }
    }

    fun runTest() {
        val peer = selected ?: return
        if (running) return
        testTarget = peer
        running = true
        error = null
        result = null
        downPts.clear()
        upPts.clear()
        liveMbps = 0.0
        phase = "Connecting…"
        testJob = viewModelScope.launch {
            try {
                val r = SpeedTest.run(ctx, peer.ip, peer.port, seconds, streams, location.trim()) { p ->
                    viewModelScope.launch(Dispatchers.Main) { onProgress(p) }
                }
                result = r
                history.add(0, r)
                withContext(Dispatchers.IO) { History.save(ctx, history.toList()) }
                phase = "Finished"
            } catch (e: CancellationException) {
                phase = "Stopped"
            } catch (e: Exception) {
                phase = "Test failed"
                error = e.message ?: e.toString()
            } finally {
                running = false
                liveMbps = 0.0
            }
        }
    }

    private fun onProgress(p: Progress) {
        if (!running) return
        when (p.phase) {
            "Connecting" -> phase = "Connecting…"
            "Latency" -> phase = "Measuring latency… ${(p.fraction * 100).toInt()}%"
            "Download", "Upload" -> {
                phase = if (p.phase == "Download") "Download (other device → this one) · ${"%.1f".format(p.elapsed)}s"
                else "Upload (this device → other one) · ${"%.1f".format(p.elapsed)}s"
                liveMbps = p.mbps
                livePhase = p.phase
                (if (p.phase == "Download") downPts else upPts).add(p.elapsed to p.mbps)
            }
        }
    }

    fun stop() {
        testJob?.cancel()
    }

    fun exportCsv(uri: Uri, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val msg = withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(History.toCsv(history.toList()).toByteArray()) }
                    "Exported ${history.size} results"
                } catch (e: Exception) {
                    "Export failed: ${e.message}"
                }
            }
            onDone(msg)
        }
    }

    fun clearHistory() {
        history.clear()
        viewModelScope.launch(Dispatchers.IO) { History.save(ctx, emptyList()) }
    }

    val deviceName: String get() = Proto.deviceName(ctx)
    val model: String get() = "${Build.MANUFACTURER} ${Build.MODEL}"

    override fun onCleared() {
        discovery.stop()
        server.stop()
        super.onCleared()
    }
}
