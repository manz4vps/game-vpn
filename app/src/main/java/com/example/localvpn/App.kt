package com.example.localvpn

import android.app.Application
import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { File(filesDir, "crash.txt").writeText("thread=${t.name}\n" + Log.getStackTraceString(e).take(1500)) } catch (_: Throwable) {}
            old?.uncaughtException(t, e)
        }
    }
}

/** Log sederhana lewat file, aman lintas proses (main & :vpn) dan tetap ada walau proses crash. */
object Status {
    private fun f(c: Context) = File(c.filesDir, "status.log")
    fun set(c: Context, t: String) = log(c, t)
    @Synchronized fun log(c: Context, t: String) {
        try {
            val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            f(c).appendText("$ts $t\n")
        } catch (_: Throwable) {}
    }
    fun read(c: Context): String = try { f(c).readLines().takeLast(14).joinToString("\n") } catch (_: Throwable) { "" }
    fun clear(c: Context) { try { f(c).delete() } catch (_: Throwable) {} }
}
