package dev.turbolauncher.modrinth

import java.io.File

data class PerformancePackPlan(
    val dependencies: DependencyPlan,
    val skipped: List<Skipped>,
    /** Podium собран под Java 21, поэтому с ним нельзя запускать игру на Java 17. */
    val minimumJava: Int,
) {
    data class Skipped(val slug: String, val reason: Reason)

    enum class Reason { NO_VERSION, RENDERER_UNSUPPORTED, NEEDS_COMPANION }
}

/** Базовый набор модов на производительность для нового Fabric-профиля. */
class PerformancePack(
    private val api: ModrinthApi,
    private val resolver: DependencyResolver = DependencyResolver(api),
) {
    /**
     * @param rendererRunsSodium GL4ES даёт только OpenGL 2.1, и Sodium на нём не работает.
     *   Значение берётся из `Renderer.runsSodium` модуля core-runtime.
     */
    suspend fun plan(
        gameVersion: String,
        loader: Loader,
        rendererRunsSodium: Boolean,
        installedProjectIds: Set<String> = emptySet(),
    ): PerformancePackPlan {
        require(loader == Loader.FABRIC || loader == Loader.QUILT) { "Набор рассчитан на Fabric и Quilt" }
        val roots = mutableListOf<ProjectVersion>()
        val skipped = mutableListOf<PerformancePackPlan.Skipped>()
        fun skip(slug: String, reason: PerformancePackPlan.Reason) {
            skipped += PerformancePackPlan.Skipped(slug, reason)
        }

        for (slug in COMMON) {
            val version = api.versions(slug, gameVersion, loader).newestStable()
            if (version == null) skip(slug, PerformancePackPlan.Reason.NO_VERSION) else roots += version
        }

        var minimumJava = 0
        if (!rendererRunsSodium) {
            skip(SODIUM, PerformancePackPlan.Reason.RENDERER_UNSUPPORTED)
        } else {
            val sodium = api.versions(SODIUM, gameVersion, loader).newestStable()
            val podium = api.versions(PODIUM, gameVersion, loader).newestStable()
            when {
                sodium == null -> skip(SODIUM, PerformancePackPlan.Reason.NO_VERSION)
                // Без Podium Sodium намеренно останавливает игру в Pojav-лаунчерах.
                podium == null || !podiumSupports(sodium.versionNumber) ->
                    skip(SODIUM, PerformancePackPlan.Reason.NEEDS_COMPANION)
                else -> {
                    roots += sodium
                    roots += podium
                    minimumJava = 21
                }
            }
        }
        return PerformancePackPlan(
            dependencies = resolver.resolve(roots, gameVersion, loader, installedProjectIds),
            skipped = skipped,
            minimumJava = minimumJava,
        )
    }

    suspend fun install(
        plan: PerformancePackPlan,
        instanceDir: File,
        downloader: Downloader,
        onProgress: (DownloadProgress) -> Unit = {},
    ): List<File> {
        check(plan.dependencies.isInstallable) {
            "Не хватает модов: ${plan.dependencies.missing}; конфликты: ${plan.dependencies.conflicts}"
        }
        val tasks = plan.dependencies.mods.mapNotNull { mod ->
            mod.version.primaryFile?.let {
                DownloadTask(listOf(it.url), "mods/${it.filename}", it.size, it.hashes["sha512"], it.hashes["sha1"])
            }
        }
        return downloader.downloadAll(tasks, instanceDir, onProgress)
    }

    companion object {
        const val SODIUM = "sodium"
        const val PODIUM = "podium"
        val COMMON = listOf("lithium", "ferrite-core", "entityculling", "immediatelyfast")

        private val sodiumNumber = Regex("""(?:^|-)(\d+)\.(\d+)\.(\d+)(?=-|\+|$)""")

        /** Podium работает с Sodium 0.5.13 и новее. Номер вида `mc1.20.1-0.5.13-fabric`. */
        fun podiumSupports(sodiumVersion: String): Boolean {
            val (major, minor, patch) = sodiumNumber.find(sodiumVersion)?.destructured ?: return false
            val number = listOf(major.toInt(), minor.toInt(), patch.toInt())
            return compareValuesBy(number, listOf(0, 5, 13), { it[0] }, { it[1] }, { it[2] }) >= 0
        }
    }
}
