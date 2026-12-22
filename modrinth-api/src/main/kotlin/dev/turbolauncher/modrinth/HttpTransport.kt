package dev.turbolauncher.modrinth

import java.io.IOException
import java.io.OutputStream

/** Ответ сервера с кодом, отличным от 2xx. */
class HttpStatusException(
    val status: Int,
    val url: String,
    val retryAfterSeconds: Long? = null,
) : IOException("HTTP $status: $url")

/** Сетевой слой. Отделён от логики, чтобы её можно было проверять без Android и без интернета. */
interface HttpTransport {
    suspend fun getText(url: String): String

    suspend fun postJson(url: String, body: String): String

    /**
     * Скачивает файл начиная с байта [offset]. [open] вызывается один раз, когда сервер ответил:
     * true — сервер продолжает с нужного места, false — отдаёт файл сначала.
     */
    suspend fun download(url: String, offset: Long, open: (resumed: Boolean) -> OutputStream, onBytes: (Int) -> Unit)
}
