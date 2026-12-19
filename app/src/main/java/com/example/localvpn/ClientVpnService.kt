package com.example.localvpn

import android.app.*
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import hev.htproxy.TProxyService
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** Jalan di proses terpisah (:vpn). Setelah stop, proses dimatikan biar hev bersih (restart aman). */
class ClientVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var started = false
    @Volatile private var running = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        val ip = intent?.getStringExtra("ip")?.trim().orEmpty()
        if (ip.isEmpty()) { Status.set(this, "IP kosong"); stopSelf(); return START_NOT_STICKY }
        try {
            teardown()
            val t = Builder()
                .setSession("LocalVPN")
                .setMtu(1500)
                .addAddress("198.18.0.1", 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("8.8.8.8")
                .addDisallowedApplication(packageName)
                .establish()
            if (t == null) { Status.set(this, "VPN gagal dibuat / izin ditolak"); stopSelf(); return START_NOT_STICKY }
            tun = t

            val cfg = File(cacheDir, "tproxy.yml")
            cfg.writeText(
                "tunnel:\n  mtu: 1500\n  ipv4: 198.18.0.1\n" +
                "socks5:\n  port: ${Socks5Server.PORT}\n  address: $ip\n  udp: 'udp'\n" +
                "misc:\n  log-level: warn\n"
            )
            TProxyService.TProxyStartService(cfg.absolutePath, t.fd)
            started = true
            try { startForeground(NOTIF_ID, buildNotif(ip, "menghubungkan...")) } catch (_: Throwable) {}
            startMonitor(ip)
            Status.set(this, "Client connect ke $ip:${Socks5Server.PORT}")
        } catch (e: Throwable) {
            Status.set(this, "Client error: $e")
            teardown(); stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Tiap 1 detik: hitung kecepatan dari stats hev; tiap 3 detik: ping TCP ke hp server. */
    private fun startMonitor(ip: String) {
        running = true
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        Thread {
            var lastTx = -1L; var lastRx = -1L; var lastT = System.nanoTime()
            var ping = -1L; var tick = 0
            while (running) {
                try {
                    var up = 0L; var down = 0L
                    try {
                        val s = TProxyService.TProxyGetStats()
                        val tx = s[1]; val rx = s[3]
                        val dt = (System.nanoTime() - lastT) / 1_000_000L
                        if (lastTx >= 0 && dt > 0) { up = (tx - lastTx) * 1000 / dt; down = (rx - lastRx) * 1000 / dt }
                        lastTx = tx; lastRx = rx; lastT = System.nanoTime()
                    } catch (_: Throwable) {}
                    if (tick % 3 == 0) ping = pingMs(ip)
                    tick++
                    val p = if (ping >= 0) "$ping ms" else "timeout"
                    val text = "Ping $p  •  ↓ ${fmt(down)}  ↑ ${fmt(up)}"
                    nm.notify(NOTIF_ID, buildNotif(ip, text))
                    Thread.sleep(1000)
                } catch (_: InterruptedException) { break } catch (_: Throwable) {}
            }
        }.start()
    }

    private fun pingMs(ip: String): Long = try {
        val t0 = System.nanoTime()
        Socket().use { it.connect(InetSocketAddress(ip, Socks5Server.PORT), 1000) }
        (System.nanoTime() - t0) / 1_000_000L
    } catch (_: Throwable) { -1L }

    private fun fmt(b: Long): String = when {
        b >= 1_048_576 -> String.format("%.1f MB/s", b / 1_048_576.0)
        b >= 1024 -> String.format("%.0f KB/s", b / 1024.0)
        else -> "$b B/s"
    }

    private fun buildNotif(ip: String, text: String): Notification {
        val ch = "vpn"
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(NotificationChannel(ch, "Status VPN", NotificationManager.IMPORTANCE_LOW))
        val flag = if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        val stopPi = PendingIntent.getService(this, 0,
            Intent(this, ClientVpnService::class.java).setAction("STOP"), flag or PendingIntent.FLAG_UPDATE_CURRENT)
        val openPi = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), flag)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, ch) else Notification.Builder(this)
        return b.setContentTitle("VPN terhubung ke $ip")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_vpn)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "Putuskan", stopPi).build())
            .build()
    }

    private fun teardown() {
        running = false
        if (started) { try { TProxyService.TProxyStopService() } catch (_: Throwable) {}; started = false }
        try { tun?.close() } catch (_: Throwable) {}
        tun = null
    }

    override fun onRevoke() { stopSelf() }

    override fun onDestroy() {
        val wasStarted = started
        teardown()
        try { stopForeground(true) } catch (_: Throwable) {}
        super.onDestroy()
        if (wasStarted) android.os.Process.killProcess(android.os.Process.myPid())
    }

    companion object { const val NOTIF_ID = 2 }
}
