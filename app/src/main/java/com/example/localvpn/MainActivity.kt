package com.example.localvpn

import android.app.Activity
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.format.Formatter
import android.view.View
import android.widget.*
import java.io.File

class MainActivity : Activity() {
    private lateinit var ipInput: EditText
    private lateinit var passInput: EditText
    private lateinit var status: TextView
    private var isServer = false
    private var last = ""
    private var downloadId = -1L
    private val h = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            val t = Status.read(this@MainActivity)
            if (t != last) { last = t; status.text = t }
            h.postDelayed(this, 500)
        }
    }
    private val dlRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val id = i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id != downloadId) return
            try {
                Updater.install(this@MainActivity, id)
                Status.log(this@MainActivity, "[update] download selesai, buka installer ...")
            } catch (e: Throwable) { Status.log(this@MainActivity, "[update] gagal: $e") }
        }
    }

    /** Kalau proses :vpn mati mendadak pas hev jalan (crash native), ambil baris penting dari logcat. */
    private fun diagNativeCrash() {
        val marker = File(filesDir, "hev.marker")
        if (!marker.exists()) return
        val vpnAlive = File("/proc").listFiles()?.any { d ->
            d.name.toIntOrNull() != null &&
                try { File(d, "cmdline").readText().trim('\u0000') == "$packageName:vpn" } catch (_: Throwable) { false }
        } ?: false
        if (vpnAlive) return
        marker.delete()
        Thread {
            try {
                val p = ProcessBuilder("logcat", "-d", "-t", "800", "-v", "brief").redirectErrorStream(true).start()
                val keep = Regex("Fatal signal|SIGSEGV|SIGABRT|SIGILL|SIGBUS|libhev|hev-socks|backtrace|AndroidRuntime|FATAL|abort|tombstone",
                    RegexOption.IGNORE_CASE)
                val lines = p.inputStream.bufferedReader().readLines().filter { keep.containsMatchIn(it) }.takeLast(10)
                Status.log(this, "[diag] proses VPN mati mendadak. Logcat:\n" +
                    (if (lines.isEmpty()) "(kosong)" else lines.joinToString("\n") { it.take(150) }))
            } catch (e: Throwable) { Status.log(this, "[diag] gagal baca logcat: $e") }
        }.start()
    }

    @Suppress("DEPRECATION")
    private fun currentBuild(): Int =
        try { packageManager.getPackageInfo(packageName, 0).versionCode } catch (_: Throwable) { 0 }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val prefs = getSharedPreferences("p", MODE_PRIVATE)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }

        val modes = RadioGroup(this).apply {
            addView(RadioButton(context).apply { text = "Client (hp 2)"; id = 2; isChecked = true })
            addView(RadioButton(context).apply { text = "Server (hp 1) - proot SSH"; id = 1 })
        }
        val info = TextView(this).apply {
            text = "Build ${currentBuild()}  |  IP hp ini: ${wifiIp()}  |  SSH port ${ClientVpnService.SSH_PORT}"
        }
        ipInput = EditText(this).apply { hint = "IP hp server, mis. 192.168.1.5"; setText(prefs.getString("ip", "")) }
        passInput = EditText(this).apply {
            hint = "Password root SSH"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("pass", ""))
        }
        status = TextView(this).apply { setTextIsSelectable(true); textSize = 12f }

        val crash = File(filesDir, "crash.txt")
        if (crash.exists()) { Status.log(this, "CRASH JAVA terakhir:\n" + crash.readText()); crash.delete() }

        diagNativeCrash()

        val start = Button(this).apply { text = "Start" }
        val stop = Button(this).apply { text = "Stop" }
        val update = Button(this).apply { text = "Cek update" }

        fun refresh() { ipInput.visibility = if (isServer) View.GONE else View.VISIBLE }
        modes.setOnCheckedChangeListener { _, id -> isServer = id == 1; refresh() }
        refresh()

        start.setOnClickListener {
            val ip = ipInput.text.toString().trim()
            val pass = passInput.text.toString()
            if (pass.isEmpty()) { Toast.makeText(this, "Isi password SSH", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            if (!isServer && ip.isEmpty()) { Toast.makeText(this, "Isi IP dulu", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            prefs.edit().putString("ip", ip).putString("pass", pass).apply()
            if (isServer) startServer(pass) else startClient()
        }
        stop.setOnClickListener {
            if (isServer) stopService(Intent(this, ServerService::class.java))
            else stopService(Intent(this, ClientVpnService::class.java))
            Status.log(this, "Stop ditekan")
        }
        update.setOnClickListener {
            Status.log(this, "[update] cek versi terbaru ...")
            Thread {
                try {
                    val cur = currentBuild()
                    val info = Updater.latest()
                    if (info.build <= cur) {
                        Status.log(this, "[update] sudah versi terbaru (build $cur)")
                    } else {
                        Status.log(this, "[update] ada build ${info.build} (sekarang $cur), mengunduh ...")
                        downloadId = Updater.download(this, info)
                    }
                } catch (e: Throwable) { Status.log(this, "[update] gagal: $e") }
            }.start()
        }
        listOf(modes, info, ipInput, passInput, start, stop, update, status).forEach { root.addView(it) }
        setContentView(ScrollView(this).apply { addView(root) })
        registerReceiver(dlRx, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE))
    }

    override fun onDestroy() { try { unregisterReceiver(dlRx) } catch (_: Exception) {}; super.onDestroy() }
    override fun onResume() { super.onResume(); h.post(poll) }
    override fun onPause() { h.removeCallbacks(poll); super.onPause() }

    private fun startServer(pass: String) {
        try {
            Status.clear(this); Status.log(this, "Start server ditekan")
            val i = Intent(this, ServerService::class.java).putExtra("pass", pass)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (e: Throwable) { Status.log(this, "Error: $e") }
    }

    private fun startClient() {
        try {
            Status.clear(this); Status.log(this, "Start client ditekan")
            val prep = VpnService.prepare(this)
            if (prep != null) startActivityForResult(prep, 100) else launchClient()
        } catch (e: Throwable) { Status.log(this, "Error: $e") }
    }

    override fun onActivityResult(req: Int, res: Int, d: Intent?) {
        if (req == 100 && res == RESULT_OK) launchClient()
        else if (req == 100) Status.log(this, "Izin VPN ditolak")
    }

    private fun launchClient() {
        try {
            Status.log(this, "Izin VPN ok, start service client")
            startService(Intent(this, ClientVpnService::class.java)
                .putExtra("ip", ipInput.text.toString().trim())
                .putExtra("mode", "ssh")
                .putExtra("pass", passInput.text.toString()))
        } catch (e: Throwable) { Status.log(this, "Error: $e") }
    }

    @Suppress("DEPRECATION")
    private fun wifiIp(): String {
        val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        return Formatter.formatIpAddress(wm.connectionInfo.ipAddress)
    }
}
