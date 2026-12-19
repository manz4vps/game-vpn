package com.example.localvpn

import android.app.*
import android.content.Intent
import android.os.Build
import android.os.IBinder

class ServerService : Service() {
    private var server: Socks5Server? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notif())
        if (server == null) server = Socks5Server().also { it.start() }
        return START_STICKY
    }

    private fun notif(): Notification {
        val id = "srv"
        if (Build.VERSION.SDK_INT >= 26)
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(id, "Server", NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(this).setContentTitle("VPN server jalan (port ${Socks5Server.PORT})")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .apply { if (Build.VERSION.SDK_INT >= 26) setChannelId(id) }.build()
    }

    override fun onDestroy() { server?.stop(); server = null; super.onDestroy() }
}
