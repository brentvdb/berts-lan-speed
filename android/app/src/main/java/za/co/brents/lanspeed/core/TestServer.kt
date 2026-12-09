package za.co.brents.lanspeed.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/** Answers info / echo / download / upload on TCP 47801 so other devices can test against this one. */
class TestServer(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val onActivity: (String) -> Unit,
) {
    private var server: ServerSocket? = null
    private var job: Job? = null
    var status = ""
        private set

    fun start() {
        try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(Proto.TCP_PORT), 16)
            server = ss
            status = "Test server on TCP ${Proto.TCP_PORT}"
            job = scope.launch(Dispatchers.IO) {
                while (!ss.isClosed) {
                    val c = try { ss.accept() } catch (ignored: Exception) { break }
                    Thread { handle(c) }.apply { isDaemon = true }.start()
                }
            }
        } catch (e: Exception) {
            status = "Test server failed: ${e.message}"
        }
    }

    private fun handle(c: Socket) {
        val who = c.inetAddress?.hostAddress ?: "?"
        try {
            c.use { sock ->
                sock.tcpNoDelay = true
                sock.soTimeout = 75_000
                val input = sock.getInputStream()
                val out = sock.getOutputStream()
                val header = try { JSONObject(Proto.readLine(input, 1024)) } catch (ignored: Exception) { return }
                val secs = header.optInt("seconds", 10).coerceIn(1, 60)
                when (header.optString("cmd")) {
                    "info" -> {
                        out.write(Proto.line(Proto.beacon(ctx, LinkInfo.current(ctx))))
                        out.flush()
                    }
                    "echo" -> {
                        onActivity("Latency test from $who")
                        val buf = ByteArray(4096)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            out.flush()
                        }
                    }
                    "download" -> {
                        onActivity("Sending data to $who (${secs}s)")
                        val end = System.nanoTime() + secs * 1_000_000_000L
                        val p = Proto.payload
                        while (System.nanoTime() < end) out.write(p)
                        out.flush()
                        sock.shutdownOutput()
                    }
                    "upload" -> {
                        onActivity("Receiving data from $who (${secs}s)")
                        val buf = ByteArray(Proto.CHUNK)
                        var total = 0L
                        val t0 = System.nanoTime()
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                        }
                        val ms = ((System.nanoTime() - t0) / 1_000_000).coerceAtLeast(1)
                        out.write(Proto.line(JSONObject().put("bytes", total).put("ms", ms)))
                        out.flush()
                    }
                }
            }
        } catch (ignored: Exception) {
        } finally {
            onActivity("")
        }
    }

    fun stop() {
        try { server?.close() } catch (ignored: Exception) {}
        job?.cancel()
    }
}
