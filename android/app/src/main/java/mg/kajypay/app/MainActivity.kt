package mg.kajypay.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mg.kajypay.app.databinding.ActivityMainBinding
import mg.kajypay.app.databinding.SheetTransactionBinding
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private val adapter = TransactionAdapter { showDetail(it) }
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

        // --- Paiements ---
        b.pageHistory.recycler.layoutManager = LinearLayoutManager(this)
        b.pageHistory.recycler.adapter = adapter
        b.pageHistory.swipe.setOnRefreshListener { loadData() }
        b.pageHistory.chipStatus.setOnCheckedStateChangeListener { _, _ -> applyFilters() }
        b.pageHistory.chipOp.setOnCheckedStateChangeListener { _, _ -> applyFilters() }
        b.pageHistory.chipDate.setOnCheckedStateChangeListener { _, _ -> applyFilters() }
        b.pageHistory.edSearch.doAfterTextChanged { applyFilters() }

        // --- Reglages ---
        b.pageSettings.edUrl.setText(Config.serverUrl(this))
        b.pageSettings.edKey.setText(Config.apiKey(this))
        b.pageSettings.edDevice.setText(Config.deviceId(this))
        b.pageSettings.swMvola.isChecked = Config.opEnabled(this, "mvola")
        b.pageSettings.swAirtel.isChecked = Config.opEnabled(this, "airtel")
        b.pageSettings.swOrange.isChecked = Config.opEnabled(this, "orange")
        b.pageSettings.swNotify.isChecked = Config.notifyEnabled(this)
        b.pageSettings.swMvola.setOnCheckedChangeListener { _, on -> Config.setOpEnabled(this, "mvola", on) }
        b.pageSettings.swAirtel.setOnCheckedChangeListener { _, on -> Config.setOpEnabled(this, "airtel", on) }
        b.pageSettings.swOrange.setOnCheckedChangeListener { _, on -> Config.setOpEnabled(this, "orange", on) }
        b.pageSettings.swNotify.setOnCheckedChangeListener { _, on -> Config.setNotifyEnabled(this, on) }
        b.pageSettings.btnSave.setOnClickListener {
            saveConfig()
            Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_SHORT).show()
            ensureServiceRunning()
            refreshStatus()
            loadData()
        }
        b.pageSettings.btnTest.setOnClickListener { testConnection() }
        b.pageSettings.txtVersion.text = getString(R.string.about_version,
            try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "?" })
        b.pageSettings.btnGithubSettings.setOnClickListener { openGithub() }

        // --- Docs API ---
        Docs.populate(this, b.pageDocs.docsContainer)
        b.pageDocs.btnGithub.setOnClickListener { openGithub() }

        // --- Tableau de bord ---
        b.pageDashboard.btnPermission.setOnClickListener {
            reqSms.launch(Manifest.permission.RECEIVE_SMS)
        }
        b.pageDashboard.btnBattery.setOnClickListener { requestIgnoreBattery() }
        b.pageDashboard.btnSeeAll.setOnClickListener {
            b.bottomNav.selectedItemId = R.id.nav_history
        }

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
        if (Config.isConfigured(this)) loadData()
    }

    // ---------- Navigation ----------
    private fun showPage(id: Int) {
        b.pageDashboard.root.visibility = if (id == R.id.nav_dashboard) View.VISIBLE else View.GONE
        b.pageHistory.root.visibility = if (id == R.id.nav_history) View.VISIBLE else View.GONE
        b.pageDocs.root.visibility = if (id == R.id.nav_docs) View.VISIBLE else View.GONE
        b.pageSettings.root.visibility = if (id == R.id.nav_settings) View.VISIBLE else View.GONE
        b.toolbar.title = getString(when (id) {
            R.id.nav_history -> R.string.nav_history
            R.id.nav_docs -> R.string.docs_title
            R.id.nav_settings -> R.string.nav_settings
            else -> R.string.app_name
        })
        if (id == R.id.nav_docs) Docs.populate(this, b.pageDocs.docsContainer)
    }

    private fun saveConfig() {
        Config.save(this,
            b.pageSettings.edUrl.text.toString(),
            b.pageSettings.edKey.text.toString(),
            b.pageSettings.edDevice.text.toString())
    }

    private fun openGithub() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Docs.GITHUB_URL)))
        } catch (_: Exception) { }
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
            val daily = try { Api.fetchDaily(applicationContext, 7) } catch (_: Exception) { null }
            withContext(Dispatchers.Main) {
                if (stats != null) {
                    b.pageDashboard.txtTodayAmount.text =
                        getString(R.string.amount_ar, nf.format(stats.todayAmount))
                    b.pageDashboard.txtTodayCount.text =
                        getString(R.string.payments_count, stats.todayCount)
                    b.pageDashboard.txtTotalAmount.text =
                        getString(R.string.amount_ar, nf.format(stats.allAmount))
                    b.pageDashboard.txtTotalCount.text =
                        getString(R.string.payments_count, stats.allCount)
                }
                if (daily != null) renderChart(daily)
            }
        }
    }

    private fun renderChart(daily: List<DayStat>) {
        // 7 derniers jours : complete les jours sans paiement avec 0
        val byDate = daily.associateBy { it.date }
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val labelFmt = SimpleDateFormat("EEE", Locale.FRANCE)
        val labels = ArrayList<String>(7)
        val values = ArrayList<Long>(7)
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -6)
        repeat(7) {
            val key = dayFmt.format(cal.time)
            labels.add(labelFmt.format(cal.time).replaceFirstChar { c -> c.uppercase() }.take(3))
            values.add(byDate[key]?.amount ?: 0L)
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        b.pageDashboard.chart.setData(labels, values)
    }

    private fun renderRecent(list: List<Tx>) {
        val container: LinearLayout = b.pageDashboard.recentList
        container.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (t in list.take(5)) {
            val v = inflater.inflate(R.layout.item_recent, container, false)
            val color = ContextCompat.getColor(this, when (t.operator) {
                "TELMA_MVOLA" -> R.color.op_mvola
                "AIRTEL" -> R.color.op_airtel
                "ORANGE" -> R.color.op_orange
                else -> R.color.muted
            })
            v.findViewById<View>(R.id.rDot).background.setTint(color)
            v.findViewById<TextView>(R.id.rWho).text =
                t.senderName ?: t.senderMsisdn ?: getString(R.string.unknown_sender)
            v.findViewById<TextView>(R.id.rRef).text = "Ref ${t.reference}"
            v.findViewById<TextView>(R.id.rAmount).text = "+${nf.format(t.amount)} Ar"
            v.findViewById<TextView>(R.id.rTime).text =
                (t.txTime ?: t.createdAt)?.take(16)?.replace("T", " ") ?: ""
            v.setOnClickListener { showDetail(t) }
            container.addView(v)
        }
    }

    // ---------- Paiements : chargement + filtres ----------
    private fun loadData() {
        if (!Config.isConfigured(this)) { b.pageHistory.swipe.isRefreshing = false; return }
        b.pageHistory.swipe.isRefreshing = true
        refreshStats()
        io.launch {
            try {
                val list = Api.fetchTransactions(applicationContext, 200)
                withContext(Dispatchers.Main) {
                    allTx = list
                    applyFilters()
                    renderRecent(list)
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
        val minDate: String? = when {
            h.chDtToday.isChecked -> daysAgoIso(0)
            h.chDt7.isChecked -> daysAgoIso(6)
            h.chDt30.isChecked -> daysAgoIso(29)
            else -> null
        }
        val q = h.edSearch.text?.toString()?.trim()?.lowercase() ?: ""

        val filtered = allTx.filter { t ->
            (status == null || t.status == status) &&
                (op == null || t.operator == op) &&
                (minDate == null ||
                    ((t.txTime ?: t.createdAt ?: "").take(10) >= minDate)) &&
                (q.isEmpty() ||
                    t.reference.lowercase().contains(q) ||
                    (t.senderMsisdn ?: "").contains(q) ||
                    (t.senderName ?: "").lowercase().contains(q) ||
                    t.amount.toString().contains(q))
        }
        adapter.submit(filtered)
        h.txtCount.text = getString(R.string.payments_count, filtered.size)
        h.empty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun daysAgoIso(days: Int): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -days)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    // ---------- Detail d'une transaction ----------
    private fun showDetail(t: Tx) {
        val sheet = BottomSheetDialog(this)
        val sb = SheetTransactionBinding.inflate(layoutInflater)
        sb.dAmount.text = "+${nf.format(t.amount)} Ar"

        val opLabel = when (t.operator) {
            "TELMA_MVOLA" -> "MVola (Telma)"
            "AIRTEL" -> "Airtel Money"
            "ORANGE" -> "Orange Money"
            else -> t.operator
        }
        val rows = listOfNotNull(
            getString(R.string.detail_operator) to opLabel,
            getString(R.string.ref_label) to t.reference,
            t.senderName?.let { getString(R.string.detail_sender) to it },
            t.senderMsisdn?.let { getString(R.string.detail_number) to it },
            t.reason?.let { getString(R.string.detail_reason) to it },
            (getString(R.string.detail_balance) to "${nf.format(t.balance)} Ar")
                .takeIf { t.balance > 0 },
            (t.txTime ?: t.createdAt)?.let {
                getString(R.string.detail_date) to it.take(16).replace("T", " ")
            },
            getString(R.string.detail_status) to getString(
                if (t.status == "USED") R.string.status_used else R.string.status_received),
        )
        for ((label, value) in rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 10, 0, 10)
            }
            row.addView(TextView(this).apply {
                text = label
                setTextColor(ContextCompat.getColor(context, R.color.muted))
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(TextView(this).apply {
                text = value
                setTextColor(ContextCompat.getColor(context, R.color.text))
                textSize = 13f
            })
            sb.dRows.addView(row)
        }

        sb.dCopy.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("reference", t.reference))
            Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
            sheet.dismiss()
        }
        sheet.setContentView(sb.root)
        sheet.show()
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
