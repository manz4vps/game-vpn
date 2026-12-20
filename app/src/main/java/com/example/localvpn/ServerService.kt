package com.example.localvpn

import android.app.*
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** Jalanin proot + Alpine + Dropbear (SSH, port 25542) dan udpgw lokal (7300). Semua ada di dalam APK. */
class ServerService : Service() {
    private var proc: Process? = null
    private var gw: UdpGwServer? = null
    private var wl: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    @Volatile private var running = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Status.log(this, "[server] service mulai")
        try { startForeground(1, notif()) } catch (e: Throwable) { Status.log(this, "[server] notif error: $e") }
        if (running) { Status.log(this, "[server] sudah jalan"); return START_NOT_STICKY }
        val pass = intent?.getStringExtra("pass").orEmpty()
        if (pass.isEmpty()) { Status.log(this, "[server] password kosong"); stopSelf(); return START_NOT_STICKY }
        running = true
        try {
            wl = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "localvpn:server").also { it.acquire() }
            @Suppress("DEPRECATION")
            wifi = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "localvpn:wifi").also { it.acquire() }
        } catch (_: Throwable) {}
        Thread {
            try { runServer(pass) }
            catch (e: Throwable) { Status.log(this, "[server] ERROR: $e"); stopSelf() }
        }.start()
        return START_NOT_STICKY
    }

    private fun runServer(pass: String) {
        val root = Rootfs.ensure(this) { Status.log(this, it) }
        val killed = killLeftovers()
        if (killed > 0) { Status.log(this, "[server] bersihin $killed proses sisa dari sesi sebelumnya"); Thread.sleep(800) }
        if (portOpen(ClientVpnService.SSH_PORT)) {
            Status.log(this, "[server] ERROR: port ${ClientVpnService.SSH_PORT} sudah dipakai proses LAIN (bukan dari app ini), " +
                "biasanya Dropbear sisa di Termux/proot-distro. Matikan dulu: di Termux jalankan " +
                "'pkill dropbear; pkill badvpn-udpgw' atau restart hp, lalu Start lagi.")
            stopSelf(); return
        }
        File(root, "root").mkdirs()
        File(root, "root/start.sh").writeText(assets.open("start.sh").bufferedReader().readText())
        File(root, "etc/resolv.conf").writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        File(root, "etc/shells").writeText("/bin/sh\n/bin/ash\n")

        val g = UdpGwServer()
        try {
            g.start(); gw = g
            Status.log(this, "[server] udpgw lokal siap 127.0.0.1:7300")
        } catch (e: Throwable) {
            try { g.stop() } catch (_: Throwable) {}
            Status.log(this, "[server] PERINGATAN: port 7300 dipakai proses lain ($e). " +
                "Kalau itu badvpn-udpgw lama (Termux), UDP tetap bisa jalan. Lanjut jalanin SSH.")
        }

        val lib = applicationInfo.nativeLibraryDir
        if (!File("$lib/libproot.so").exists()) {
            Status.log(this, "[server] ERROR: libproot.so nggak ada di $lib"); stopSelf(); return
        }
        val tmp = File(cacheDir, "proot-tmp").apply { mkdirs() }
        val cmd = listOf(
            "$lib/libproot.so", "--kill-on-exit", "--link2symlink", "-0",
            "-r", root.absolutePath,
            "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-w", "/root",
            "/bin/sh", "/root/start.sh"
        )
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        pb.environment().apply {
            put("PROOT_TMP_DIR", tmp.absolutePath)
            put("PROOT_LOADER", "$lib/libproot-loader.so")
            if (File("$lib/libproot-loader32.so").exists()) put("PROOT_LOADER_32", "$lib/libproot-loader32.so")
            put("LD_LIBRARY_PATH", lib)
            put("PROOT_NO_SECCOMP", "1")
            put("APP_PASS", pass)
        }
        Status.log(this, "[server] jalanin proot ...")
        val p = pb.start(); proc = p

        Thread {
            var n = 0
            val important = Regex("(?i)auth|fail|error|refus|denied|bad|warn|exit")
            try {
                p.inputStream.bufferedReader().forEachLine { l ->
                    n++
                    if (n <= 20 || important.containsMatchIn(l)) Status.log(this, "[proot] ${l.take(150)}")
                }
            } catch (_: Throwable) {}
            val code = try { p.waitFor() } catch (_: Throwable) { -1 }
            Status.log(this, "[server] proot berhenti (kode $code)")
        }.start()

        // tunggu SSH siap
        Thread {
            for (i in 1..90) {
                if (!running) return@Thread
                try {
                    Socket().use { it.connect(InetSocketAddress("127.0.0.1", ClientVpnService.SSH_PORT), 500) }
                    if (alive(p)) Status.log(this, "[server] SSH SIAP di port ${ClientVpnService.SSH_PORT}  (user: root)")
                    else Status.log(this, "[server] port ${ClientVpnService.SSH_PORT} dijawab proses lain, proot kita sudah mati")
                    return@Thread
                } catch (_: Throwable) { Thread.sleep(1000) }
            }
            Status.log(this, "[server] SSH belum siap setelah 90 detik, lihat log [proot] di atas")
        }.start()
    }

    private fun notif(): Notification {
        val id = "srv"
        if (Build.VERSION.SDK_INT >= 26)
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(id, "Server", NotificationManager.IMPORTANCE_LOW))
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, id) else Notification.Builder(this)
        return b.setContentTitle("SSH server jalan (port ${ClientVpnService.SSH_PORT})")
            .setSmallIcon(R.drawable.ic_stat_vpn).setOngoing(true).build()
    }

    /** Bunuh proot/dropbear milik app ini yang masih nyangkut (cuma proses dengan uid yang sama yang kelihatan). */
    private fun killLeftovers(): Int {
        var n = 0
        val me = android.os.Process.myPid()
        File("/proc").listFiles()?.forEach { d ->
            val pid = d.name.toIntOrNull() ?: return@forEach
            if (pid == me) return@forEach
            val cmd = try { File(d, "cmdline").readText() } catch (_: Throwable) { return@forEach }
            if (cmd.contains("libproot.so") || cmd.contains("dropbear")) {
                try { Os.kill(pid, OsConstants.SIGKILL); n++ } catch (_: Throwable) {}
            }
        }
        return n
    }

    private fun portOpen(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 400) }; true
    } catch (_: Throwable) { false }

    private fun alive(p: Process): Boolean =
        try { p.exitValue(); false } catch (_: IllegalThreadStateException) { true }

    override fun onDestroy() {
        running = false
        val p = proc
        proc = null
        try { gw?.stop() } catch (_: Throwable) {}
        gw = null
        try { wl?.release() } catch (_: Throwable) {}
        try { wifi?.release() } catch (_: Throwable) {}
        val ctx = applicationContext
        // matiin pelan-pelan (SIGTERM) dulu supaya proot sempat bersihin anak prosesnya, lalu sapu sisanya
        Thread {
            try { p?.destroy() } catch (_: Throwable) {}
            var i = 0
            while (p != null && alive(p) && i < 25) { Thread.sleep(100); i++ }
            try { if (p != null && alive(p) && Build.VERSION.SDK_INT >= 26) p.destroyForcibly() } catch (_: Throwable) {}
            val k = killLeftovers()
            Status.log(ctx, "[server] berhenti" + if (k > 0) " (bersihin $k proses sisa)" else "")
        }.start()
        super.onDestroy()
    }
}
