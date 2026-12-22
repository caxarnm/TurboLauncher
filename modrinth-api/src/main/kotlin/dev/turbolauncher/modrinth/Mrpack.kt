package dev.turbolauncher.modrinth

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class MrpackException(message: String, cause: Throwable? = null) : IOException(message, cause)

@Serializable
data class MrpackIndex(
    val formatVersion: Int,
    val game: String,
    val versionId: String,
    val name: String,
    val summary: String? = null,
    val files: List<MrpackFile>,
    val dependencies: Map<String, String>,
) {
    val gameVersion: String get() = dependencies.getValue("minecraft")

    val loader: Loader
        get() = Loader.entries.firstOrNull { it.packDependency != null && it.packDependency in dependencies }
            ?: Loader.VANILLA

    val loaderVersion: String? get() = loader.packDependency?.let(dependencies::get)
}

@Serializable
data class MrpackFile(
    val path: String,
    val hashes: Map<String, String>,
    val env: MrpackEnv? = null,
    val downloads: List<String>,
    val fileSize: Long = 0,
) {
    val clientSupport: String get() = env?.client ?: "required"
}

@Serializable
data class MrpackEnv(val client: String = "required", val server: String = "required")

/** Сводка для экрана подтверждения перед установкой. */
data class MrpackSummary(
    val index: MrpackIndex,
    val modCount: Int,
    val downloadBytes: Long,
    val optionalFiles: List<MrpackFile>,
    val hasSodium: Boolean,
    /** Компоненты из `dependencies`, которые лаунчер ставить не умеет. */
    val unknownDependencies: Set<String>,
)

object MrpackParser {
    const val INDEX_NAME = "modrinth.index.json"
    private const val MAX_INDEX_BYTES = 32 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /** Домены, которые разрешает Modrinth. Файл с другого адреса отклоняется. */
    val allowedHosts = setOf("cdn.modrinth.com", "github.com", "raw.githubusercontent.com", "gitlab.com")

    private val knownDependencies = Loader.entries.mapNotNull { it.packDependency }.toSet() + "minecraft"

    fun read(pack: File): MrpackIndex = try {
        ZipFile(pack).use { zip ->
            val entry = zip.getEntry(INDEX_NAME)
                ?: throw MrpackException("Это не .mrpack: внутри нет $INDEX_NAME")
            parse(zip.getInputStream(entry).use { it.readLimited(MAX_INDEX_BYTES) }.toString(Charsets.UTF_8))
        }
    } catch (e: java.util.zip.ZipException) {
        throw MrpackException("Файл повреждён или это не .mrpack", e)
    }

    fun parse(text: String): MrpackIndex {
        val index = try {
            json.decodeFromString(MrpackIndex.serializer(), text.removePrefix("\uFEFF"))
        } catch (e: SerializationException) {
            throw MrpackException("Не удалось разобрать $INDEX_NAME: ${e.message}", e)
        }
        if (index.formatVersion != 1) throw MrpackException("Неизвестная версия формата: ${index.formatVersion}")
        if (index.game != "minecraft") throw MrpackException("Сборка не для Minecraft: ${index.game}")
        if (index.dependencies["minecraft"].isNullOrBlank()) throw MrpackException("Не указана версия Minecraft")
        val loaders = Loader.entries.count { it.packDependency != null && it.packDependency in index.dependencies }
        if (loaders > 1) throw MrpackException("Указано сразу несколько загрузчиков модов")
        index.files.forEach(::checkFile)
        return index
    }

    fun summarize(index: MrpackIndex): MrpackSummary {
        val wanted = index.files.filter { it.clientSupport != "unsupported" }
        val mods = wanted.filter { it.path.startsWith("mods/") }
        return MrpackSummary(
            index = index,
            modCount = mods.size,
            downloadBytes = wanted.sumOf { it.fileSize.coerceAtLeast(0) },
            optionalFiles = wanted.filter { it.clientSupport == "optional" },
            hasSodium = mods.any { it.path.substringAfterLast('/').startsWith("sodium-fabric", ignoreCase = true) ||
                it.path.substringAfterLast('/').startsWith("sodium-neoforge", ignoreCase = true) },
            unknownDependencies = index.dependencies.keys - knownDependencies,
        )
    }

    private fun checkFile(file: MrpackFile) {
        PathSafety.check(file.path)
        if (file.hashes["sha512"].isNullOrBlank() || file.hashes["sha1"].isNullOrBlank()) {
            throw MrpackException("Нет контрольной суммы: ${file.path}")
        }
        if (file.downloads.isEmpty()) throw MrpackException("Нет ссылки на файл: ${file.path}")
        file.downloads.forEach { link ->
            val uri = runCatching { URI(link) }.getOrNull()
            if (uri?.scheme != "https" || uri.host !in allowedHosts) {
                throw MrpackException("Ссылка на неразрешённый сайт: $link")
            }
        }
    }
}

sealed interface InstallStage {
    data class Downloading(val progress: DownloadProgress) : InstallStage
    data object Unpacking : InstallStage
}

/**
 * Ставит .mrpack в новую папку профиля. Всё собирается во временной папке рядом,
 * поэтому при ошибке или отмене недоделанный профиль не остаётся.
 */
