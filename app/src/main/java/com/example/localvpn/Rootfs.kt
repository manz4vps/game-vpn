package com.example.localvpn

import android.content.Context
import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File

/** Ekstrak rootfs Alpine (dari assets APK) ke filesDir. Diulang tiap APK di-update. */
object Rootfs {
    fun ensure(ctx: Context, log: (String) -> Unit): File {
        val dir = File(ctx.filesDir, "rootfs")
        val marker = File(ctx.filesDir, "rootfs.ver")
        val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime.toString() } catch (_: Throwable) { "0" }
        if (dir.exists() && marker.exists() && marker.readText() == ver && File(dir, "usr/sbin/dropbear").exists()) return dir

        val abi = if (ctx.applicationInfo.nativeLibraryDir.endsWith("arm64")) "arm64-v8a" else "armeabi-v7a"
        log("[server] ekstrak rootfs Alpine ($abi), sekali aja, tunggu ...")
        dir.deleteRecursively(); dir.mkdirs()

        var count = 0
        val assetName = "rootfs-$abi.bin"
        val input = try { ctx.assets.open(assetName) } catch (e: Throwable) {
            val inApk = try {
                java.util.zip.ZipFile(ctx.packageCodePath).use { z ->
                    z.entries().asSequence().map { it.name }.filter { it.startsWith("assets/") }.joinToString()
                }
            } catch (t: Throwable) { "?" }
            throw java.io.IOException("asset $assetName tidak ada. Isi assets di APK: $inApk")
        }
        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(input))).use { tar ->
            var e = tar.nextTarEntry
            while (e != null) {
                val name = e.name.removePrefix("./").trimEnd('/')
                if (name.isNotEmpty() && !name.contains("..")) {
                    val f = File(dir, name)
                    val mode = e.mode and 0xFFF
                    try {
                        when {
                            e.isDirectory -> { f.mkdirs(); chmod(f, mode or 0x1C0) }
                            e.isSymbolicLink -> {
                                f.parentFile?.mkdirs()
                                f.delete()
                                Os.symlink(e.linkName, f.path)
                            }
                            e.isLink -> {
                                f.parentFile?.mkdirs()
                                val src = File(dir, e.linkName.removePrefix("./"))
                                if (src.exists()) { src.copyTo(f, overwrite = true); chmod(f, mode or 0x180) }
                            }
                            e.isFile -> {
                                f.parentFile?.mkdirs()
                                f.delete()
                                f.outputStream().use { tar.copyTo(it) }
                                chmod(f, mode or 0x180)
                            }
                        }
                        count++
                    } catch (t: Throwable) { log("[server] skip $name: $t") }
                }
                e = tar.nextTarEntry
            }
        }
        for (d in listOf("proc", "sys", "dev", "tmp", "root", "run", "var/log")) File(dir, d).mkdirs()
        chmod(File(dir, "tmp"), 0x1FF)
        marker.writeText(ver)
        log("[server] rootfs siap ($count entri)")
        return dir
    }

    private fun chmod(f: File, mode: Int) { try { Os.chmod(f.path, mode) } catch (_: Throwable) {} }
}
