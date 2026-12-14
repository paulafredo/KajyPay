package mg.kajypay.app

import android.content.Context

/** Parametres stockes localement (SharedPreferences). */
object Config {
    private const val PREFS = "sms_payment_prefs"

    fun get(ctx: Context): android.content.SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun serverUrl(ctx: Context): String =
        get(ctx).getString("server_url", "")!!.trimEnd('/')

    fun apiKey(ctx: Context): String = get(ctx).getString("api_key", "")!!

    fun deviceId(ctx: Context): String = get(ctx).getString("device_id", "phone-01")!!

    fun save(ctx: Context, serverUrl: String, apiKey: String, deviceId: String) {
        get(ctx).edit()
            .putString("server_url", serverUrl.trim())
            .putString("api_key", apiKey.trim())
            .putString("device_id", deviceId.trim().ifEmpty { "phone-01" })
            .apply()
    }

    // --- Suivi local pour l'ecran d'etat ---
    fun recordSend(ctx: Context, ok: Boolean) {
        val p = get(ctx)
        val sent = p.getInt("count_sent", 0)
        val failed = p.getInt("count_failed", 0)
        p.edit()
            .putInt("count_sent", if (ok) sent + 1 else sent)
            .putInt("count_failed", if (ok) failed else failed + 1)
            .putLong("last_event_time", System.currentTimeMillis())
            .putBoolean("last_event_ok", ok)
            .apply()
    }

    fun countSent(ctx: Context) = get(ctx).getInt("count_sent", 0)
    fun countFailed(ctx: Context) = get(ctx).getInt("count_failed", 0)
    fun lastEventTime(ctx: Context) = get(ctx).getLong("last_event_time", 0L)
    fun lastEventOk(ctx: Context) = get(ctx).getBoolean("last_event_ok", false)

    fun isConfigured(ctx: Context) =
        serverUrl(ctx).isNotEmpty() && apiKey(ctx).isNotEmpty()

    // --- Notification a chaque paiement recu ---
    fun notifyEnabled(ctx: Context): Boolean = get(ctx).getBoolean("notify_payment", true)
    fun setNotifyEnabled(ctx: Context, on: Boolean) {
        get(ctx).edit().putBoolean("notify_payment", on).apply()
    }

    // --- Toggles par operateur (comme PayTrace : activable/desactivable) ---
    fun opEnabled(ctx: Context, op: String): Boolean =
        get(ctx).getBoolean("op_$op", true)  // tout actif par defaut

    fun setOpEnabled(ctx: Context, op: String, enabled: Boolean) {
        get(ctx).edit().putBoolean("op_$op", enabled).apply()
    }

    /** Expediteur SMS -> operateur. Les SMS d'autres expediteurs sont IGNORES
     *  -> aucune donnee consommee pour les SMS normaux. */
    private val SENDER_TO_OP = mapOf(
        "MVOLA" to "mvola",
        "AIRTELMONEY" to "airtel",
        "AIRTEL MONEY" to "airtel",
        "ORANGE MONEY" to "orange",
        "ORANGEMONEY" to "orange",
    )

    fun isPaymentSender(ctx: Context, sender: String?): Boolean {
        val s = sender?.trim()?.uppercase() ?: return false
        val op = SENDER_TO_OP[s] ?: return false
        return opEnabled(ctx, op)
    }
}
