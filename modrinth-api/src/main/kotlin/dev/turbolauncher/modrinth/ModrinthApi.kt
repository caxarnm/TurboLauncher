package dev.turbolauncher.modrinth

import java.net.URLEncoder
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Клиент Modrinth API v2. Чтение публичных данных не требует токена. */
class ModrinthApi(
    private val transport: HttpTransport,
    private val baseUrl: String = "https://api.modrinth.com/v2",
    private val maxAttempts: Int = 3,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun search(request: SearchRequest): SearchPage {
        val url = url(
            "/search",
            "query" to request.query.trim(),
            "facets" to buildFacets(request),
            "index" to request.sort.id,
            "offset" to request.offset.coerceAtLeast(0).toString(),
            "limit" to request.limit.coerceIn(1, 100).toString(),
        )
        return json.decodeFromString(SearchPage.serializer(), call { transport.getText(url) })
    }

    suspend fun project(idOrSlug: String): Project =
        json.decodeFromString(Project.serializer(), call { transport.getText(url("/project/${encode(idOrSlug)}")) })

    /** Версии проекта, подходящие под игру и загрузчик. Несуществующий проект даёт пустой список. */
    suspend fun versions(idOrSlug: String, gameVersion: String?, loader: Loader?): List<ProjectVersion> {
        val params = buildList {
            if (gameVersion != null) add("game_versions" to jsonArray(listOf(gameVersion)))
            if (loader != null) add("loaders" to jsonArray(loader.compatibleIds))
            add("include_changelog" to "false")
        }
        val url = url("/project/${encode(idOrSlug)}/version", *params.toTypedArray())
        return try {
            json.decodeFromString(ListSerializer(ProjectVersion.serializer()), call { transport.getText(url) })
        } catch (e: HttpStatusException) {
            if (e.status == 404) emptyList() else throw e
        }
    }

    suspend fun version(versionId: String): ProjectVersion? = try {
        json.decodeFromString(
            ProjectVersion.serializer(),
            call { transport.getText(url("/version/${encode(versionId)}")) },
        )
    } catch (e: HttpStatusException) {
        if (e.status == 404) null else throw e
    }

    /** Находит версии по SHA-512 файлов. Неизвестные Modrinth файлы в ответ не попадают. */
    suspend fun versionsByHashes(sha512: List<String>): Map<String, ProjectVersion> {
        val result = HashMap<String, ProjectVersion>()
        for (chunk in sha512.distinct().chunked(100)) {
            val body = json.encodeToString(HashQuery.serializer(), HashQuery(chunk, "sha512"))
            val response = call { transport.postJson(url("/version_files"), body) }
            val found = json.decodeFromString(
                MapSerializer(String.serializer(), ProjectVersion.serializer()),
                response,
            )
            found.filterTo(result) { it.key in chunk }
        }
        return result
    }

    private suspend fun <T> call(block: suspend () -> T): T {
        var attempt = 1
        while (true) {
            try {
                return block()
            } catch (e: HttpStatusException) {
                val retryable = e.status == 429 || e.status in 500..599
                if (!retryable || attempt >= maxAttempts) throw e
                val seconds = e.retryAfterSeconds?.coerceIn(1, 60) ?: (1L shl (attempt - 1))
                sleep(seconds * 1000)
                attempt++
            }
        }
    }

    private fun url(path: String, vararg params: Pair<String, String>): String {
        val query = params.filter { it.second.isNotEmpty() }
            .joinToString("&") { (key, value) -> "$key=${encode(value)}" }
        return baseUrl + path + if (query.isEmpty()) "" else "?$query"
    }

    @Serializable
    private data class HashQuery(val hashes: List<String>, val algorithm: String)

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            explicitNulls = false
        }

        /** Внешний список фильтров объединяется через И, внутренний через ИЛИ. */
        fun buildFacets(request: SearchRequest): String {
            val groups = mutableListOf(listOf("project_type:${request.type.id}"))
            request.gameVersion?.let { groups += listOf("versions:$it") }
            // У шейдеров и ресурспаков в этом поле указан не загрузчик модов, поэтому фильтр их бы скрыл.
            request.loader?.takeIf { request.type.usesLoader && it != Loader.VANILLA }?.let { loader ->
                groups += loader.compatibleIds.map { "categories:$it" }
            }
            request.categories.forEach { groups += listOf("categories:$it") }
            return json.encodeToString(ListSerializer(ListSerializer(String.serializer())), groups)
        }

        private fun jsonArray(values: List<String>) =
            json.encodeToString(ListSerializer(String.serializer()), values)

        private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
