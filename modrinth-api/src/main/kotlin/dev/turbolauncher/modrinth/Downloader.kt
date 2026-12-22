package dev.turbolauncher.modrinth

import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class DownloadTask(
    val urls: List<String>,
    val path: String,
    val size: Long,
    val sha512: String?,
    val sha1: String? = null,
)

/** Загрузка прервалась. Скачанная часть остаётся на диске, поэтому повтор продолжит с того же места. */
class DownloadInterruptedException(message: String, cause: Throwable?) : IOException(message, cause)

data class DownloadProgress(
    val doneFiles: Int,
    val totalFiles: Int,
    val doneBytes: Long,
    val totalBytes: Long,
) {
    val fraction: Float
        get() = when {
            totalBytes > 0 -> (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
            totalFiles > 0 -> doneFiles.toFloat() / totalFiles
            else -> 1f
        }
}

/** Параллельная загрузка с проверкой контрольной суммы. Уже скачанные целые файлы пропускаются. */
class Downloader(
    private val transport: HttpTransport,
    private val parallelism: Int = 4,
    private val attemptsPerUrl: Int = 3,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun downloadAll(
        tasks: List<DownloadTask>,
        root: File,
        onProgress: (DownloadProgress) -> Unit = {},
    ): List<File> = coroutineScope {
        val duplicate = tasks.groupingBy { it.path }.eachCount().entries.firstOrNull { it.value > 1 }
        if (duplicate != null) throw IOException("Файл указан дважды: ${duplicate.key}")
        val targets = tasks.map { it to PathSafety.resolve(root, it.path) }

        val totalBytes = tasks.sumOf { it.size.coerceAtLeast(0) }
        val bytes = AtomicLong()
        val files = AtomicInteger()
        fun report() = onProgress(DownloadProgress(files.get(), tasks.size, bytes.get(), totalBytes))

        report()
        val gate = Semaphore(parallelism)
        targets.map { (task, target) ->
            async {
                gate.withPermit {
                    if (isIntact(target, task)) {
                        bytes.addAndGet(task.size.coerceAtLeast(0))
                    } else {
                        fetch(task, target) { delta ->
                            bytes.addAndGet(delta)
                            report()
                        }
                    }
                    files.incrementAndGet()
                    report()
                    target
                }
            }
        }.awaitAll()
    }

    private suspend fun fetch(task: DownloadTask, target: File, onBytes: (Long) -> Unit) {
        require(task.sha512 != null || task.sha1 != null) { "Нет контрольной суммы для ${task.path}" }
        var lastError: IOException? = null
        for (url in task.urls) {
            for (attempt in 0 until attemptsPerUrl) {
                if (attempt > 0) sleep(500L shl (attempt - 1))
                var counted = 0L
                try {
                    fetchOnce(task, url, target) { delta ->
                        counted += delta
                        onBytes(delta)
                    }
                    return
                } catch (e: IOException) {
                    onBytes(-counted)
                    lastError = e
                    if (e is HttpStatusException && e.status in 400..499 && e.status != 429 && e.status != 416) break
                }
            }
        }
        throw DownloadInterruptedException("Не удалось скачать ${task.path.substringAfterLast('/')}. Проверьте интернет и попробуйте ещё раз.", lastError)
    }

    private suspend fun fetchOnce(task: DownloadTask, url: String, target: File, onBytes: (Long) -> Unit) {
        val parent = target.parentFile!!
        // Начало хеша в имени не даёт продолжить чужой недокачанный файл.
        val part = File(parent, target.name + "." + task.expectedHash().take(12) + ".part")
        val digest = newDigest(task)
        withContext(Dispatchers.IO) {
            if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                throw IOException("Не удалось создать папку $parent")
            }
            val offset = part.length()
            var sink: OutputStream? = null
            try {
                transport.download(url, offset, open = { resumed ->
                    if (resumed && offset > 0) {
                        Hashing.update(part, digest)
                        onBytes(offset)
                    }
                    DigestingStream(FileOutputStream(part, resumed).buffered(), digest).also { sink = it }
                }) { onBytes(it.toLong()) }
            } catch (e: HttpStatusException) {
                if (e.status == 416) part.delete()
                throw e
            } finally {
                sink?.close()
            }
            if (digest.digest().toHex() != task.expectedHash()) {
                part.delete()
                throw IOException("Контрольная сумма не совпала: ${task.path}")
            }
            part.replaceTo(target)
        }
    }

    private suspend fun isIntact(file: File, task: DownloadTask): Boolean = withContext(Dispatchers.IO) {
        if (!file.isFile || (task.size > 0 && file.length() != task.size)) return@withContext false
        if (task.sha512 == null && task.sha1 == null) return@withContext false
        Hashing.hash(file, newDigest(task)) == task.expectedHash()
    }

    private fun DownloadTask.expectedHash() = (sha512 ?: sha1)!!.lowercase()

    private fun newDigest(task: DownloadTask) =
        MessageDigest.getInstance(if (task.sha512 != null) "SHA-512" else "SHA-1")

    private class DigestingStream(out: OutputStream, private val digest: MessageDigest) : FilterOutputStream(out) {
        override fun write(b: Int) {
            digest.update(b.toByte())
            out.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            digest.update(b, off, len)
            out.write(b, off, len)
        }
    }
}

object Hashing {
    fun sha512(file: File) = hash(file, MessageDigest.getInstance("SHA-512"))

    fun sha1(file: File) = hash(file, MessageDigest.getInstance("SHA-1"))

    fun hash(file: File, digest: MessageDigest): String {
        update(file, digest)
        return digest.digest().toHex()
    }

    fun update(file: File, digest: MessageDigest) {
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

internal fun File.replaceTo(target: File) {
    if (renameTo(target)) return
    // На части файловых систем rename не заменяет существующий файл.
    if (target.exists() && !target.delete()) throw IOException("Не удалось заменить $target")
    if (!renameTo(target)) throw IOException("Не удалось сохранить $target")
}
