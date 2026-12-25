package com.nex.log

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.*
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val blue = Color.parseColor("#3B82F6")
    private val ink = Color.parseColor("#0F1B33")
    private val line = Color.parseColor("#D3E1F8")
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private val tabNames = listOf("Log", "Crash", "ANR & Sistem")
    private val levels = listOf("V", "D", "I", "W", "E", "F")
    private var tab = 0
    private var level = "V"
    private var uid = -1
    private var pkg = ""
    private var query = ""
    private var live = true
    private var loading = false
    private var visible = false
    private var all = listOf<String>()
    private var shown = listOf<String>()

    private lateinit var status: TextView
    private lateinit var list: ListView
    private lateinit var adapter: ArrayAdapter<String>
    private val tabs = mutableListOf<TextView>()

    private val onBinder = Shizuku.OnBinderReceivedListener { load() }
    private val onDead = Shizuku.OnBinderDeadListener { load() }
    private val onPermission = Shizuku.OnRequestPermissionResultListener { _, _ -> load() }

    private val ticker = object : Runnable {
        override fun run() {
            if (live && tab == 0) load()
            ui.postDelayed(this, 2000)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun box(fill: Int) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(12).toFloat(); setStroke(dp(1), line)
    }

    private fun chip(label: String, click: (TextView) -> Unit) = TextView(this).apply {
        text = label; gravity = Gravity.CENTER; textSize = 13f; setTextColor(ink)
        setPadding(dp(8), dp(10), dp(8), dp(10)); background = box(Color.WHITE)
        setOnClickListener { click(this) }
    }

    private fun row(views: List<View>) = LinearLayout(this).apply {
        views.forEach {
            addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(i.left + dp(10), i.top + dp(8), i.right + dp(10), i.bottom)
            insets
        }
        root.addView(TextView(this).apply {
            text = "Nex Log"; textSize = 22f; setTypeface(null, Typeface.BOLD); setTextColor(ink)
        })
        status = chip("") { requestShizuku() }
        root.addView(row(listOf(status)))
        tabNames.forEachIndexed { i, name -> tabs.add(chip(name) { selectTab(i) }) }
        root.addView(row(tabs))

        root.addView(EditText(this).apply {
            hint = "Cari teks / tag"; isSingleLine = true; textSize = 14f
            setPadding(dp(12), dp(10), dp(12), dp(10)); background = box(Color.WHITE)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s.toString(); filter() }
            })
        })

        root.addView(row(listOf(
            chip("Aplikasi") { pickApp(it) },
            chip("Level: V") { b ->
                AlertDialog.Builder(this).setItems(levels.toTypedArray()) { _, i ->
                    level = levels[i]; b.text = "Level: $level"; load()
                }.show()
            },
            chip("Jeda") { live = !live; it.text = if (live) "Jeda" else "Lanjut" }
        )))
        root.addView(row(listOf(
            chip("Muat ulang") { load() },
            chip("Simpan") { save() },
            chip("Hapus") { clearLog() }
        )))

        adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, mutableListOf()) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val t = super.getView(position, convertView, parent) as TextView
                val s = getItem(position) ?: ""
                val l = Regex(" ([VDIWEF]) ").find(s)?.groupValues?.get(1)
                t.typeface = Typeface.MONOSPACE; t.textSize = 11f; t.minHeight = 0; t.minimumHeight = 0
                t.setPadding(dp(8), dp(4), dp(8), dp(4))
                t.setTextColor(when {
                    l == "E" || l == "F" || "Exception" in s -> Color.parseColor("#D32F2F")
                    l == "W" -> Color.parseColor("#B45309")
                    l == "I" -> Color.parseColor("#2563EB")
                    else -> ink
                })
                return t
            }
        }
        list = ListView(this).apply { background = box(Color.WHITE); divider = null; clipToOutline = true }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, i, _ ->
            val s = adapter.getItem(i) ?: return@setOnItemClickListener
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("log", s))
            toast("Baris disalin")
        }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        Shizuku.addBinderReceivedListenerSticky(onBinder)
        Shizuku.addBinderDeadListener(onDead)
        Shizuku.addRequestPermissionResultListener(onPermission)
        selectTab(0)
    }

    override fun onResume() { super.onResume(); visible = true; ui.post(ticker) }
    override fun onPause() { visible = false; ui.removeCallbacks(ticker); super.onPause() }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(onBinder)
        Shizuku.removeBinderDeadListener(onDead)
        Shizuku.removeRequestPermissionResultListener(onPermission)
        io.shutdownNow()
        super.onDestroy()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun ready() = Shizuku.pingBinder() &&
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    private fun requestShizuku() {
        if (!Shizuku.pingBinder()) toast("Jalankan aplikasi Shizuku dulu")
        else if (!ready()) Shizuku.requestPermission(1)
        else load()
    }

    private fun shell(cmd: String): String {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", "($cmd) 2>&1"), null, null) as Process
        return try { p.inputStream.bufferedReader().readText() } finally { p.destroy() }
    }

    private fun selectTab(i: Int) {
        tab = i
        tabs.forEachIndexed { n, t ->
            t.background = box(if (n == i) blue else Color.WHITE)
            t.setTextColor(if (n == i) Color.WHITE else ink)
        }
        all = emptyList(); filter(); load()
    }

    private fun load() {
        if (!ready()) {
            status.text = if (Shizuku.pingBinder()) "Shizuku: ketuk untuk beri izin" else "Shizuku belum berjalan"
            return
        }
        status.text = "Shizuku aktif" + if (pkg.isEmpty()) "" else " • $pkg"
        if (loading) return
        loading = true
        val t = tab
        val lv = level
        val u = uid
        val app = pkg
        val byUid = if (u >= 0) "--uid=$u" else ""
        io.execute {
            val result = try {
                when (t) {
                    0 -> shell("logcat -d -v threadtime -t 2000 $byUid '*:$lv'").lines()
                    1 -> shell("logcat -d -b crash -v threadtime $byUid | tail -n 3000").lines()
                    else -> {
                        val raw = shell("for t in data_app_crash data_app_native_crash data_app_anr system_app_crash system_app_anr system_server_crash; do dumpsys dropbox --print \$t; done")
                        raw.split("========================================")
                            .filter { app.isEmpty() || app in it }
                            .flatMap { it.lines() }.takeLast(3000)
                    }
                }
            } catch (e: Exception) {
                listOf("Gagal membaca log: ${e.cause ?: e}")
            }
            ui.post {
                loading = false
                if (t == tab && lv == level && u == uid) {
                    all = result.filter { it.isNotBlank() }
                    filter()
                } else if (visible) load()
            }
        }
    }

    private fun filter() {
        val atEnd = list.lastVisiblePosition >= adapter.count - 2
        shown = if (query.isEmpty()) all else all.filter { it.contains(query, true) }
        adapter.setNotifyOnChange(false)
        adapter.clear()
        adapter.addAll(shown)
        adapter.notifyDataSetChanged()
        if (atEnd && shown.isNotEmpty()) list.setSelection(shown.size - 1)
    }

    private fun pickApp(button: TextView) {
        val apps = packageManager.getInstalledApplications(0)
            .map { Triple(it.loadLabel(packageManager).toString(), it.packageName, it.uid) }
            .sortedBy { it.first.lowercase() }
        val names = arrayOf("Semua aplikasi") + apps.map { "${it.first}\n${it.second}" }
        AlertDialog.Builder(this).setTitle("Pilih aplikasi").setItems(names) { _, i ->
            val a = if (i == 0) null else apps[i - 1]
            uid = a?.third ?: -1
            pkg = a?.second ?: ""
            button.text = a?.first ?: "Aplikasi"
            all = emptyList(); filter(); load()
        }.show()
    }

    private fun clearLog() {
        if (!ready()) return requestShizuku()
        if (tab == 2) return toast("Riwayat ANR/sistem tidak bisa dihapus")
        val cmd = if (tab == 1) "logcat -b crash -c" else "logcat -c"
        AlertDialog.Builder(this).setMessage("Hapus buffer log perangkat?")
            .setPositiveButton("Hapus") { _, _ ->
                io.execute {
                    try { shell(cmd) } catch (_: Exception) {}
                    ui.post { all = emptyList(); filter(); load() }
                }
            }.setNegativeButton("Batal", null).show()
    }

    private var pending = ""

    private fun save() {
        if (shown.isEmpty()) return toast("Belum ada log")
        pending = shown.joinToString("\n")
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
            .putExtra(Intent.EXTRA_TITLE, "nexlog_${System.currentTimeMillis()}.txt"), 2)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val target: Uri = data?.data ?: return
        if (requestCode != 2 || resultCode != RESULT_OK) return
        try {
            contentResolver.openOutputStream(target)?.use { it.write(pending.toByteArray()) }
            toast("Log disimpan")
        } catch (e: Exception) {
            toast("Gagal menyimpan")
        }
    }
}
