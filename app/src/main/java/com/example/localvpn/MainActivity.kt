package com.example.localvpn

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import android.widget.*

class MainActivity : Activity() {
    private lateinit var ipInput: EditText
    private lateinit var status: TextView
    private var isServer = true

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
        status = TextView(this).apply { text = "IP hp ini: ${wifiIp()}  |  port ${Socks5Server.PORT}" }
        val start = Button(this).apply { text = "Start" }
        val stop = Button(this).apply { text = "Stop" }

        modes.setOnCheckedChangeListener { _, id ->
            isServer = id == 1
            ipInput.visibility = if (isServer) View.GONE else View.VISIBLE
        }
        start.setOnClickListener {
            if (isServer) startServer()
            else { prefs.edit().putString("ip", ipInput.text.toString().trim()).apply(); startClient() }
        }
        stop.setOnClickListener {
            stopService(Intent(this, ServerService::class.java))
            startService(Intent(this, ClientVpnService::class.java).setAction("STOP"))
            status.text = "Stop"
        }
        listOf(modes, ipInput, start, stop, status).forEach { root.addView(it) }
        setContentView(root)
    }

    private fun startServer() {
        val i = Intent(this, ServerService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        status.text = "Server jalan di ${wifiIp()}:${Socks5Server.PORT}"
    }

    private fun startClient() {
        val prep = VpnService.prepare(this)
        if (prep != null) startActivityForResult(prep, 100) else launchClient()
    }

    override fun onActivityResult(req: Int, res: Int, d: Intent?) {
        if (req == 100 && res == RESULT_OK) launchClient()
    }

    private fun launchClient() {
        startService(Intent(this, ClientVpnService::class.java)
            .putExtra("ip", ipInput.text.toString().trim()))
        status.text = "Connect ke ${ipInput.text}:${Socks5Server.PORT}"
    }

    @Suppress("DEPRECATION")
    private fun wifiIp(): String {
        val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        return Formatter.formatIpAddress(wm.connectionInfo.ipAddress)
    }
}
