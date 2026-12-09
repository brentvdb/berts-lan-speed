package za.co.brents.lanspeed.core

import android.content.Context
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.InputStream
import java.util.UUID
import kotlin.random.Random

/** Shared protocol constants (see PROTOCOL.md). */
object Proto {
    const val APP = "berts-lan-speed"
    const val VERSION = 1
    const val UDP_PORT = 47800
    const val TCP_PORT = 47801
    const val CHUNK = 128 * 1024
    var appVersion = "1.0.0"

    val payload: ByteArray by lazy { Random.nextBytes(CHUNK) }

    @Volatile private var cachedId: String? = null

    fun deviceId(ctx: Context): String {
        cachedId?.let { return it }
        val prefs = ctx.getSharedPreferences("bls", Context.MODE_PRIVATE)
        val id = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().replace("-", "").also {
            prefs.edit().putString("device_id", it).apply()
        }
        cachedId = id
        return id
    }

    fun deviceName(ctx: Context): String {
        val n = try {
            Settings.Global.getString(ctx.contentResolver, "device_name")
        } catch (ignored: Exception) {
            null
        }
        return if (n.isNullOrBlank()) "${Build.MANUFACTURER} ${Build.MODEL}".trim() else n
    }

    fun beacon(ctx: Context, link: LinkSnap): JSONObject = JSONObject().apply {
        put("app", APP)
        put("v", VERSION)
        put("type", "beacon")
        put("id", deviceId(ctx))
        put("name", deviceName(ctx))
        put("platform", "android")
        put("port", TCP_PORT)
        put("appVersion", appVersion)
        put("linkType", link.type)
        put("linkMbps", link.mbps)
        put("linkDesc", link.desc)
    }

    fun probe(ctx: Context): JSONObject = JSONObject().apply {
        put("app", APP)
        put("v", VERSION)
        put("type", "probe")
        put("id", deviceId(ctx))
    }

    /** Reads one "\n"-terminated line byte by byte (never consumes payload bytes). */
    fun readLine(input: InputStream, max: Int = 8192): String {
        val buf = java.io.ByteArrayOutputStream()
        while (buf.size() < max) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) break
            buf.write(b)
        }
        return buf.toString("UTF-8")
    }

    fun line(obj: JSONObject): ByteArray = (obj.toString() + "\n").toByteArray(Charsets.UTF_8)
}
