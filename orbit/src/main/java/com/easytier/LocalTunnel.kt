package com.easytier

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * 本地透明转发：127.0.0.1:19119  ->  SOCKS5(127.0.0.1:1080)  ->  目标地址:端口
 *
 * WebView 直接访问 http://127.0.0.1:19119，流量由 EasyTier 的 socks5 代理送进虚拟网络，
 * 全程不使用系统 VPN，因此可以和其它 VPN 应用共存。
 */
class LocalTunnel(
    private val listenPort: Int = 19120,
    private val socksPort: Int = 1080,
    private val targetHost: String = "",
    private val targetPort: Int = 9120,
    private val logger: ((String) -> Unit)? = null,
    private val targetFallbackHost: String = ""
) {

    private fun log(msg: String) {
        try {
            logger?.invoke(msg)
        } catch (t: Throwable) {
        }
    }

    /** 端到端探测：真发一个 HEAD 穿过 SOCKS5，拿到响应字节才算通 */
    fun probe(): Boolean = try {
        Socket().use { c ->
            c.connect(InetSocketAddress("127.0.0.1", listenPort), 800)
            c.soTimeout = 2500
            val w = c.getOutputStream()
            w.write("HEAD / HTTP/1.0\r\nHost: hermes\r\n\r\n".toByteArray())
            w.flush()
            c.getInputStream().read() >= 0
        }
    } catch (t: Throwable) {
        false
    }

    @Volatile
    private var running = false
    private var server: ServerSocket? = null
    private var acceptThread: Thread? = null

    fun start() {
        if (running) return
        shared = this
        running = true
        acceptThread = Thread {
            val ss = ServerSocket()
            try {
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), listenPort))
                server = ss
                log("bind " + listenPort + " OK")
            } catch (t: Throwable) {
                log("bind " + listenPort + " 失败: " + t)
                running = false
                try { ss.close() } catch (e: Throwable) { }
                return@Thread
            }
            while (running) {
                val client = try {
                    ss.accept()
                } catch (t: Throwable) {
                    if (running) {
                        try { Thread.sleep(100) } catch (e: InterruptedException) { }
                        continue
                    } else break
                }
                Thread { handle(client) }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }
        acceptThread?.start()
    }

    fun stop() {
        running = false
        try {
            server?.close()
        } catch (t: Throwable) {
        }
        server = null
    }

    fun alive(): Boolean = listenAlive() && socksAlive()

    fun listenAlive(): Boolean = try {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", listenPort), 300)
            true
        }
    } catch (t: Throwable) {
        false
    }

    fun socksAlive(): Boolean = try {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", socksPort), 500)
            true
        }
    } catch (t: Throwable) {
        false
    }

    private fun handle(client: Socket) {
        var remote: Socket? = null
        try {
            client.tcpNoDelay = true
            val r = (if (targetHost.isNotBlank()) openViaSocks5(targetHost, targetPort) else null)
                ?: (if (targetFallbackHost.isNotBlank()) openViaSocks5(targetFallbackHost, targetPort) else null)
                ?: throw IllegalStateException("socks5 目标地址不可用")
            remote = r
            r.tcpNoDelay = true
            // 上行只半关闭：直接 close 会 RST 掉下行在途数据（WebSocket 首帧/大响应）
            Thread {
                try {
                    copy(client.getInputStream(), r.getOutputStream())
                } catch (t: Throwable) {
                } finally {
                    try { r.shutdownOutput() } catch (t: Throwable) { }
                }
            }.apply { isDaemon = true }.start()

            try {
                copy(r.getInputStream(), client.getOutputStream())
            } catch (t: Throwable) {
            }
            try { client.shutdownOutput() } catch (t: Throwable) { }
        } catch (t: Throwable) {
            log("连接失败: " + t)
        } finally {
            closeQuietly(remote)
            closeQuietly(client)
        }
    }

    /** 与本地 SOCKS5 握手，建立到目标地址的长连接 */
    private fun openViaSocks5(host: String = targetHost, port: Int = targetPort): Socket? {
        return try {
            connectSocks(host, port)
        } catch (t: Throwable) {
            log("目标 " + host + ":" + port + " 失败：" + t.message)
            null
        }
    }

    private fun connectSocks(host: String, port: Int): Socket {
        val s = Socket()
        s.connect(InetSocketAddress("127.0.0.1", socksPort), 4000)
        s.soTimeout = 15000
        val out = s.getOutputStream()
        val input = s.getInputStream()

        out.write(byteArrayOf(0x05, 0x01, 0x00))
        out.flush()
        val greet = ByteArray(2)
        readFully(input, greet)
        if (greet[0].toInt() != 0x05 || greet[1].toInt() != 0x00) throw IllegalStateException("socks5 handshake failed")

        val ip = InetAddress.getByName(host).address
        val req = ByteArray(4 + ip.size + 2)
        req[0] = 0x05
        req[1] = 0x01
        req[2] = 0x00
        req[3] = 0x01
        System.arraycopy(ip, 0, req, 4, ip.size)
        req[4 + ip.size] = ((port shr 8) and 0xFF).toByte()
        req[5 + ip.size] = (port and 0xFF).toByte()
        out.write(req)
        out.flush()

        val head = ByteArray(4)
        readFully(input, head)
        if (head[0].toInt() != 0x05 || head[1].toInt() != 0x00) throw IllegalStateException("socks5 connect rejected")
        when (head[3].toInt()) {
            0x01 -> readFully(input, ByteArray(4 + 2))
            0x03 -> {
                val len = ByteArray(1)
                readFully(input, len)
                readFully(input, ByteArray(len[0].toInt() + 2))
            }
            0x04 -> readFully(input, ByteArray(16 + 2))
            else -> throw IllegalStateException("bad socks5 atyp")
        }
        s.soTimeout = 0
        return s
    }

    private fun readFully(input: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n < 0) throw IllegalStateException("eof")
            off += n
        }
    }

    private fun copy(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            output.write(buf, 0, n)
            output.flush()
        }
        try {
            output.flush()
        } catch (t: Throwable) {
        }
    }

    companion object {
        @Volatile
        var shared: LocalTunnel? = null
    }

    private fun closeQuietly(s: Socket?) {
        try {
            s?.close()
        } catch (t: Throwable) {
        }
    }
}
