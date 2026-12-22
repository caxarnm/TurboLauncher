package dev.turbolauncher.modrinth

import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.URLDecoder

/** Локальный HTTP-сервер, который отвечает как Modrinth. */
class FakeModrinth : Closeable {
    val requests = java.util.Collections.synchronizedList(mutableListOf<String>())
    val ranges = java.util.Collections.synchronizedList(mutableListOf<Int>())
    var supportsRange = true

    /** Оборвать следующую большую загрузку после стольких байт. */
    @Volatile var cutAfter: Int? = null
    private val replies = HashMap<String, ArrayDeque<Reply>>()

    class Reply(val status: Int, val body: ByteArray, val headers: Map<String, String> = emptyMap())

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val query = exchange.requestURI.rawQuery?.let { "?" + URLDecoder.decode(it, "UTF-8") }.orEmpty()
            requests += exchange.requestURI.path + query
            val reply = synchronized(replies) {
                replies[exchange.requestURI.path]?.let { if (it.size > 1) it.removeFirst() else it.first() }
            } ?: Reply(404, ByteArray(0))
            val from = exchange.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
            if (from != null) ranges += from
            if (from != null && reply.status == 200 && supportsRange) {
                val rest = reply.body.copyOfRange(from, reply.body.size)
                exchange.sendResponseHeaders(206, rest.size.toLong())
                exchange.responseBody.use { it.write(rest) }
                return@createContext
            }
            val cut = cutAfter
            if (cut != null && reply.body.size > cut) {
                cutAfter = null
                exchange.sendResponseHeaders(200, reply.body.size.toLong())
                exchange.responseBody.write(reply.body, 0, cut)
                exchange.responseBody.flush()
                exchange.close()
                return@createContext
            }
            reply.headers.forEach { (key, value) -> exchange.responseHeaders.add(key, value) }
            exchange.sendResponseHeaders(reply.status, if (reply.body.isEmpty()) -1 else reply.body.size.toLong())
            exchange.responseBody.use { it.write(reply.body) }
        }
        start()
    }

    val url = "http://127.0.0.1:${server.address.port}"

    fun on(path: String, vararg answers: Reply) {
        synchronized(replies) { replies[path] = ArrayDeque(answers.toList()) }
    }

    fun json(path: String, body: String) = on(path, Reply(200, body.toByteArray()))

    override fun close() = server.stop(0)
}

/** Перенаправляет ссылки на cdn.modrinth.com в [FakeModrinth]. */
class TestTransport(server: FakeModrinth) : HttpTransport by HttpUrlTransport(
    userAgent = "test",
    rewrite = { it.replace("https://cdn.modrinth.com", server.url + "/cdn") },
)
