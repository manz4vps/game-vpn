package com.example.localvpn

import android.app.Application
import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File

/** Simpan crash ke file supaya bisa ditampilkan di layar pas app dibuka lagi. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { File(filesDir, "crash.txt").writeText(Log.getStackTraceString(e).take(1500)) } catch (_: Throwable) {}
            old?.uncaughtException(t, e)
        }
    }
}

object Status {
    const val ACTION = "com.example.localvpn.STATUS"
    fun set(c: Context, t: String) {
        c.sendBroadcast(Intent(ACTION).setPackage(c.packageName).putExtra("t", t))
    }
}
