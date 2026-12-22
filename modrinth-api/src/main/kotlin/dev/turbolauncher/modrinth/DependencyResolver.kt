package dev.turbolauncher.modrinth

data class ResolvedMod(val version: ProjectVersion, val requestedByUser: Boolean)

data class DependencyPlan(
    val mods: List<ResolvedMod>,
    /** Нужные проекты, для которых нет версии под эту игру и загрузчик. */
    val missing: List<String>,
    /** Пары модов, которые их авторы пометили как несовместимые. */
    val conflicts: List<Pair<String, String>>,
    val optionalProjectIds: Set<String>,
) {
    val isInstallable: Boolean get() = missing.isEmpty() && conflicts.isEmpty()
}

/** Обходит обязательные зависимости вширь; каждый проект ставится в одном экземпляре. */
class DependencyResolver(private val api: ModrinthApi) {

    suspend fun resolve(
        roots: List<ProjectVersion>,
        gameVersion: String,
        loader: Loader,
        installedProjectIds: Set<String> = emptySet(),
    ): DependencyPlan {
        val chosen = LinkedHashMap<String, ResolvedMod>()
        roots.forEach { chosen.putIfAbsent(it.projectId, ResolvedMod(it, requestedByUser = true)) }

        val queue = ArrayDeque(chosen.values.map { it.version })
        val missing = LinkedHashSet<String>()
        val optional = LinkedHashSet<String>()
        val incompatible = LinkedHashSet<Pair<String, String>>()

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (dependency in current.dependencies) {
                when (dependency.type) {
                    "required" -> {
                        val known = dependency.projectId
                        if (known != null && (known in chosen || known in installedProjectIds || known in missing)) continue
                        val version = findVersion(dependency, gameVersion, loader)
                        if (version == null) {
                            missing += known ?: dependency.versionId ?: dependency.fileName ?: "неизвестная зависимость"
                        } else if (version.projectId !in chosen && version.projectId !in installedProjectIds) {
                            chosen[version.projectId] = ResolvedMod(version, requestedByUser = false)
                            queue += version
                        }
                    }
                    "optional" -> dependency.projectId?.let { optional += it }
                    "incompatible" -> dependency.projectId?.let { incompatible += current.projectId to it }
                    // embedded: библиотека уже лежит внутри jar
                }
            }
        }

        val present = chosen.keys + installedProjectIds
        return DependencyPlan(
            mods = chosen.values.toList(),
            missing = missing.toList(),
            conflicts = incompatible.filter { it.second in present },
            optionalProjectIds = optional - present,
        )
    }

    private suspend fun findVersion(
        dependency: VersionDependency,
        gameVersion: String,
        loader: Loader,
    ): ProjectVersion? {
        val pinned = dependency.versionId?.let { api.version(it) }
        if (pinned != null && pinned.supports(gameVersion, loader)) return pinned
        val projectId = dependency.projectId ?: pinned?.projectId ?: return null
        return api.versions(projectId, gameVersion, loader).newestStable()
    }
}
