package com.example.localvpn

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import android.widget.*
import java.io.File

class MainActivity : Activity() {
    private lateinit var ipInput: EditText
    private lateinit var status: TextView
    private var isServer = true
    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { status.text = i.getStringExtra("t") }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val prefs = getSharedPreferences("p", MODE_PRIVATE)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }

        val modes = RadioGroup(this).apply {
            addView(RadioButton(context).apply { text = "Server (hp 1)"; id = 1; isChecked = true })
            addView(RadioButton(context).apply { text = "Client (hp 2)"; id = 2 })
        }
        ipInput = EditText(this).apply {
            hint = "IP hp server, mis. 192.168.1.5"
            setText(prefs.getString("ip", ""))
            visibility = View.GONE
        }
        status = TextView(this).apply {
            text = "IP hp ini: ${wifiIp()}  |  port ${Socks5Server.PORT}"
            setTextIsSelectable(true)
        }
        val crash = File(filesDir, "crash.txt")
        if (crash.exists()) { status.text = "CRASH terakhir:\n" + crash.readText(); crash.delete() }

        val start = Button(this).apply { text = "Start" }
        val stop = Button(this).apply { text = "Stop" }

        modes.setOnCheckedChangeListener { _, id ->
            isServer = id == 1
            ipInput.visibility = if (isServer) View.GONE else View.VISIBLE
        }
        start.setOnClickListener {
            if (isServer) startServer()
            else {
                val ip = ipInput.text.toString().trim()
                if (ip.isEmpty()) { Toast.makeText(this, "Isi IP dulu", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                prefs.edit().putString("ip", ip).apply()
                startClient()
            }
        }
        stop.setOnClickListener {
            if (isServer) stopService(Intent(this, ServerService::class.java))
            else stopService(Intent(this, ClientVpnService::class.java))
            status.text = "Stop"
        }
        listOf(modes, ipInput, start, stop, status).forEach { root.addView(it) }
        setContentView(root)
        registerReceiver(rx, IntentFilter(Status.ACTION))
    }

    override fun onDestroy() { try { unregisterReceiver(rx) } catch (_: Exception) {}; super.onDestroy() }

    private fun startServer() {
        try {
            val i = Intent(this, ServerService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            status.text = "Starting di ${wifiIp()}:${Socks5Server.PORT} ..."
        } catch (e: Throwable) { status.text = "Error: $e" }
    }

    private fun startClient() {
        try {
            val prep = VpnService.prepare(this)
            if (prep != null) startActivityForResult(prep, 100) else launchClient()
        } catch (e: Throwable) { status.text = "Error: $e" }
    }

    override fun onActivityResult(req: Int, res: Int, d: Intent?) {
        if (req == 100 && res == RESULT_OK) launchClient()
    }

    private fun launchClient() {
        try {
            startService(Intent(this, ClientVpnService::class.java).putExtra("ip", ipInput.text.toString().trim()))
            status.text = "Connecting ..."
        } catch (e: Throwable) { status.text = "Error: $e" }
    }

    @Suppress("DEPRECATION")
    private fun wifiIp(): String {
        val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        return Formatter.formatIpAddress(wm.connectionInfo.ipAddress)
    }
}
