package mg.kajypay.app

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Envoi HTTP leger (HttpURLConnection, pas de librairie lourde).
 * - Payload JSON minimal -> peu de donnees consommees.
 * - File d'attente locale (fichier) : si pas de reseau, on reessaie plus tard.
 */
object Sender {
    private const val TAG = "SmsPayment"
    private const val QUEUE_FILE = "pending_queue.json"
    private const val TIMEOUT_MS = 15000

    /** Envoie un SMS au backend. Si echec, le met dans la file locale. */
    fun sendOrQueue(ctx: Context, sender: String, body: String, receivedAt: String) {
        val payload = JSONObject().apply {
            put("sender", sender)
            put("body", body)
            put("received_at", receivedAt)
            put("device_id", Config.deviceId(ctx))
        }
        val ok = post(ctx, payload)
        Config.recordSend(ctx, ok)
        if (!ok) {
            enqueue(ctx, payload)
        } else {
            flushQueue(ctx) // profite du reseau pour vider les anciens
        }
    }

    /** Un seul POST. true = succes (2xx). */
    private fun post(ctx: Context, payload: JSONObject): Boolean {
        val base = Config.serverUrl(ctx)
        val key = Config.apiKey(ctx)
        if (base.isEmpty() || key.isEmpty()) {
            Log.w(TAG, "Config manquante (URL/cle)")
            return false
        }
        var conn: HttpURLConnection? = null
        return try {
            val body = payload.toString()
            // Signature anti-falsification/anti-rejeu :
            // X-Signature = HMAC-SHA256(cle, "<timestamp>.<corps>")
            val ts = System.currentTimeMillis().toString()
            val sig = hmacSha256(key, "$ts.$body")

            conn = (URL("$base/webhook/sms").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $key")
                setRequestProperty("X-Timestamp", ts)
                setRequestProperty("X-Signature", sig)
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            Log.i(TAG, "POST webhook -> $code")
            if (code !in 200..299) return false
            // Comme PayTrace : succes seulement si le serveur repond success:true
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            JSONObject(text).optBoolean("success", false)
        } catch (e: Exception) {
            Log.w(TAG, "Echec envoi: ${e.message}")
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun hmacSha256(key: String, message: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    // ---------- File d'attente locale (fichier JSON) ----------
    @Synchronized
    private fun enqueue(ctx: Context, payload: JSONObject) {
        val arr = readQueue(ctx)
        arr.put(payload)
        writeQueue(ctx, arr)
    }

    @Synchronized
    fun flushQueue(ctx: Context) {
        val arr = readQueue(ctx)
        if (arr.length() == 0) return
        val remaining = JSONArray()
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            if (!post(ctx, item)) remaining.put(item) // garde ceux qui echouent encore
        }
        writeQueue(ctx, remaining)
    }

    private fun queueFile(ctx: Context) = File(ctx.filesDir, QUEUE_FILE)

    private fun readQueue(ctx: Context): JSONArray =
        try {
            val f = queueFile(ctx)
            if (f.exists()) JSONArray(f.readText()) else JSONArray()
        } catch (_: Exception) { JSONArray() }

    private fun writeQueue(ctx: Context, arr: JSONArray) {
        try { queueFile(ctx).writeText(arr.toString()) } catch (_: Exception) {}
    }
}
