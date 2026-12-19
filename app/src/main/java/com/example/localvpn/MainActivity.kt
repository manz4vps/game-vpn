package com.example.localvpn

import android.app.Activity
import android.content.Intent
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
    private val h = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            val t = Status.read(this@MainActivity)
            if (t != last) { last = t; status.text = t }
            h.postDelayed(this, 500)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val prefs = getSharedPreferences("p", MODE_PRIVATE)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }

        val modes = RadioGroup(this).apply {
            addView(RadioButton(context).apply { text = "Client (hp 2)"; id = 2; isChecked = true })
            addView(RadioButton(context).apply { text = "Server (hp 1) - proot SSH"; id = 1 })
        }
        val info = TextView(this).apply { text = "IP hp ini: ${wifiIp()}   |   SSH port ${ClientVpnService.SSH_PORT}" }
        ipInput = EditText(this).apply { hint = "IP hp server, mis. 192.168.1.5"; setText(prefs.getString("ip", "")) }
        passInput = EditText(this).apply {
            hint = "Password root SSH"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("pass", ""))
        }
        status = TextView(this).apply { setTextIsSelectable(true); textSize = 12f }

        val crash = File(filesDir, "crash.txt")
        if (crash.exists()) { Status.log(this, "CRASH JAVA terakhir:\n" + crash.readText()); crash.delete() }

        val start = Button(this).apply { text = "Start" }
        val stop = Button(this).apply { text = "Stop" }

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
        listOf(modes, info, ipInput, passInput, start, stop, status).forEach { root.addView(it) }
        setContentView(ScrollView(this).apply { addView(root) })
    }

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
