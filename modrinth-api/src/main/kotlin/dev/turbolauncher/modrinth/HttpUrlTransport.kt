package dev.turbolauncher.modrinth

import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Сеть на стандартном HttpURLConnection: он есть в каждом Android, поэтому APK не растёт.
 *
 * @param userAgent Modrinth требует уникальное имя приложения, иначе запросы могут заблокировать.
 */
class HttpUrlTransport(
    private val userAgent: String,
    private val rewrite: (String) -> String = { it },
) : HttpTransport {

    override suspend fun getText(url: String): String = request(url) { it.readText(url) }

    override suspend fun postJson(url: String, body: String): String = request(url) { connection ->
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toByteArray()) }
        connection.readText(url)
    }

    override suspend fun download(
        url: String,
        offset: Long,
        open: (resumed: Boolean) -> OutputStream,
        onBytes: (Int) -> Unit,
    ) = request(url) { connection ->
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
        connection.requireSuccess(url)
        val resumed = connection.responseCode == HttpURLConnection.HTTP_PARTIAL
        val expected = connection.contentLengthLong
        val sink = open(resumed)
        connection.inputStream.use { input ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                sink.write(buffer, 0, count)
                total += count
                onBytes(count)
            }
            sink.flush()
            if (expected >= 0 && total < expected) throw IOException("Связь оборвалась")
        }
    }

    private suspend fun <T> request(url: String, block: suspend (HttpURLConnection) -> T): T =
        withContext(Dispatchers.IO) {
            val connection = URI(rewrite(url)).toURL().openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", userAgent)
            try {
                block(connection)
            } catch (e: CancellationException) {
                throw e
            } finally {
                connection.disconnect()
            }
        }

    private fun HttpURLConnection.readText(url: String): String {
        requireSuccess(url)
        return inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun HttpURLConnection.requireSuccess(url: String) {
        if (responseCode in 200..299) return
        val wait = getHeaderField("Retry-After") ?: getHeaderField("X-Ratelimit-Reset")
        throw HttpStatusException(responseCode, url, wait?.toLongOrNull())
    }
}
