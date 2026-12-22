package dev.turbolauncher.core

import dev.turbolauncher.modrinth.HttpStatusException
import dev.turbolauncher.modrinth.HttpTransport
import dev.turbolauncher.modrinth.Loader
import java.io.File
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Ставит Fabric или Quilt: кладёт описание версии туда, где его ждёт движок. */
class LoaderInstaller(
    private val http: HttpTransport,
    private val versionsDir: File,
    private val fabricUrl: String = "https://meta.fabricmc.net/v2",
    private val quiltUrl: String = "https://meta.quiltmc.org/v3",
) {
    data class Installed(val versionId: String, val loaderVersion: String?)

    suspend fun install(loader: Loader, gameVersion: String, loaderVersion: String? = null): Installed {
        if (loader == Loader.VANILLA) return Installed(gameVersion, null)
        val base = when (loader) {
            Loader.FABRIC -> fabricUrl
            Loader.QUILT -> quiltUrl
            else -> throw TurboException("Загрузчик ${loader.id} пока не поддерживается. Выберите Fabric.")
        }
        val version = loaderVersion ?: newest(base, gameVersion, loader)
        val text = http.getText("$base/versions/loader/${encode(gameVersion)}/${encode(version)}/profile/json")
        val id = Json.parseToJsonElement(text).jsonObject.getValue("id").jsonPrimitive.content
        if (!id.matches(Regex("""[\w.+-]+"""))) throw TurboException("Сервер загрузчика прислал неверный ответ")
        File(versionsDir, "$id/$id.json").writeAtomically(text)
        return Installed(id, version)
    }

    private suspend fun newest(base: String, gameVersion: String, loader: Loader): String {
        val list = try {
            Json.parseToJsonElement(http.getText("$base/versions/loader/${encode(gameVersion)}")).jsonArray
        } catch (e: HttpStatusException) {
            if (e.status in 400..404) null else throw e
        }
        val versions = list.orEmpty().map { it.jsonObject.getValue("loader").jsonObject }
        val best = versions.firstOrNull {
            it["stable"]?.jsonPrimitive?.booleanOrNull ?: ("beta" !in it.getValue("version").jsonPrimitive.content)
        } ?: versions.firstOrNull()
        return best?.getValue("version")?.jsonPrimitive?.content
            ?: throw TurboException("Для Minecraft $gameVersion нет загрузчика ${loader.id}")
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
