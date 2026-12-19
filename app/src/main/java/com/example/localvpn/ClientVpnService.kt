package com.example.localvpn

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import hev.htproxy.TProxyService
import java.io.File

class ClientVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") { stop(); return START_NOT_STICKY }
        val ip = intent?.getStringExtra("ip") ?: return START_NOT_STICKY
        val port = Socks5Server.PORT

        tun = Builder()
            .setSession("LocalVPN")
            .setMtu(8500)
            .addAddress("198.18.0.1", 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("8.8.8.8")
            .addDisallowedApplication(packageName) // cegah loop
            .establish() ?: return START_NOT_STICKY

        val cfg = File(cacheDir, "tproxy.yml")
        cfg.writeText("""
            tunnel:
              mtu: 8500
              ipv4: 198.18.0.1
            socks5:
              port: $port
              address: $ip
              udp: 'udp'
            misc:
              log-level: warn
        """.trimIndent())
        TProxyService.TProxyStartService(cfg.absolutePath, tun!!.fd)
        return START_STICKY
    }

    private fun stop() {
        try { TProxyService.TProxyStopService() } catch (_: Throwable) {}
        tun?.close(); tun = null
        stopSelf()
    }

    override fun onDestroy() { stop(); super.onDestroy() }
}
