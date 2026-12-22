package dev.turbolauncher.core

import kotlinx.serialization.Serializable

@Serializable
data class CrashReport(
    val title: String,
    val text: String,
    /** id мода с Modrinth, который нужно доставить. */
    val installMod: String? = null,
    /** id мода из fabric.mod.json, который стоит отключить. */
    val disableMod: String? = null,
    val lessMemory: Boolean = false,
)

/** Переводит журнал игры в понятное объяснение. */
object CrashAnalyzer {
    private val fabricMissing = Regex(
        """[Mm]od '([^']+)' \(([\w-]+)\).*? requires (?:any version|version|a version)?.*?of (?:mod )?(?:'([^']+)' \()?([\w-]+)\)?, which is missing""",
    )
    private val fabricWrong = Regex(
        """[Mm]od '([^']+)' \(([\w-]+)\).*? requires (.+?) of (?:mod )?(?:'([^']+)' \()?([\w-]+)\)?, but only the wrong version is present""",
    )
    private val fabricConflict = Regex("""[Mm]od '([^']+)' \(([\w-]+)\).*? is incompatible with .*?(?:'([^']+)' \()?([\w-]+)\)?[,!]""")
    private val mixinOwner = Regex("""(?:Mixin apply for mod|from mod|for mod) ([\w-]+)(?: failed| ->)""")
    private val entrypoint = Regex("""Could not execute entrypoint stage '\w+' due to errors, provided by '([\w-]+)'""")
    private val exitCode = Regex("""Java Exit code: (-?\d+)""")

    /** id зависимостей, которые на Modrinth называются иначе. */
    private val modrinthNames = mapOf("fabric" to "fabric-api", "fabric-language-kotlin" to "fabric-language-kotlin")

    fun analyze(log: String): CrashReport? {
        val code = exitCode.findAll(log).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
        if (code == 0) return null

        fabricMissing.find(log)?.let { match ->
            val (mod, id, needName, needId) = match.destructured
            if (needId == "java" || needId == "minecraft") return@let
            val need = needName.ifEmpty { needId }
            return CrashReport(
                "Моду «$mod» не хватает другого мода",
                "Ему нужен «$need», а его нет в сборке. Скачайте его или отключите «$mod».",
                installMod = modrinthNames[needId] ?: needId,
                disableMod = id,
            )
        }
        fabricWrong.find(log)?.let { match ->
            val (mod, id, version, needName, needId) = match.destructured
            val need = needName.ifEmpty { needId }
            return CrashReport(
                "Мод «$mod» не подходит к этой сборке",
                "Ему нужна другая версия «$need» ($version). Проще всего отключить «$mod».",
                disableMod = id,
            )
        }
        fabricConflict.find(log)?.let { match ->
            val (mod, id, otherName, otherId) = match.destructured
            return CrashReport(
                "Моды мешают друг другу",
                "«$mod» не работает вместе с «${otherName.ifEmpty { otherId }}». Отключите один из них.",
                disableMod = id,
            )
        }
        if ("OutOfMemoryError" in log || "Out of memory" in log || "Could not reserve enough space" in log) {
            return CrashReport(
                "Игре не хватило памяти",
                "Закройте другие приложения и выберите режим «Максимум FPS». Если модов много, отключите тяжёлые.",
                lessMemory = true,
            )
        }
        if ("PojavLauncher" in log && "using Sodium" in log) {
            return CrashReport(
                "Sodium не запустился без Podium",
                "Sodium сам останавливает игру в лаунчерах для телефона. Нужен мод Podium.",
                installMod = "podium",
                disableMod = "sodium",
            )
        }
        if ("UnsupportedClassVersionError" in log) {
            return CrashReport(
                "Мод собран для более новой Java",
                "Один из модов не подходит к этой версии игры. Верните копию сборки, сделанную до установки последнего мода.",
            )
        }
        if ("No space left on device" in log || "ENOSPC" in log) {
            return CrashReport("На телефоне кончилось место", "Освободите хотя бы 1 ГБ и запустите игру снова.")
        }
        (entrypoint.find(log) ?: mixinOwner.find(log))?.groupValues?.get(1)?.let { id ->
            if (id !in setOf("minecraft", "fabricloader", "java", "mixinextras")) {
                return CrashReport(
                    "Игра закрылась из-за мода «$id»",
                    "Он не смог запуститься. Отключите его и попробуйте снова.",
                    disableMod = id,
                )
            }
        }
        val crashed = code != null || "---- Minecraft Crash Report ----" in log
        return if (!crashed) null else CrashReport(
            "Игра закрылась с ошибкой",
            "Точную причину по журналу определить не удалось. Верните последнюю копию сборки или отключите недавно добавленные моды.",
        )
    }
}
