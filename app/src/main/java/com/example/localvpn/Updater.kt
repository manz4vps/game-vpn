package com.example.localvpn

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Update dari GitHub Release tag "latest" (dibuat otomatis oleh workflow tiap build). */
object Updater {
    data class Info(val build: Int, val name: String, val url: String)

    fun latest(): Info {
        // Jalur utama: file biasa di Release (bukan API GitHub, jadi tidak kena batas 60 permintaan/jam)
        val dl = "https://github.com/${BuildConfig.REPO}/releases/download/latest"
        try {
            val v = URL("$dl/version.txt").openConnection() as HttpURLConnection
            v.setRequestProperty("User-Agent", "LocalVPN-updater")
            v.connectTimeout = 10000; v.readTimeout = 15000
            if (v.responseCode == 200) {
                val n = v.inputStream.bufferedReader().readText().trim().toIntOrNull()
                if (n != null) return Info(n, "LocalVPN.apk", "$dl/LocalVPN.apk")
            }
        } catch (_: Throwable) {}
        // Cadangan: API GitHub
        val c = URL("https://api.github.com/repos/${BuildConfig.REPO}/releases/tags/latest")
            .openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "LocalVPN-updater")
        c.connectTimeout = 10000; c.readTimeout = 15000
        if (c.responseCode == 403)
            throw RuntimeException("GitHub membatasi permintaan (403). Tunggu sekitar 1 jam, atau download APK dari halaman Releases di browser")
        if (c.responseCode != 200)
            throw RuntimeException("GitHub balas ${c.responseCode} (repo harus public & release 'latest' harus ada)")
        val json = JSONObject(c.inputStream.bufferedReader().readText())
        val assets = json.getJSONArray("assets")
        val re = Regex("b(\\d+)\\.apk\$")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val n = a.getString("name")
            val m = re.find(n) ?: continue
            return Info(m.groupValues[1].toInt(), n, a.getString("browser_download_url"))
        }
        throw RuntimeException("file APK nggak ketemu di release")
    }

    fun download(ctx: Context, info: Info): Long {
        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        try { File(ctx.getExternalFilesDir(null), "update.apk").delete() } catch (_: Throwable) {}
        val r = DownloadManager.Request(Uri.parse(info.url))
            .setTitle("LocalVPN build ${info.build}")
            .setMimeType("application/vnd.android.package-archive")
            .addRequestHeader("User-Agent", "LocalVPN-updater")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(ctx, null, "update.apk")
        return dm.enqueue(r)
    }

    fun install(ctx: Context, id: Long) {
        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        dm.query(DownloadManager.Query().setFilterById(id)).use { q ->
            if (!q.moveToFirst() ||
                q.getInt(q.getColumnIndex(DownloadManager.COLUMN_STATUS)) != DownloadManager.STATUS_SUCCESSFUL)
                throw RuntimeException("download gagal")
        }
        val uri = dm.getUriForDownloadedFile(id) ?: throw RuntimeException("file hasil download nggak ketemu")
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
