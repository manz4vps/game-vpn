package com.example.localvpn

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.Session
import java.io.*
import java.net.*
import java.util.concurrent.Executors

/** SOCKS5 lokal (127.0.0.1) yang meneruskan TCP lewat SSH (direct-tcpip) dan UDP lewat udpgw. */
class SshSocks(private val session: Session, private val gw: UdpGw?, private val port: Int) {
    private var ss: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    fun start() {
        val s = ServerSocket().also {
            it.reuseAddress = true
            it.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 128)
            ss = it
        }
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
            val host = readAddr(inp); val p = inp.readUnsignedShort()
            when (cmd) {
                1 -> connect(c, inp, out, host, p)
                3 -> udp(c, inp, out)
                else -> { out.write(byteArrayOf(5, 7, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush() }
            }
        } catch (_: Throwable) {
        } finally { try { c.close() } catch (_: Throwable) {} }
    }

    private fun connect(c: Socket, inp: InputStream, out: OutputStream, host: String, p: Int) {
        val ch = session.openChannel("direct-tcpip") as ChannelDirectTCPIP
        ch.setHost(host); ch.setPort(p)
        val rin = ch.inputStream
        val rout = ch.outputStream
        try { ch.connect(10000) }
        catch (_: Throwable) {
            out.write(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush()
            try { ch.disconnect() } catch (_: Throwable) {}
            return
        }
        out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush()
        Thread { pipe(rin, out); try { c.close() } catch (_: Throwable) {} }.start()
        pipe(inp, rout)
        try { ch.disconnect() } catch (_: Throwable) {}
    }

    private fun udp(c: Socket, inp: InputStream, out: OutputStream) {
        val u = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val bp = u.localPort
        out.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, (bp shr 8).toByte(), bp.toByte())); out.flush()
        Thread {
            val buf = ByteArray(65535)
            try {
                while (!u.isClosed) {
                    val pk = DatagramPacket(buf, buf.size); u.receive(pk)
                    val d = DataInputStream(ByteArrayInputStream(buf, 0, pk.length))
                    d.skipBytes(3)
                    val addr: ByteArray = when (d.readUnsignedByte()) {
                        1 -> ByteArray(4).also { d.readFully(it) }
                        4 -> ByteArray(16).also { d.readFully(it) }
                        3 -> { val n = d.readUnsignedByte(); val b = ByteArray(n); d.readFully(b)
                               InetAddress.getByName(String(b)).address }
                        else -> continue
                    }
                    val dport = d.readUnsignedShort()
                    val data = ByteArray(d.available()); d.readFully(data)
                    gw?.send(u, pk.address, pk.port, addr, dport, data)
                }
            } catch (_: Throwable) {}
        }.start()
        try { while (inp.read() >= 0) {} } catch (_: Throwable) {}
        u.close()
    }
}
