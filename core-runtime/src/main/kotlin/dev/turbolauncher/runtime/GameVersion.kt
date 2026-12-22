package dev.turbolauncher.runtime

/**
 * Версия Minecraft в сравнимом виде. Понимает релизы старого формата (1.12.2, 1.21.1),
 * нового (26.1), предрелизы (1.21-pre1) и снапшоты вида 24w14a.
 */
class GameVersion private constructor(val id: String, private val parts: List<Int>) : Comparable<GameVersion> {

    /** Минимальная версия Java, которую требует сама игра. */
    val requiredJava: Int
        get() = when {
            this >= V26_1 -> 25
            this >= V1_20_5 -> 21
            this >= V1_18 -> 17
            this >= V1_17 -> 16
            else -> 8
        }

    override fun compareTo(other: GameVersion): Int {
        for (i in 0 until maxOf(parts.size, other.parts.size)) {
            val diff = parts.getOrElse(i) { 0 }.compareTo(other.parts.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    override fun equals(other: Any?) = other is GameVersion && compareTo(other) == 0
    override fun hashCode() = parts.dropLastWhile { it == 0 }.hashCode()
    override fun toString() = id

    companion object {
        private val release = Regex("""^(\d+)\.(\d+)(?:\.(\d+))?(?:[- ].*)?$""")
        private val snapshot = Regex("""^(\d{2})w(\d{2})[a-z~].*$""")

        val V1_13 = of(1, 13)
        val V1_16 = of(1, 16)
        val V1_17 = of(1, 17)
        val V1_18 = of(1, 18)
        val V1_19 = of(1, 19)
        val V1_20_5 = of(1, 20, 5)
        val V26_1 = of(26, 1)

        private fun of(vararg parts: Int) = GameVersion(parts.joinToString("."), parts.toList())

        fun parse(id: String): GameVersion {
            val text = id.trim()
            release.matchEntire(text)?.let { match ->
                return GameVersion(text, match.groupValues.drop(1).filter { it.isNotEmpty() }.map { it.toInt() })
            }
            snapshot.matchEntire(text)?.let { match ->
                val week = match.groupValues[1].toInt() * 100 + match.groupValues[2].toInt()
                return GameVersion(text, snapshotBase(week))
            }
            throw IllegalArgumentException("Не удалось распознать версию Minecraft: $id")
        }

        /** Снапшот приравнивается к релизу, требования которого к Java он уже получил. */
        private fun snapshotBase(week: Int): List<Int> = when {
            week >= 2414 -> listOf(1, 20, 5)
            week >= 2144 -> listOf(1, 18)
            week >= 2119 -> listOf(1, 17)
            week >= 2006 -> listOf(1, 16)
            week >= 1743 -> listOf(1, 13)
            else -> listOf(1, 12)
        }
    }
}
