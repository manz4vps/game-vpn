package com.example.localvpn

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.Session
import java.io.*
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Client protokol badvpn-udpgw lewat SSH direct-tcpip ke 127.0.0.1:7300 di server.
 * Paket: [len LE 2B][flags 1B][conid LE 2B][ip 4B][port BE 2B][data]
 */
class UdpGw(private val session: Session, private val log: (String) -> Unit) {
    private class Assoc(val sock: DatagramSocket, val clientAddr: InetAddress, val clientPort: Int,
                        val destAddr: ByteArray, val destPort: Int)

    private var out: OutputStream? = null
    private val map = ConcurrentHashMap<Int, Assoc>()
    private val keys = ConcurrentHashMap<String, Int>()
    private val idLock = Any()
    private val writeLock = Any()
    private var next = 1
    @Volatile var alive = false

    fun open() {
        val c = session.openChannel("direct-tcpip") as ChannelDirectTCPIP
        c.setHost("127.0.0.1"); c.setPort(7300)
        val inp = c.inputStream
        out = c.outputStream
        c.connect(10000)
        alive = true
        Thread {
            try {
                val d = DataInputStream(BufferedInputStream(inp))
                while (true) {
                    val len = d.readUnsignedByte() or (d.readUnsignedByte() shl 8)
                    val pkt = ByteArray(len); d.readFully(pkt)
                    if (len < 3) continue
                    val flags = pkt[0].toInt() and 0xff
                    if (flags and 1 != 0) continue                       // keepalive
                    val conid = (pkt[1].toInt() and 0xff) or ((pkt[2].toInt() and 0xff) shl 8)
                    val off = 3 + (if (flags and 8 != 0) 18 else 6)
                    if (len < off) continue
                    val a = map[conid] ?: continue
                    val hdr = byteArrayOf(0, 0, 0, if (a.destAddr.size == 4) 1 else 4) + a.destAddr +
                            byteArrayOf((a.destPort shr 8).toByte(), a.destPort.toByte())
                    val resp = hdr + pkt.copyOfRange(off, len)
                    a.sock.send(DatagramPacket(resp, resp.size, a.clientAddr, a.clientPort))
                }
            } catch (e: Throwable) { log("[udpgw] putus: $e") }
            alive = false
        }.start()
    }

    fun send(sock: DatagramSocket, clientAddr: InetAddress, clientPort: Int,
             destAddr: ByteArray, destPort: Int, data: ByteArray) {
        val o = out ?: return
        if (!alive) return
        val key = "${System.identityHashCode(sock)}|$clientPort|${destAddr.joinToString(".")}|$destPort"
        val id: Int
        synchronized(idLock) {
            if (map.size > 900) { map.clear(); keys.clear() }
            id = keys.getOrPut(key) {
                val i = next; next = if (next >= 65535) 1 else next + 1
                map[i] = Assoc(sock, clientAddr, clientPort, destAddr, destPort); i
            }
        }
        val ipv6 = destAddr.size == 16
        val payload = 3 + destAddr.size + 2 + data.size
        val buf = ByteArray(2 + payload)
        buf[0] = (payload and 0xff).toByte(); buf[1] = (payload shr 8).toByte()
        buf[2] = (if (ipv6) 8 else 0).toByte()
        buf[3] = (id and 0xff).toByte(); buf[4] = (id shr 8).toByte()
        System.arraycopy(destAddr, 0, buf, 5, destAddr.size)
        val p = 5 + destAddr.size
        buf[p] = (destPort shr 8).toByte(); buf[p + 1] = destPort.toByte()
        System.arraycopy(data, 0, buf, p + 2, data.size)
        synchronized(writeLock) { o.write(buf); o.flush() }
    }
}
