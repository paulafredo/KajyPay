package mg.kajypay.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Service en avant-plan : affiche une notification permanente "Ecoute des
 * paiements active". But = empecher Android de tuer l'app pour que les SMS
 * soient toujours captes et envoyes immediatement.
 */
class PaymentService : Service() {

    companion object {
        const val CHANNEL_ID = "payment_listener"
        const val NOTIF_ID = 1001

        fun start(ctx: Context) {
            // try/catch : Android 15+ peut refuser un demarrage depuis le boot.
            // Pas grave : le SmsReceiver reveille l'app a chaque SMS de toute facon.
            try {
                val i = Intent(ctx, PaymentService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
                else ctx.startService(i)
            } catch (_: Exception) { }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIF_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Au demarrage du service, on vide la file d'attente si reseau dispo.
        Thread { Sender.flushQueue(applicationContext) }.start()
        return START_STICKY // redemarre si Android le tue
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID, getString(R.string.notif_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = getString(R.string.notif_channel_desc) }
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
}
