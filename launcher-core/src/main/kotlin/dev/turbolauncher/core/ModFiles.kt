package dev.turbolauncher.core

import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.zip.ZipFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Serializable
data class ModInfo(
    val file: String,
    val id: String,
    val name: String,
    val description: String,
    val enabled: Boolean,
    val icon: String? = null,
)

/** Моды в папке сборки. Отключённый мод переименован в `.jar.disabled`. */
class ModFiles(private val folder: File) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun list(): List<ModInfo> = jars().map(::read).sortedBy { it.name.lowercase() }

    fun setEnabled(fileName: String, enabled: Boolean) {
        val file = find(fileName)
        val clean = file.name.removeSuffix(DISABLED)
        val target = File(folder, if (enabled) clean else clean + DISABLED)
        if (target != file && !file.renameTo(target)) throw IOException("Не удалось изменить мод $clean")
    }

    fun delete(fileName: String) {
        if (!find(fileName).delete()) throw IOException("Не удалось удалить мод")
    }

    fun byId(id: String): ModInfo? = list().firstOrNull { it.id == id }

    fun jars(): List<File> = folder.listFiles { file ->
        file.isFile && (file.name.endsWith(".jar") || file.name.endsWith(".jar$DISABLED"))
    }?.toList().orEmpty()

    private fun find(fileName: String): File =
        jars().firstOrNull { it.name == fileName } ?: throw IOException("Мод не найден: $fileName")

    private fun read(file: File): ModInfo {
        val enabled = !file.name.endsWith(DISABLED)
        val plain = file.name.removeSuffix(DISABLED).removeSuffix(".jar")
        val fallback = ModInfo(file.name, plain, plain, "", enabled)
        return try {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry("fabric.mod.json") ?: zip.getEntry("quilt.mod.json") ?: return fallback
                val root = json.parseToJsonElement(zip.getInputStream(entry).use { it.readBytes().decodeToString() })
                val mod = root as? JsonObject ?: return fallback
                fun text(key: String) = (mod[key] as? JsonPrimitive)?.contentOrNull
                ModInfo(
                    file = file.name,
                    id = text("id") ?: plain,
                    name = text("name") ?: text("id") ?: plain,
                    description = text("description").orEmpty().lineSequence().firstOrNull().orEmpty().take(140),
                    enabled = enabled,
                    icon = iconPath(mod)?.let { icon(zip, it) },
                )
            }
        } catch (_: Exception) {
            // Чужой файл может быть повреждён; список модов из-за него пропадать не должен.
            fallback
        }
    }

    private fun iconPath(mod: JsonObject): String? = when (val icon = mod["icon"]) {
        is JsonPrimitive -> icon.contentOrNull
        is JsonObject -> (icon.entries.minByOrNull { it.key.toIntOrNull() ?: Int.MAX_VALUE }?.value as? JsonPrimitive)?.contentOrNull
        is JsonArray, null -> null
    }

    private fun icon(zip: ZipFile, path: String): String? {
        val entry = zip.getEntry(path.removePrefix("/").removePrefix("./")) ?: return null
        if (!path.endsWith(".png") || entry.size > MAX_ICON) return null
        val bytes = zip.getInputStream(entry).use { it.readBytes() }
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes)
    }

    companion object {
        const val DISABLED = ".disabled"
        private const val MAX_ICON = 96 * 1024L
    }
}
