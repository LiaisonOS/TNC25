package com.liaisonos.tnc25

import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * KISS-over-TCP server on 127.0.0.1:[port] — the same thing direwolf's
 * KISSPORT 8001 offers on a LiaisonOS box. Multiple clients welcome
 * (Mesh25, APRSdroid, Woad...): every decoded frame goes to all of them,
 * any client's data frame goes to air.
 */
class KissServer(
    private val port: Int,
    private val onClients: (Int) -> Unit,
    private val onFrame: (ByteArray) -> Unit,
    private val onStatus: (String) -> Unit = { },
) {
    private var server: ServerSocket? = null
    private val clients = CopyOnWriteArrayList<Socket>()
    @Volatile private var alive = false

    fun start() {
        alive = true
        thread(name = "kiss-accept", isDaemon = true) {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress("127.0.0.1", port))
                server = ss
                onStatus("KISS listening on 127.0.0.1:$port")
                while (alive) {
                    val s = ss.accept()
                    s.tcpNoDelay = true
                    clients.add(s)
                    onClients(clients.size)
                    onStatus("client connected (${clients.size})")
                    thread(name = "kiss-client", isDaemon = true) { readLoop(s) }
                }
            } catch (e: IOException) {
                if (alive) onStatus("KISS server error: ${e.message}")
            } catch (e: Exception) {
                onStatus("KISS server failed: $e")
            }
        }
    }

    private fun readLoop(s: Socket) {
        val dec = KissDecoder()
        try {
            val input = s.getInputStream()
            val buf = ByteArray(2048)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                for (i in 0 until n) {
                    dec.feed(buf[i]) { cmd, data ->
                        if (cmd == 0 && data.isNotEmpty()) onFrame(data)
                        // SetHardware/TxDelay etc. (cmd 1..6) are accepted and
                        // ignored: the modem's parameters live in the app UI.
                    }
                }
            }
        } catch (_: IOException) {
        } finally {
            clients.remove(s)
            runCatching { s.close() }
            onClients(clients.size)
        }
    }

    /** Send a decoded frame to every connected client. */
    fun broadcast(frame: ByteArray) {
        if (clients.isEmpty()) return
        val pkt = Kiss.encode(0, frame)
        for (s in clients) {
            try {
                s.getOutputStream().run { write(pkt); flush() }
            } catch (_: IOException) {
                clients.remove(s)
                runCatching { s.close() }
                onClients(clients.size)
            }
        }
    }

    fun stop() {
        alive = false
        runCatching { server?.close() }
        clients.forEach { runCatching { it.close() } }
        clients.clear()
        onClients(0)
    }
}
