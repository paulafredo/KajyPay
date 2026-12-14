package mg.kajypay.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Declenche a chaque SMS recu. Envoi IMMEDIAT au backend, uniquement pour les
 * SMS Mobile Money (les autres sont ignores -> zero donnee).
 */
class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        // Un SMS long arrive en plusieurs morceaux : on les regroupe par expediteur.
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val grouped = HashMap<String, StringBuilder>()
        var sender = ""
        for (m in messages) {
            sender = m.displayOriginatingAddress ?: m.originatingAddress ?: sender
            grouped.getOrPut(sender) { StringBuilder() }.append(m.messageBody ?: "")
        }

        for ((from, sb) in grouped) {
            if (!Config.isPaymentSender(context, from)) continue  // filtre : Mobile Money actives
            val body = sb.toString()
            val receivedAt = iso8601Now()

            // Travail reseau hors du thread principal (le receiver doit rendre la main vite)
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    Sender.sendOrQueue(context.applicationContext, from, body, receivedAt)
                } finally {
                    pending.finish()
                }
            }
        }
    }

    private fun iso8601Now(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }
}
