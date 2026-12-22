package dev.turbolauncher.core

import dev.turbolauncher.modrinth.Hashing
import dev.turbolauncher.modrinth.PathSafety
import java.io.File
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class SnapshotFile(val path: String, val sha1: String, val size: Long, val modified: Long)

@Serializable
data class Snapshot(
    val id: Long,
    val reason: String,
    val withWorlds: Boolean,
    val files: List<SnapshotFile>,
)

/**
 * Копии сборки. Содержимое файлов хранится один раз под именем своего хеша,
 * поэтому десять копий с одинаковыми модами занимают место одной.
 */
class Snapshots(private val instance: File, private val store: File, private val keep: Int = 5) {
    private val objects = File(store, "objects")
    private val json = Json { ignoreUnknownKeys = true }

    fun list(): List<Snapshot> = (store.listFiles { file -> file.name.endsWith(".json") } ?: emptyArray())
        .mapNotNull { runCatching { json.decodeFromString(Snapshot.serializer(), it.readText()) }.getOrNull() }
        .sortedByDescending { it.id }

    fun create(reason: String, withWorlds: Boolean, now: Long = System.currentTimeMillis()): Snapshot {
        val previous = list()
        // Неизменившиеся файлы узнаём по размеру и дате и не читаем заново.
        val known = previous.flatMap { it.files }.associateBy { Triple(it.path, it.size, it.modified) }
        objects.mkdirs()
        val files = tracked(withWorlds).map { file ->
            val path = file.relativeTo(instance).invariantSeparatorsPath
            val size = file.length()
            val modified = file.lastModified()
            val old = known[Triple(path, size, modified)]?.takeIf { File(objects, it.sha1).isFile }
            old ?: SnapshotFile(path, Hashing.sha1(file), size, modified).also { save(file, it.sha1) }
        }
        val id = maxOf(now, (previous.firstOrNull()?.id ?: 0) + 1)
        val snapshot = Snapshot(id, reason, withWorlds, files)
        File(store, "$id.json").writeAtomically(json.encodeToString(Snapshot.serializer(), snapshot))
        prune()
        return snapshot
    }

    /** Возвращает файлы как были. Миры трогает, только если они есть в копии. */
    fun restore(id: Long) {
        val snapshot = list().firstOrNull { it.id == id } ?: throw IOException("Копия не найдена")
        snapshot.files.firstOrNull { !File(objects, it.sha1).isFile }
            ?.let { throw IOException("Копия повреждена: нет файла ${it.path}") }
        val wanted = snapshot.files.associateBy { it.path }
        for (file in tracked(snapshot.withWorlds)) {
            if (file.relativeTo(instance).invariantSeparatorsPath !in wanted) file.delete()
        }
        for (entry in snapshot.files) {
            val target = PathSafety.resolve(instance, entry.path)
            if (target.isFile && target.length() == entry.size &&
                (target.lastModified() == entry.modified || Hashing.sha1(target) == entry.sha1)
            ) continue
            target.parentFile!!.mkdirs()
            val temp = File(target.parentFile, target.name + ".restore")
            File(objects, entry.sha1).copyTo(temp, overwrite = true)
            if (!temp.renameTo(target)) {
                target.delete()
                if (!temp.renameTo(target)) throw IOException("Не удалось вернуть ${entry.path}")
            }
            target.setLastModified(entry.modified)
        }
    }

    private fun tracked(withWorlds: Boolean): List<File> {
        val folders = listOf("mods", "config") + if (withWorlds) listOf("saves") else emptyList()
        return folders.flatMap { folder ->
            File(instance, folder).walkTopDown()
                .filter { it.isFile && !it.name.endsWith(".part") && it.name != "session.lock" }.toList()
        } + listOf(File(instance, "options.txt")).filter { it.isFile }
    }

    private fun save(file: File, sha1: String) {
        val target = File(objects, sha1)
        if (target.isFile) return
        val temp = File(objects, "$sha1.tmp")
        file.copyTo(temp, overwrite = true)
        if (!temp.renameTo(target)) throw IOException("Не хватает места для копии")
    }

    /** Старые копии удаляются, но последняя копия с мирами остаётся всегда. */
    private fun prune() {
        val all = list()
        val keepIds = (all.take(keep) + listOfNotNull(all.firstOrNull { it.withWorlds })).map { it.id }.toSet()
        all.filter { it.id !in keepIds }.forEach { File(store, "${it.id}.json").delete() }
        val used = all.filter { it.id in keepIds }.flatMap { it.files }.map { it.sha1 }.toSet()
        objects.listFiles()?.filter { it.name !in used }?.forEach { it.delete() }
    }
}

internal fun File.writeAtomically(text: String) {
    parentFile?.mkdirs()
    val temp = File(parentFile, "$name.tmp")
    temp.writeText(text)
    if (!temp.renameTo(this)) {
        delete()
        if (!temp.renameTo(this)) throw IOException("Не удалось сохранить $name")
    }
}
