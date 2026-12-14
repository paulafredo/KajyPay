package mg.kajypay.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mg.kajypay.app.databinding.ActivityMainBinding
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private val adapter = TransactionAdapter()
    private val io = CoroutineScope(Dispatchers.IO)
    private val nf = NumberFormat.getInstance(Locale.FRANCE)

    private val reqSms =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshStatus() }

    private val reqNotif =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.recycler.layoutManager = LinearLayoutManager(this)
        b.recycler.adapter = adapter

        // Pre-remplissage config
        b.edUrl.setText(Config.serverUrl(this))
        b.edKey.setText(Config.apiKey(this))
        b.edDevice.setText(Config.deviceId(this))

        // Toggles operateurs (MVola / Airtel / Orange)
        b.swMvola.isChecked = Config.opEnabled(this, "mvola")
        b.swAirtel.isChecked = Config.opEnabled(this, "airtel")
        b.swOrange.isChecked = Config.opEnabled(this, "orange")
        b.swMvola.setOnCheckedChangeListener { _, on -> Config.setOpEnabled(this, "mvola", on) }
        b.swAirtel.setOnCheckedChangeListener { _, on -> Config.setOpEnabled(this, "airtel", on) }
        b.swOrange.setOnCheckedChangeListener { _, on -> Config.setOpEnabled(this, "orange", on) }

        b.btnToggleSettings.setOnClickListener {
            b.settingsCard.visibility =
                if (b.settingsCard.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        b.btnSave.setOnClickListener {
            saveConfig()
            Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_SHORT).show()
            ensureServiceRunning()
            refreshStatus()
            loadData()
        }

        b.btnTest.setOnClickListener { testConnection() }
        b.btnPermission.setOnClickListener { reqSms.launch(Manifest.permission.RECEIVE_SMS) }
        b.btnBattery.setOnClickListener { requestIgnoreBattery() }

        b.swipe.setOnRefreshListener { loadData() }

        askNotificationPermission()
        ensureServiceRunning()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        if (Config.isConfigured(this)) loadData()
    }

    private fun saveConfig() {
        Config.save(this, b.edUrl.text.toString(), b.edKey.text.toString(),
            b.edDevice.text.toString())
    }

    // ---------- Etat ----------
    private fun refreshStatus() {
        val sms = hasSms()
        val configured = Config.isConfigured(this)
        b.txtStatus.text = getString(when {
            !configured -> R.string.status_configure
            !sms -> R.string.status_no_sms
            else -> R.string.status_active
        })
        val last = Config.lastEventTime(this)
        val lastStr = if (last == 0L) getString(R.string.last_none)
        else SimpleDateFormat("dd/MM HH:mm", Locale.FRANCE).format(Date(last)) + " " +
            getString(if (Config.lastEventOk(this)) R.string.last_ok else R.string.last_fail)
        b.txtCounts.text = getString(R.string.counts_format,
            Config.countSent(this), Config.countFailed(this), lastStr)
    }

    // ---------- Donnees (liste + stats) ----------
    private fun loadData() {
        if (!Config.isConfigured(this)) { b.swipe.isRefreshing = false; return }
        b.swipe.isRefreshing = true
        io.launch {
            try {
                val list = Api.fetchTransactions(applicationContext, 50)
                val stats = try { Api.fetchStats(applicationContext) } catch (_: Exception) { null }
                withContext(Dispatchers.Main) {
                    adapter.submit(list)
                    b.empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                    if (stats != null) {
                        b.txtToday.text = getString(R.string.today_format,
                            nf.format(stats.todayAmount), stats.todayCount)
                        b.txtToday.visibility = View.VISIBLE
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity,
                        getString(R.string.toast_error, e.message ?: "?"),
                        Toast.LENGTH_LONG).show()
                }
            } finally {
                withContext(Dispatchers.Main) { b.swipe.isRefreshing = false }
            }
        }
    }

    private fun testConnection() {
        saveConfig()
        io.launch {
            val ok = Api.ping(applicationContext)
            withContext(Dispatchers.Main) {
                Toast.makeText(this@MainActivity,
                    if (ok) R.string.toast_conn_ok else R.string.toast_conn_fail,
                    Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---------- Permissions / service ----------
    private fun hasSms() = ContextCompat.checkSelfPermission(
        this, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
            reqNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBattery() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            try {
                startActivity(Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        } else {
            Toast.makeText(this, R.string.toast_battery_ok, Toast.LENGTH_SHORT).show()
        }
    }

    private fun ensureServiceRunning() {
        if (Config.isConfigured(this) && hasSms()) PaymentService.start(this)
    }
}
