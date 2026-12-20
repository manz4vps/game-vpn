package com.example.localvpn

import java.io.*
import java.net.*
import java.util.concurrent.Executors

/** SOCKS5 server minimal: CONNECT (TCP) + UDP ASSOCIATE (buat DNS/QUIC). Tanpa auth. */
class Socks5Server {
    companion object { const val PORT = 1080 }

    private var ss: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    fun start() {
        val s = ServerSocket().also { it.reuseAddress = true; it.bind(InetSocketAddress(PORT), 128); ss = it }
        pool.execute {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (_: Throwable) { break }
                pool.execute { handle(c) }
            }
        }
    }

    fun stop() { try { ss?.close() } catch (_: Throwable) {}; pool.shutdownNow() }

    private fun readAddr(inp: DataInputStream): String = when (inp.readUnsignedByte()) {
        1 -> ByteArray(4).also { inp.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress!! }
        3 -> ByteArray(inp.readUnsignedByte()).also { inp.readFully(it) }.toString(Charsets.UTF_8)
        4 -> ByteArray(16).also { inp.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress!! }
        else -> throw IOException("atyp")
    }

    private fun pipe(i: InputStream, o: OutputStream) {
        try {
            val b = ByteArray(16384)
            while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); o.flush() }
        } catch (_: Throwable) {}
    }

    private fun handle(c: Socket) {
        try {
            val inp = DataInputStream(BufferedInputStream(c.getInputStream()))
            val out = c.getOutputStream()
            if (inp.readUnsignedByte() != 5) return
            inp.readFully(ByteArray(inp.readUnsignedByte()))
            out.write(byteArrayOf(5, 0)); out.flush()
            inp.readUnsignedByte()
            val cmd = inp.readUnsignedByte(); inp.readUnsignedByte()
            val host = readAddr(inp); val port = inp.readUnsignedShort()
            when (cmd) {
                1 -> connect(c, inp, out, host, port)
                3 -> udp(c, inp, out)
                else -> { out.write(byteArrayOf(5, 7, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush() }
            }
        } catch (_: Throwable) {
        } finally { try { c.close() } catch (_: Throwable) {} }
    }

    private fun connect(c: Socket, inp: InputStream, out: OutputStream, host: String, port: Int) {
        val r = Socket()
        try { r.connect(InetSocketAddress(host, port), 10000) }
        catch (_: Throwable) { out.write(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush(); return }
        out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush()
        val t = Thread { pipe(r.getInputStream(), out); try { c.close() } catch (_: Throwable) {} }
        t.start()
        pipe(inp, r.getOutputStream())
        try { r.close() } catch (_: Throwable) {}
    }

    private fun udp(c: Socket, inp: InputStream, out: OutputStream) {
        val u = DatagramSocket(0)
        val clientIp = c.inetAddress
        var clientPort = -1
        val local = (c.localAddress as? Inet4Address)?.address ?: byteArrayOf(0, 0, 0, 0)
        val p = u.localPort
        out.write(byteArrayOf(5, 0, 0, 1) + local + byteArrayOf((p shr 8).toByte(), p.toByte())); out.flush()

        Thread {
            val buf = ByteArray(65535)
            try {
                while (!u.isClosed) {
                    val pk = DatagramPacket(buf, buf.size); u.receive(pk)
                    if (pk.address == clientIp) {           // dari client -> remote
                        clientPort = pk.port
                        val d = DataInputStream(ByteArrayInputStream(buf, 0, pk.length))
                        d.skipBytes(3)
                        val host = readAddr(d); val port = d.readUnsignedShort()
                        val data = ByteArray(d.available()); d.readFully(data)
                        u.send(DatagramPacket(data, data.size, InetAddress.getByName(host), port))
                    } else if (clientPort > 0) {            // dari remote -> client
                        val a = pk.address.address
                        val hdr = byteArrayOf(0, 0, 0, if (a.size == 4) 1 else 4) + a +
                                byteArrayOf((pk.port shr 8).toByte(), pk.port.toByte())
                        val resp = hdr + buf.copyOfRange(pk.offset, pk.offset + pk.length)
                        u.send(DatagramPacket(resp, resp.size, clientIp, clientPort))
                    }
                }
            } catch (_: Throwable) {}
        }.start()

        try { while (inp.read() >= 0) {} } catch (_: Throwable) {}   // tunggu TCP kontrol putus
        u.close()
    }
}
