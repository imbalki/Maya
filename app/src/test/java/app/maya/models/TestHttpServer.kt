package app.maya.models

import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlin.concurrent.thread

/** A tiny HTTP/1.1 server on 127.0.0.1 for tests (java.net only, so it compiles against android.jar). */
class TestHttpServer(private val handler: (Request) -> Response) : AutoCloseable {
    data class Request(val method: String, val path: String, val headers: Map<String, String>)
    class Response(val code: Int, val body: ByteArray = ByteArray(0), val headers: Map<String, String> = emptyMap())

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort
    val base: String get() = "http://127.0.0.1:$port"
    val requests: MutableList<Request> = Collections.synchronizedList(ArrayList())

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val s = try {
                    socket.accept()
                } catch (e: Exception) {
                    break
                }
                thread(isDaemon = true) { serve(s) }
            }
        }
    }

    private fun serve(s: Socket) {
        s.use {
            val input = BufferedInputStream(s.getInputStream())
            val lines = ArrayList<String>()
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0) return
                if (b == '\n'.code) {
                    val line = sb.toString().trimEnd('\r')
                    sb.setLength(0)
                    if (line.isEmpty()) break
                    lines.add(line)
                } else sb.append(b.toChar())
            }
            if (lines.isEmpty()) return
            val (method, path) = lines[0].split(" ").let { it[0] to it[1] }
            val headers = lines.drop(1).associate { l -> l.substringBefore(':').trim().lowercase() to l.substringAfter(':').trim() }
            val len = headers["content-length"]?.toIntOrNull() ?: 0
            repeat(len) { input.read() }
            val req = Request(method, path, headers)
            requests.add(req)
            val r = handler(req)
            val out = s.getOutputStream()
            val head = StringBuilder("HTTP/1.1 ${r.code} X\r\nContent-Length: ${r.body.size}\r\nConnection: close\r\n")
            r.headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
            head.append("\r\n")
            out.write(head.toString().toByteArray())
            try {
                out.write(r.body)
                out.flush()
            } catch (ignored: Exception) {
            }
        }
    }

    override fun close() = socket.close()
}
