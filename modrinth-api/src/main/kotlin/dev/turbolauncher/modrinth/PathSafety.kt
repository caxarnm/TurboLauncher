package dev.turbolauncher.modrinth

import java.io.File
import java.io.IOException

class UnsafePathException(path: String) : IOException("Недопустимый путь в архиве: $path")

/** Не даёт файлам из чужой сборки попасть за пределы папки профиля. */
object PathSafety {
    private val drivePrefix = Regex("^[A-Za-z]:.*")

    fun check(path: String): String {
        val bad = path.isBlank() ||
            path.startsWith("/") ||
            path.contains('\\') ||
            path.any { it.code < 0x20 } ||
            drivePrefix.matches(path) ||
            path.removeSuffix("/").split('/').any { it.isEmpty() || it == "." || it == ".." }
        if (bad) throw UnsafePathException(path)
        return path
    }

    fun resolve(root: File, path: String): File {
        val target = File(root, check(path)).canonicalFile
        // Повторная проверка после раскрытия символических ссылок.
        if (!target.path.startsWith(root.canonicalPath + File.separator)) throw UnsafePathException(path)
        return target
    }
}
