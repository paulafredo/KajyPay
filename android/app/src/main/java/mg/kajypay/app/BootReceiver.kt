package mg.kajypay.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Au redemarrage du telephone, on renvoie les SMS restes en file d'attente. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext
        if (Config.isConfigured(app)) PaymentService.start(app)  // relance le service
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { Sender.flushQueue(app) }
            finally { pending.finish() }
        }
    }
}
