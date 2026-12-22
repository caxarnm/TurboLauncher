package dev.turbolauncher.core

import dev.turbolauncher.modrinth.HttpUrlTransport
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Удобный вход для Java-кода приложения. */
object TurboFactory {
    fun interface JarSource {
        @Throws(IOException::class)
        fun open(): InputStream
    }

    @JvmStatic
    fun create(root: File, versionsDir: File, userAgent: String, pocketUi: JarSource): TurboCore =
        TurboCore(root, versionsDir, HttpUrlTransport(userAgent), { pocketUi.open() })
}
