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
    private var allTx: List<Tx> = emptyList()

    private val reqSms =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshStatus() }

    private val reqNotif =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        // --- Liste des paiements ---
        b.pageHistory.recycler.layoutManager = LinearLayoutManager(this)
        b.pageHistory.recycler.adapter = adapter
        b.pageHistory.swipe.setOnRefreshListener { loadTransactions() }
        b.pageHistory.chipStatus.setOnCheckedStateChangeListener { _, _ -> applyFilters() }
        b.pageHistory.chipOp.setOnCheckedStateChangeListener { _, _ -> applyFilters() }

        // --- Reglages ---
        b.pageSettings.edUrl.setText(Config.serverUrl(this))
        b.pageSettings.edKey.setText(Config.apiKey(this))
        b.pageSettings.edDevice.setText(Config.deviceId(this))
        b.pageSettings.swMvola.isChecked = Config.opEnabled(this, "mvola")
        b.pageSettings.swAirtel.isChecked = Config.opEnabled(this, "airtel")
        b.pageSettings.swOrange.isChecked = Config.opEnabled(this, "orange")
        b.pageSettings.swMvola.setOnCheckedChangeListener { _, on -> Config.setOpEnabled(this, "mvola", on) }
        b.pageSettings.swAirtel.setOnCheckedChangeListener { _, on -> Config.setOpEnabled(this, "airtel", on) }
        b.pageSettings.swOrange.setOnCheckedChangeListener { _, on -> Config.setOpEnabled(this, "orange", on) }

        b.pageSettings.btnSave.setOnClickListener {
            saveConfig()
            Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_SHORT).show()
            ensureServiceRunning()
            refreshStatus()
            loadTransactions()
        }
        b.pageSettings.btnTest.setOnClickListener { testConnection() }

        // --- Tableau de bord ---
        b.pageDashboard.btnPermission.setOnClickListener {
            reqSms.launch(Manifest.permission.RECEIVE_SMS)
        }
        b.pageDashboard.btnBattery.setOnClickListener { requestIgnoreBattery() }

        // --- Navigation ---
        b.bottomNav.setOnItemSelectedListener { item ->
            showPage(item.itemId); true
        }
        showPage(R.id.nav_dashboard)

        askNotificationPermission()
        ensureServiceRunning()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        if (Config.isConfigured(this)) loadTransactions()
    }

    // ---------- Navigation ----------
    private fun showPage(id: Int) {
        b.pageDashboard.root.visibility = if (id == R.id.nav_dashboard) View.VISIBLE else View.GONE
        b.pageHistory.root.visibility = if (id == R.id.nav_history) View.VISIBLE else View.GONE
        b.pageSettings.root.visibility = if (id == R.id.nav_settings) View.VISIBLE else View.GONE
        b.toolbar.title = getString(when (id) {
            R.id.nav_history -> R.string.nav_history
            R.id.nav_settings -> R.string.nav_settings
            else -> R.string.app_name
        })
    }

    private fun saveConfig() {
        Config.save(this,
            b.pageSettings.edUrl.text.toString(),
            b.pageSettings.edKey.text.toString(),
            b.pageSettings.edDevice.text.toString())
    }

    // ---------- Tableau de bord ----------
    private fun refreshStatus() {
        val sms = hasSms()
        val configured = Config.isConfigured(this)
        val active = configured && sms
        b.pageDashboard.txtStatus.text = getString(when {
            !configured -> R.string.status_configure
            !sms -> R.string.status_no_sms
            else -> R.string.status_active
        })
        b.pageDashboard.statusDot.background.setTint(
            ContextCompat.getColor(this, if (active) R.color.ok else R.color.warn))

        val last = Config.lastEventTime(this)
        val lastStr = if (last == 0L) getString(R.string.last_none)
        else SimpleDateFormat("dd/MM HH:mm", Locale.FRANCE).format(Date(last)) + " " +
            getString(if (Config.lastEventOk(this)) R.string.last_ok else R.string.last_fail)
        b.pageDashboard.txtCounts.text = getString(R.string.counts_format,
            Config.countSent(this), Config.countFailed(this), lastStr)
    }

    private fun refreshStats() {
        io.launch {
            val stats = try { Api.fetchStats(applicationContext) } catch (_: Exception) { null }
            if (stats != null) withContext(Dispatchers.Main) {
                b.pageDashboard.txtTodayAmount.text =
                    getString(R.string.amount_ar, nf.format(stats.todayAmount))
                b.pageDashboard.txtTodayCount.text =
                    getString(R.string.payments_count, stats.todayCount)
                b.pageDashboard.txtTotalAmount.text =
                    getString(R.string.amount_ar, nf.format(stats.allAmount))
                b.pageDashboard.txtTotalCount.text =
                    getString(R.string.payments_count, stats.allCount)
            }
        }
    }

    // ---------- Paiements ----------
    private fun loadTransactions() {
        if (!Config.isConfigured(this)) { b.pageHistory.swipe.isRefreshing = false; return }
        b.pageHistory.swipe.isRefreshing = true
        refreshStats()
        io.launch {
            try {
                val list = Api.fetchTransactions(applicationContext, 100)
                withContext(Dispatchers.Main) {
                    allTx = list
                    applyFilters()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity,
                        getString(R.string.toast_error, e.message ?: "?"),
                        Toast.LENGTH_LONG).show()
                }
            } finally {
                withContext(Dispatchers.Main) { b.pageHistory.swipe.isRefreshing = false }
            }
        }
    }

    private fun applyFilters() {
        val h = b.pageHistory
        val status = when {
            h.chStUnused.isChecked -> "UNUSED"
            h.chStUsed.isChecked -> "USED"
            else -> null
        }
        val op = when {
            h.chOpMvola.isChecked -> "TELMA_MVOLA"
            h.chOpAirtel.isChecked -> "AIRTEL"
            h.chOpOrange.isChecked -> "ORANGE"
            else -> null
        }
        val filtered = allTx.filter {
            (status == null || it.status == status) && (op == null || it.operator == op)
        }
        adapter.submit(filtered)
        h.txtCount.text = getString(R.string.payments_count, filtered.size)
        h.empty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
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
