package mg.kajypay.app

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Un paiement tel que renvoye par l'API. */
data class Tx(
    val operator: String,
    val amount: Long,
    val senderName: String?,
    val senderMsisdn: String?,
    val reference: String,
    val status: String,
    val txTime: String?
)

data class Stats(
    val todayCount: Int,
    val todayAmount: Long,
    val allCount: Int,
    val allAmount: Long
)

object Api {
    private const val TIMEOUT_MS = 15000

    private fun get(ctx: Context, path: String): String {
        val base = Config.serverUrl(ctx)
        val key = Config.apiKey(ctx)
        require(base.isNotEmpty() && key.isNotEmpty()) { "Configuration manquante" }
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$base$path").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $key")
            }
            val code = conn.responseCode
            if (code == 401) throw RuntimeException("Cle API invalide")
            if (code !in 200..299) throw RuntimeException("Erreur serveur ($code)")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn?.disconnect()
        }
    }

    /** Totaux du jour + globaux pour l'ecran d'accueil. */
    fun fetchStats(ctx: Context): Stats {
        val o = JSONObject(get(ctx, "/stats"))
        val today = o.optJSONObject("today")
        val all = o.optJSONObject("all_time")
        return Stats(
            todayCount = today?.optInt("count") ?: 0,
            todayAmount = today?.optLong("amount") ?: 0L,
            allCount = all?.optInt("count") ?: 0,
            allAmount = all?.optLong("amount") ?: 0L
        )
    }

    /** Teste la connexion : GET / -> true si 2xx. */
    fun ping(ctx: Context): Boolean {
        val base = Config.serverUrl(ctx)
        if (base.isEmpty()) return false
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$base/").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
            }
            conn.responseCode in 200..299
        } catch (_: Exception) { false } finally { conn?.disconnect() }
    }

    /** Recupere les derniers paiements. Lance une Exception si echec. */
    fun fetchTransactions(ctx: Context, limit: Int = 50): List<Tx> {
        val base = Config.serverUrl(ctx)
        val key = Config.apiKey(ctx)
        require(base.isNotEmpty() && key.isNotEmpty()) { "Configuration manquante" }

        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$base/transactions?limit=$limit").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $key")
            }
            val code = conn.responseCode
            if (code == 401) throw RuntimeException("Cle API invalide")
            if (code !in 200..299) throw RuntimeException("Erreur serveur ($code)")

            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONObject(text).getJSONArray("items")
            val out = ArrayList<Tx>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                fun str(k: String): String? =
                    if (o.isNull(k)) null else o.optString(k).takeIf { it.isNotEmpty() }
                out.add(
                    Tx(
                        operator = o.optString("operator"),
                        amount = o.optLong("amount"),
                        senderName = str("sender_name"),
                        senderMsisdn = str("sender_msisdn"),
                        reference = o.optString("reference"),
                        status = o.optString("status", "UNUSED"),
                        txTime = str("tx_time")
                    )
                )
            }
            return out
        } finally {
            conn?.disconnect()
        }
    }
}
