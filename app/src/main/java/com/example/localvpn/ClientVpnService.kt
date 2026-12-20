package com.example.localvpn

import android.app.*
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import hev.htproxy.TProxyService
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** Jalan di proses terpisah (:vpn). Mode "ssh": SSH ke proot Dropbear (port 25542). Mode "direct": SOCKS5 langsung. */
class ClientVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var started = false
    @Volatile private var running = false
    private var session: Session? = null
    private var local: SshSocks? = null
    private var pingPort = Socks5Server.PORT
    private var sshMode = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") { Status.log(this, "[client] STOP"); stopSelf(); return START_NOT_STICKY }
        Status.log(this, "[client] service mulai")
        val ip = intent?.getStringExtra("ip")?.trim().orEmpty()
        val mode = intent?.getStringExtra("mode") ?: "direct"
        val pass = intent?.getStringExtra("pass").orEmpty()
        if (ip.isEmpty()) { Status.log(this, "IP kosong"); stopSelf(); return START_NOT_STICKY }
        try { startForeground(NOTIF_ID, buildNotif(ip, "menghubungkan...")) } catch (_: Throwable) {}
        Thread {
            try { connect(ip, mode, pass) }
            catch (e: Throwable) { Status.log(this, "[client] ERROR: $e"); teardown(); stopSelf() }
        }.start()
        return START_NOT_STICKY
    }

    private fun connect(ip: String, mode: String, pass: String) {
        teardown()
        Status.log(this, "[client] Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), " +
            "ABI ${Build.SUPPORTED_ABIS.joinToString()}, lib=${applicationInfo.nativeLibraryDir.substringAfterLast('/')}")
        var socksHost = ip
        var socksPort = Socks5Server.PORT
        sshMode = mode == "ssh"

        if (sshMode) {
            Status.log(this, "[ssh] konek ke $ip:$SSH_PORT ...")
            val s = JSch().getSession("root", ip, SSH_PORT)
            s.setPassword(pass)
            s.setConfig("StrictHostKeyChecking", "no")
            s.setConfig("PreferredAuthentications", "password")
            s.setConfig("server_host_key", "ssh-rsa,rsa-sha2-256,rsa-sha2-512,ecdsa-sha2-nistp256,ssh-ed25519")
            s.setServerAliveInterval(15000)
            s.connect(15000)
            session = s
            Status.log(this, "[ssh] login OK")

            var gw: UdpGw? = null
            try {
                gw = UdpGw(s) { m -> Status.log(this, m) }
                gw.open()
                Status.log(this, "[udpgw] OK (127.0.0.1:7300 di server)")
            } catch (e: Throwable) {
                Status.log(this, "[udpgw] GAGAL: $e  -> UDP/DNS mati. Cek badvpn-udpgw jalan di server")
                gw = null
            }
            val l = SshSocks(s, gw, LOCAL_PORT)
            l.start(); local = l
            socksHost = "127.0.0.1"; socksPort = LOCAL_PORT; pingPort = SSH_PORT
            Status.log(this, "[ssh] SOCKS lokal siap 127.0.0.1:$LOCAL_PORT")
        } else pingPort = Socks5Server.PORT

        Status.log(this, "[client] bikin TUN ...")
        val t = Builder()
            .setSession("LocalVPN")
            .setMtu(1500)
            .addAddress("198.18.0.1", 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("8.8.8.8")
            .addDisallowedApplication(packageName)
            .establish()
        if (t == null) { Status.log(this, "VPN gagal dibuat / izin ditolak"); teardown(); stopSelf(); return }
        tun = t
        Status.log(this, "[client] TUN ok")

        val cfg = File(cacheDir, "tproxy.yml")
        cfg.writeText(
            "misc:\n  task-stack-size: 81920\n  log-level: warn\n" +
            "tunnel:\n  mtu: 1500\n  ipv4: 198.18.0.1\n" +
            "socks5:\n  port: $socksPort\n  address: $socksHost\n  udp: 'udp'\n"
        )
        File(filesDir, "hev.marker").writeText(System.currentTimeMillis().toString())
        Status.log(this, "[hev] load library ... (kalau berhenti di sini = crash saat load)")
        try { System.loadLibrary("hev-socks5-tunnel"); Status.log(this, "[hev] library ke-load OK") }
        catch (e: Throwable) {
            Status.log(this, "[hev] load library GAGAL: $e")
            try {
                val m = TProxyService::class.java.declaredMethods.joinToString { x ->
                    x.name + x.parameterTypes.joinToString(prefix = "(", postfix = ")") { it.simpleName } + x.returnType.simpleName
                }
                Status.log(this, "[hev] method Java kita: $m")
                val pr = ProcessBuilder("logcat", "-d", "-t", "150", "-v", "brief").redirectErrorStream(true).start()
                val keep = Regex("register|FindClass|NoSuchMethod|ClassNotFound|hev|JNI_OnLoad|native method", RegexOption.IGNORE_CASE)
                pr.inputStream.bufferedReader().readLines().filter { keep.containsMatchIn(it) }.takeLast(6)
                    .forEach { Status.log(this, "[logcat] " + it.take(160)) }
            } catch (_: Throwable) {}
            throw e
        }
        Status.log(this, "[hev] panggil TProxyStartService ...")
        TProxyService.TProxyStartService(cfg.absolutePath, t.fd)
        started = true
        Status.log(this, "[client] hev start OK")
        try { startForeground(NOTIF_ID, buildNotif(ip, "menghubungkan...")) } catch (_: Throwable) {}
        startMonitor(ip)
        Status.log(this, "[client] CONNECT ke $ip (${if (sshMode) "SSH" else "SOCKS"})")
    }

    /** Tiap 1 detik: kecepatan dari stats hev; tiap 3 detik: ping TCP ke hp server. */
    private fun startMonitor(ip: String) {
        running = true
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        Thread {
            var lastTx = -1L; var lastRx = -1L; var lastT = System.nanoTime()
            var ping = -1L; var tick = 0
            while (running) {
                try {
                    if (sshMode && session?.isConnected != true) {
                        Status.log(this, "[ssh] koneksi SSH putus"); stopSelf(); break
                    }
                    var up = 0L; var down = 0L
                    try {
                        val s = TProxyService.TProxyGetStats()
                        val tx = s[1]; val rx = s[3]
                        val dt = (System.nanoTime() - lastT) / 1_000_000L
                        if (lastTx >= 0 && dt > 0) { up = (tx - lastTx) * 1000 / dt; down = (rx - lastRx) * 1000 / dt }
                        lastTx = tx; lastRx = rx; lastT = System.nanoTime()
                    } catch (e: Throwable) { if (tick == 0) Status.log(this@ClientVpnService, "[client] stats error: $e") }
                    if (tick % 3 == 0) ping = pingMs(ip)
                    tick++
                    val p = if (ping >= 0) "$ping ms" else "timeout"
                    nm.notify(NOTIF_ID, buildNotif(ip, "Ping $p  •  ↓ ${fmt(down)}  ↑ ${fmt(up)}"))
                    Thread.sleep(1000)
                } catch (_: InterruptedException) { break } catch (_: Throwable) {}
            }
        }.start()
    }

    private fun pingMs(ip: String): Long = try {
        val t0 = System.nanoTime()
        Socket().use { it.connect(InetSocketAddress(ip, pingPort), 1000) }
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
            .addAction(R.drawable.ic_stat_vpn, "Putuskan", stopPi)
            .build()
    }

    private fun teardown() {
        running = false
        try { File(filesDir, "hev.marker").delete() } catch (_: Throwable) {}
        if (started) { try { TProxyService.TProxyStopService() } catch (_: Throwable) {}; started = false }
        try { tun?.close() } catch (_: Throwable) {}
        tun = null
        try { local?.stop() } catch (_: Throwable) {}
        local = null
        try { session?.disconnect() } catch (_: Throwable) {}
        session = null
    }

    override fun onRevoke() { stopSelf() }

    override fun onDestroy() {
        val had = started || session != null
        teardown()
        try { stopForeground(true) } catch (_: Throwable) {}
        super.onDestroy()
        if (had) android.os.Process.killProcess(android.os.Process.myPid())
    }

    companion object {
        const val NOTIF_ID = 2
        const val SSH_PORT = 25542
        const val LOCAL_PORT = 10808
    }
}
