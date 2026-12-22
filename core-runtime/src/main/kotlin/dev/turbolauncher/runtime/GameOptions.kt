package dev.turbolauncher.runtime

import java.io.File

/** Стартовые настройки графики в options.txt. */
object GameOptions {
    fun forConfig(config: TurboConfig): Map<String, String> {
        val version = GameVersion.parse(config.gameVersion)
        return buildMap {
            put("renderDistance", config.preset.renderDistance.toString())
            put("maxFps", config.preset.fpsLimit.toString())
            put("enableVsync", "false")
            put("guiScale", config.guiScale.toString())
            put("mipmapLevels", "2")
            put("particles", "1")
            put("entityShadows", "false")
            // С 1.19 строковые значения хранятся в кавычках.
            put("renderClouds", if (version >= GameVersion.V1_19) "\"false\"" else "false")
            if (version >= GameVersion.V1_13) put("biomeBlendRadius", "0")
            if (version >= GameVersion.V1_16) {
                put("graphicsMode", "0")
                put("entityDistanceScaling", "0.75")
            } else {
                put("fancyGraphics", "false")
            }
            if (version >= GameVersion.V1_18) {
                put("simulationDistance", config.preset.simulationDistance.toString())
            }
        }
    }

    /**
     * Добавляет значения в options.txt, сохраняя остальные строки.
     * @param overwrite false — не трогать то, что игрок уже настроил.
     */
    fun merge(existing: String, values: Map<String, String>, overwrite: Boolean): String {
        val rest = LinkedHashMap(values)
        val lines = existing.lineSequence().filter { it.isNotBlank() }.map { line ->
            val key = line.substringBefore(':')
            val value = rest.remove(key)
            if (value != null && overwrite) "$key:$value" else line
        }.toMutableList()
        rest.forEach { (key, value) -> lines += "$key:$value" }
        return lines.joinToString("\n", postfix = "\n")
    }

    fun apply(instanceDir: File, config: TurboConfig, overwrite: Boolean) {
        val file = File(instanceDir, "options.txt")
        val existing = if (file.isFile) file.readText() else ""
        instanceDir.mkdirs()
        file.writeText(merge(existing, forConfig(config), overwrite))
    }
}
