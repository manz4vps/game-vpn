package com.example.localvpn

import java.io.*
import java.net.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Server udpgw (loopback 127.0.0.1:7300). Dropbear meneruskan channel direct-tcpip dari client ke sini.
 * Paket: [len LE 2B][flags 1B][conid LE 2B][ip 4/16B][port BE 2B][data]
 */
class UdpGwServer(private val port: Int = 7300) {
    private var ss: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    fun start() {
        synchronized(lock) { if (current !== this) { current?.stop() }; current = this }
        var s: ServerSocket? = null
        var last: Exception? = null
        for (i in 1..6) {
            val t = ServerSocket()
            try {
                t.reuseAddress = true
                t.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 64)
                s = t; break
            } catch (e: Exception) {
                last = e; try { t.close() } catch (_: Throwable) {}
                try { Thread.sleep(300) } catch (_: Throwable) {}
            }
        }
        if (s == null) throw last ?: java.io.IOException("bind gagal")
        ss = s
        pool.execute {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (_: Throwable) { break }
                pool.execute { handle(c) }
            }
        }
    }

    fun stop() {
        synchronized(lock) { if (current === this) current = null }
        try { ss?.close() } catch (_: Throwable) {}
        pool.shutdownNow()
    }

    companion object {
        private val lock = Any()
        @Volatile private var current: UdpGwServer? = null
    }

    private fun handle(c: Socket) {
        val socks = ConcurrentHashMap<Int, DatagramSocket>()
        val wlock = Any()
        try {
            val inp = DataInputStream(BufferedInputStream(c.getInputStream()))
            val out = c.getOutputStream()
            while (true) {
                val len = inp.readUnsignedByte() or (inp.readUnsignedByte() shl 8)
                val pkt = ByteArray(len); inp.readFully(pkt)
                if (len < 3) continue
                val flags = pkt[0].toInt() and 0xff
                if (flags and 1 != 0) continue                      // keepalive
                val conid = (pkt[1].toInt() and 0xff) or ((pkt[2].toInt() and 0xff) shl 8)
                val alen = if (flags and 8 != 0) 16 else 4
                if (len < 3 + alen + 2) continue
                val addr = pkt.copyOfRange(3, 3 + alen)
                val dport = ((pkt[3 + alen].toInt() and 0xff) shl 8) or (pkt[4 + alen].toInt() and 0xff)
                val data = pkt.copyOfRange(5 + alen, len)
                var s = socks[conid]
                if (s == null) {
                    if (socks.size >= 1024) continue
                    s = DatagramSocket(); s.soTimeout = 60000; socks[conid] = s
                    val sock = s
                    pool.execute { relay(sock, conid, socks, out, wlock) }
                }
                s.send(DatagramPacket(data, data.size, InetAddress.getByAddress(addr), dport))
            }
        } catch (_: Throwable) {
        } finally {
            socks.values.forEach { try { it.close() } catch (_: Throwable) {} }
            try { c.close() } catch (_: Throwable) {}
        }
    }

    private fun relay(s: DatagramSocket, conid: Int, socks: ConcurrentHashMap<Int, DatagramSocket>,
                      out: OutputStream, wlock: Any) {
        val buf = ByteArray(65535)
        try {
            while (!s.isClosed) {
                val p = DatagramPacket(buf, buf.size); s.receive(p)      // timeout 60 dtk idle -> selesai
                val a = p.address.address
                val payload = 3 + a.size + 2 + p.length
                val o = ByteArray(2 + payload)
                o[0] = (payload and 0xff).toByte(); o[1] = (payload shr 8).toByte()
                o[2] = (if (a.size == 16) 8 else 0).toByte()
                o[3] = (conid and 0xff).toByte(); o[4] = (conid shr 8).toByte()
                System.arraycopy(a, 0, o, 5, a.size)
                val q = 5 + a.size
                o[q] = (p.port shr 8).toByte(); o[q + 1] = p.port.toByte()
                System.arraycopy(p.data, p.offset, o, q + 2, p.length)
                synchronized(wlock) { out.write(o); out.flush() }
            }
        } catch (_: Throwable) {}
        socks.remove(conid)
        try { s.close() } catch (_: Throwable) {}
    }
}
