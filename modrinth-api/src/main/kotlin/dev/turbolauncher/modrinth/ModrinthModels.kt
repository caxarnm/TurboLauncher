package dev.turbolauncher.modrinth

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class ProjectType(val id: String, val usesLoader: Boolean) {
    MODPACK("modpack", true),
    MOD("mod", true),
    SHADER("shader", false),
    RESOURCE_PACK("resourcepack", false),
}

enum class Loader(val id: String, val packDependency: String?) {
    VANILLA("minecraft", null),
    FABRIC("fabric", "fabric-loader"),
    QUILT("quilt", "quilt-loader"),
    FORGE("forge", "forge"),
    NEOFORGE("neoforge", "neoforge");

    /** Quilt запускает и моды, собранные для Fabric. */
    val compatibleIds: List<String>
        get() = if (this == QUILT) listOf(QUILT.id, FABRIC.id) else listOf(id)
}

enum class SortIndex(val id: String) {
    RELEVANCE("relevance"),
    DOWNLOADS("downloads"),
    FOLLOWS("follows"),
    NEWEST("newest"),
    UPDATED("updated"),
}

data class SearchRequest(
    val query: String = "",
    val type: ProjectType = ProjectType.MODPACK,
    val gameVersion: String? = null,
    val loader: Loader? = null,
    val categories: List<String> = emptyList(),
    val sort: SortIndex = SortIndex.RELEVANCE,
    val offset: Int = 0,
    val limit: Int = 20,
)

@Serializable
data class SearchPage(
    val hits: List<SearchHit> = emptyList(),
    val offset: Int = 0,
    val limit: Int = 0,
    @SerialName("total_hits") val totalHits: Int = 0,
) {
    val nextOffset: Int? get() = (offset + hits.size).takeIf { hits.isNotEmpty() && it < totalHits }
}

@Serializable
data class SearchHit(
    @SerialName("project_id") val projectId: String,
    val slug: String? = null,
    @SerialName("project_type") val projectType: String = "",
    val title: String = "",
    val description: String = "",
    val author: String = "",
    val categories: List<String> = emptyList(),
    val versions: List<String> = emptyList(),
    val downloads: Long = 0,
    val follows: Long = 0,
    @SerialName("icon_url") val iconUrl: String? = null,
)

@Serializable
data class Project(
    val id: String,
    val slug: String? = null,
    val title: String = "",
    val description: String = "",
    val body: String = "",
    @SerialName("project_type") val projectType: String = "",
    @SerialName("game_versions") val gameVersions: List<String> = emptyList(),
    val loaders: List<String> = emptyList(),
    val downloads: Long = 0,
    @SerialName("icon_url") val iconUrl: String? = null,
)

@Serializable
data class ProjectVersion(
    val id: String,
    @SerialName("project_id") val projectId: String,
    val name: String = "",
    @SerialName("version_number") val versionNumber: String = "",
    @SerialName("version_type") val versionType: String = "release",
    @SerialName("date_published") val datePublished: String = "",
    @SerialName("game_versions") val gameVersions: List<String> = emptyList(),
    val loaders: List<String> = emptyList(),
    val files: List<VersionFile> = emptyList(),
    val dependencies: List<VersionDependency> = emptyList(),
) {
    val primaryFile: VersionFile? get() = files.firstOrNull { it.primary } ?: files.firstOrNull()

    fun supports(gameVersion: String, loader: Loader): Boolean =
        gameVersion in gameVersions && loaders.any { it in loader.compatibleIds }
}

@Serializable
data class VersionFile(
    val url: String,
    val filename: String,
    val size: Long = 0,
    val primary: Boolean = false,
    val hashes: Map<String, String> = emptyMap(),
)

@Serializable
data class VersionDependency(
    @SerialName("project_id") val projectId: String? = null,
    @SerialName("version_id") val versionId: String? = null,
    @SerialName("file_name") val fileName: String? = null,
    @SerialName("dependency_type") val type: String = "required",
)

/** Из списка версий выбирает самую новую стабильную, затем beta, затем alpha. */
fun List<ProjectVersion>.newestStable(): ProjectVersion? {
    fun rank(type: String) = when (type) {
        "release" -> 2
        "beta" -> 1
        else -> 0
    }
    return maxWithOrNull(compareBy({ rank(it.versionType) }, { it.datePublished }))
}