class MrpackInstaller(
    private val downloader: Downloader,
    private val maxUnpackedBytes: Long = 4L * 1024 * 1024 * 1024,
    private val maxEntries: Int = 100_000,
) {
    suspend fun install(
        pack: File,
        instanceDir: File,
        acceptOptional: (MrpackFile) -> Boolean = { true },
        onStage: (InstallStage) -> Unit = {},
    ): MrpackIndex {
        if (instanceDir.exists()) throw MrpackException("Папка уже занята: ${instanceDir.name}")
        val index = withContext(Dispatchers.IO) { MrpackParser.read(pack) }
        val parent = instanceDir.absoluteFile.parentFile!!
        // Имя зависит от сборки: после обрыва связи повторная установка найдёт уже скачанное.
        val staging = File(parent, ".install-" + withContext(Dispatchers.IO) { Hashing.sha1(pack) }.take(16))
        var keepForResume = false
        try {
            withContext(Dispatchers.IO) {
                if (!staging.isDirectory && !staging.mkdirs()) throw IOException("Не удалось создать папку профиля")
            }
            val tasks = index.files
                .filter {
                    when (it.clientSupport) {
                        "unsupported" -> false
                        "optional" -> acceptOptional(it)
                        else -> true
                    }
                }
                .map { DownloadTask(it.downloads, it.path, it.fileSize, it.hashes["sha512"], it.hashes["sha1"]) }
            downloader.downloadAll(tasks, staging) { onStage(InstallStage.Downloading(it)) }

            onStage(InstallStage.Unpacking)
            unpackOverrides(pack, staging)
            withContext(Dispatchers.IO) {
                if (!staging.renameTo(instanceDir)) throw IOException("Не удалось сохранить профиль")
            }
            return index
        } catch (e: DownloadInterruptedException) {
            keepForResume = true
            throw e
        } finally {
            if (!keepForResume) withContext(NonCancellable + Dispatchers.IO) { staging.deleteRecursively() }
        }
    }

    /** `client-overrides` накладывается поверх `overrides`; серверная папка пропускается. */
    private suspend fun unpackOverrides(pack: File, root: File) = withContext(Dispatchers.IO) {
        var unpacked = 0L
        var entriesSeen = 0
        val buffer = ByteArray(64 * 1024)
        ZipFile(pack).use { zip ->
            for (prefix in listOf("overrides/", "client-overrides/")) {
                for (entry in zip.entries()) {
                    ensureActive()
                    if (!entry.name.startsWith(prefix) || entry.name == prefix) continue
                    if (++entriesSeen > maxEntries) throw MrpackException("В архиве слишком много файлов")
                    val target = PathSafety.resolve(root, entry.name.removePrefix(prefix))
                    if (entry.isDirectory) {
                        target.mkdirs()
                        continue
                    }
                    target.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { output ->
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                unpacked += count
                                if (unpacked > maxUnpackedBytes) throw MrpackException("Архив распаковывается в слишком большой объём")
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Собирает .mrpack: файлы с Modrinth попадают в список ссылок, остальные в `overrides`. */
class MrpackExporter(private val api: ModrinthApi) {
    private val linkedFolders = listOf("mods", "resourcepacks", "shaderpacks")
    private val copiedFolders = linkedFolders + "config"
    private val copiedFiles = listOf("options.txt")
    private val json = Json { prettyPrint = true; encodeDefaults = false; explicitNulls = false }

    suspend fun export(
        instanceDir: File,
        output: File,
        name: String,
        versionId: String,
        gameVersion: String,
        loader: Loader,
        loaderVersion: String?,
        summary: String? = null,
    ): MrpackIndex = withContext(Dispatchers.IO) {
        if (loader != Loader.VANILLA) {
            require(!loaderVersion.isNullOrBlank()) { "Для ${loader.id} нужна версия загрузчика" }
        }
        val all = copiedFolders.flatMap { folder ->
            File(instanceDir, folder).walkTopDown().filter { it.isFile && !it.name.endsWith(".part") }.toList()
        } + copiedFiles.map { File(instanceDir, it) }.filter { it.isFile }

        fun relative(file: File) = file.relativeTo(instanceDir).invariantSeparatorsPath
        val hashes = all.filter { relative(it).substringBefore('/') in linkedFolders }
            .associateWith { Hashing.sha512(it) }
        val known = if (hashes.isEmpty()) emptyMap() else api.versionsByHashes(hashes.values.toList())

        val linked = hashes.mapNotNull { (file, sha512) ->
            val remote = known[sha512]?.files?.firstOrNull { it.hashes["sha512"].equals(sha512, ignoreCase = true) }
                ?: return@mapNotNull null
            if (runCatching { URI(remote.url).host }.getOrNull() !in MrpackParser.allowedHosts) return@mapNotNull null
            file to MrpackFile(
                path = relative(file),
                hashes = mapOf("sha1" to Hashing.sha1(file), "sha512" to sha512),
                downloads = listOf(remote.url),
                fileSize = file.length(),
            )
        }.toMap()

        val index = MrpackIndex(
            formatVersion = 1,
            game = "minecraft",
            versionId = versionId,
            name = name,
            summary = summary,
            files = linked.values.sortedBy { it.path },
            dependencies = buildMap {
                put("minecraft", gameVersion)
                loader.packDependency?.let { put(it, loaderVersion!!) }
            },
        )

        val part = File(output.absoluteFile.parentFile!!, output.name + ".part")
        try {
            ZipOutputStream(part.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(MrpackParser.INDEX_NAME))
                zip.write(json.encodeToString(MrpackIndex.serializer(), index).toByteArray())
                zip.closeEntry()
                for (file in all.filterNot { it in linked }) {
                    ensureActive()
                    zip.putNextEntry(ZipEntry("overrides/" + relative(file)))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            part.replaceTo(output)
        } finally {
            part.delete()
        }
        index
    }
}

private fun InputStream.readLimited(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val count = read(buffer)
        if (count < 0) return out.toByteArray()
        if (out.size() + count > limit) throw MrpackException("Файл описания сборки слишком большой")
        out.write(buffer, 0, count)
    }
}
