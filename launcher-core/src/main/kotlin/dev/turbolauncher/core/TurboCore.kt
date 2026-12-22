package dev.turbolauncher.core

import dev.turbolauncher.modrinth.DependencyPlan
import dev.turbolauncher.modrinth.DependencyResolver
import dev.turbolauncher.modrinth.DownloadProgress
import dev.turbolauncher.modrinth.DownloadTask
import dev.turbolauncher.modrinth.Downloader
import dev.turbolauncher.modrinth.Hashing
import dev.turbolauncher.modrinth.HttpStatusException
import dev.turbolauncher.modrinth.HttpTransport
import dev.turbolauncher.modrinth.InstallStage
import dev.turbolauncher.modrinth.Loader
import dev.turbolauncher.modrinth.ModrinthApi
import dev.turbolauncher.modrinth.MrpackInstaller
import dev.turbolauncher.modrinth.MrpackParser
import dev.turbolauncher.modrinth.PerformancePack
import dev.turbolauncher.modrinth.ProjectType
import dev.turbolauncher.modrinth.ProjectVersion
import dev.turbolauncher.modrinth.SearchRequest
import dev.turbolauncher.modrinth.SortIndex
import dev.turbolauncher.modrinth.newestStable
import dev.turbolauncher.runtime.DeviceState
import dev.turbolauncher.runtime.FpsPreset
import dev.turbolauncher.runtime.GameOptions
import dev.turbolauncher.runtime.GameVersion
import dev.turbolauncher.runtime.Renderer
import dev.turbolauncher.runtime.Snapdragon685Profile
import dev.turbolauncher.runtime.toEnginePreferences
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Ошибка с текстом, который можно показать игроку. */
class TurboException(message: String, cause: Throwable? = null) : IOException(message, cause)

@Serializable
data class Build(
    val id: String,
    val name: String,
    val gameVersion: String,
    val loader: Loader,
    val loaderVersion: String? = null,
    val versionId: String,
    val preset: FpsPreset = FpsPreset.TURBO,
    /** null — ещё не спрашивали, какой интерфейс нужен в игре. */
    val pocketUi: Boolean? = null,
    val minimumJava: Int = 0,
    val appliedPreset: FpsPreset? = null,
)

/** Что передать движку перед запуском игры. */
class LaunchPlan(
    val buildId: String,
    val name: String,
    val versionId: String,
    val gameDir: String,
    val renderer: String,
    val javaArgs: String,
    val preferences: Map<String, Any>,
    val pocketUi: Boolean,
)

fun interface ProgressSink {
    /** @param fraction от 0 до 1 либо -1, если точный ход неизвестен. */
    fun report(text: String, fraction: Float)
}

/**
 * Вся логика лаунчера за одной дверью: экран присылает имя команды и JSON, назад получает JSON.
 * Вызовы блокируют поток, поэтому их нужно делать не из потока интерфейса.
 */
class TurboCore(
    private val root: File,
    versionsDir: File,
    private val http: HttpTransport,
    private val pocketUiJar: () -> InputStream,
    private val api: ModrinthApi = ModrinthApi(http),
    private val loaders: LoaderInstaller = LoaderInstaller(http, versionsDir),
    private val downloader: Downloader = Downloader(http),
) {
    private val buildsDir = File(root, "builds")
    private val backupsDir = File(root, "backups")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    init {
        // Недокачанные установки старше трёх дней уже никто не продолжит.
        val limit = System.currentTimeMillis() - 3L * 24 * 3600 * 1000
        buildsDir.listFiles()?.filter { it.name.startsWith(".install-") && it.lastModified() < limit }
            ?.forEach { it.deleteRecursively() }
    }

    @Throws(IOException::class)
    fun call(method: String, argsJson: String, device: DeviceState, progress: ProgressSink): String = runBlocking {
        val args = json.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject
        val result: JsonElement = try {
            when (method) {
                "state" -> state(device)
                "create" -> create(args, device, progress)
                "update" -> update(args)
                "remove" -> remove(args)
                "mods" -> json.encodeToJsonElement(modFiles(build(args)).list())
                "setMod" -> setMod(args)
                "deleteMod" -> deleteMod(args)
                "search" -> search(args)
                "install" -> install(args, device, progress)
                "snapshots" -> snapshots(args)
                "snapshot" -> makeSnapshot(args, progress)
                "restore" -> restore(args, progress)
                "crash" -> crash(args)
                else -> throw TurboException("Неизвестная команда: $method")
            }
        } catch (e: TurboException) {
            throw e
        } catch (e: HttpStatusException) {
            throw TurboException(
                if (e.status == 429) "Слишком много запросов. Подождите минуту." else "Сайт сейчас не отвечает (код ${e.status}). Попробуйте позже.", e,
            )
        } catch (e: java.net.UnknownHostException) {
            throw TurboException("Нет интернета или сайт заблокирован.", e)
        } catch (e: java.net.SocketException) {
            throw TurboException("Связь оборвалась. Попробуйте ещё раз.", e)
        } catch (e: java.net.SocketTimeoutException) {
            throw TurboException("Сайт слишком долго не отвечает. Попробуйте ещё раз.", e)
        } catch (e: javax.net.ssl.SSLException) {
            throw TurboException("Не удалось установить защищённое соединение. Проверьте дату на телефоне и VPN.", e)
        }
        result.toString()
    }

    // ---- сборки ----

    fun builds(): List<Build> = (buildsDir.listFiles { file -> File(file, META).isFile } ?: emptyArray())
        .mapNotNull { runCatching { json.decodeFromString(Build.serializer(), File(it, META).readText()) }.getOrNull() }
        .sortedBy { File(dir(it), META).lastModifiedOrCreated() }

    fun dir(build: Build) = File(buildsDir, build.id)

    private fun File.lastModifiedOrCreated(): Long =
        File(parentFile, CREATED).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: lastModified()

    private fun save(build: Build) = File(dir(build), META).writeAtomically(json.encodeToString(Build.serializer(), build))

    private fun build(args: JsonObject): Build = find(args.text("build") ?: throw TurboException("Сборка не выбрана"))

    private fun find(id: String): Build =
        builds().firstOrNull { it.id == id } ?: throw TurboException("Сборка не найдена")

    private fun modFiles(build: Build) = ModFiles(File(dir(build), "mods"))

    private fun state(device: DeviceState) = buildJsonObject {
        val ram = Snapdragon685Profile.planRam(device)
        put("heapMb", ram.heapMb)
        put("memoryIsTight", ram.memoryIsTight)
        put("tunedForChip", Snapdragon685Profile.matches(device))
        put("builds", buildJsonArray { builds().forEach { add(describe(it)) } })
    }

    private fun describe(build: Build) = buildJsonObject {
        put("id", build.id)
        put("name", build.name)
        put("gameVersion", build.gameVersion)
        put("loader", build.loader.id)
        put("preset", build.preset.ordinal)
        put("ui", build.pocketUi?.let { JsonPrimitive(it) } ?: JsonNull)
        put("renderer", renderer(build).title)
        put("mods", modFiles(build).jars().count { !it.name.endsWith(ModFiles.DISABLED) })
        put("pocket", supportsPocketUi(build))
    }

    private fun supportsPocketUi(build: Build): Boolean {
        val version = GameVersion.parse(build.gameVersion)
        return build.loader in listOf(Loader.FABRIC, Loader.QUILT) &&
            version >= GameVersion.parse("1.21") && version <= GameVersion.parse("1.21.1")
    }

    private fun renderer(build: Build): Renderer = Renderer.recommendedFor(GameVersion.parse(build.gameVersion))

    private suspend fun create(args: JsonObject, device: DeviceState, progress: ProgressSink): JsonElement {
        val name = cleanName(args.text("name"))
        val gameVersion = args.text("gameVersion") ?: "1.21.1"
        val loader = Loader.entries.firstOrNull { it.id == args.text("loader") } ?: Loader.FABRIC
        GameVersion.parse(gameVersion)
        progress.report("Готовлю ${loader.id} для $gameVersion", -1f)
        val installed = loaders.install(loader, gameVersion)
        var build = Build(UUID.randomUUID().toString(), name, gameVersion, loader, installed.loaderVersion, installed.versionId)
        try {
            register(build)
            if (loader == Loader.FABRIC || loader == Loader.QUILT) {
                progress.report("Подбираю моды на скорость", -1f)
                val pack = PerformancePack(api)
                val plan = pack.plan(gameVersion, loader, renderer(build).runsSodium)
                requireInstallable(plan.dependencies)
                pack.install(plan, dir(build), downloader) { progress.report("Скачиваю моды", it) }
                build = build.copy(minimumJava = plan.minimumJava)
                save(build)
            }
        } catch (e: Throwable) {
            dir(build).deleteRecursively()
            throw e
        }
        return describe(build)
    }

    private fun register(build: Build) {
        if (!dir(build).isDirectory && !dir(build).mkdirs()) throw TurboException("Не удалось создать папку сборки")
        File(dir(build), CREATED).writeText(System.currentTimeMillis().toString())
        save(build)
    }

    private fun update(args: JsonObject): JsonElement {
        var build = build(args)
        args.text("name")?.let { build = build.copy(name = cleanName(it)) }
        args.int("preset")?.let { build = build.copy(preset = FpsPreset.entries[it.coerceIn(0, 2)]) }
        args.flag("ui")?.let { wanted ->
            if (wanted && !supportsPocketUi(build)) throw TurboException("Pocket UI работает только с Fabric 1.21 и 1.21.1")
            build = build.copy(pocketUi = wanted)
            applyPocketUi(build)
        }
        save(build)
        return describe(build)
    }

    private fun applyPocketUi(build: Build) {
        val mods = File(dir(build), "mods")
        val target = File(mods, POCKET_JAR)
        val disabled = File(mods, POCKET_JAR + ModFiles.DISABLED)
        if (build.pocketUi == true) {
            mods.mkdirs()
            disabled.delete()
            // Файл всегда берётся из лаунчера, чтобы мод обновлялся вместе с ним.
            pocketUiJar().use { input -> target.outputStream().use { input.copyTo(it) } }
        } else {
            target.delete()
            disabled.delete()
        }
    }

    private fun remove(args: JsonObject): JsonElement {
        val build = build(args)
        if (!dir(build).deleteRecursively()) throw TurboException("Не все файлы сборки удалось удалить")
        File(backupsDir, build.id).deleteRecursively()
        return JsonNull
    }

    // ---- моды ----

    private fun setMod(args: JsonObject): JsonElement {
        val build = build(args)
        val mods = modFiles(build)
        val file = args.text("file") ?: throw TurboException("Мод не выбран")
        val enabled = args.flag("enabled") ?: true
        val mod = mods.list().firstOrNull { it.file == file } ?: throw TurboException("Мод не найден")
        if (args.flag("backup") != false) {
            backup(build, (if (enabled) "перед включением " else "перед отключением ") + mod.name, false)
        }
        mods.setEnabled(file, enabled)
        var note: String? = null
        // Без Podium Sodium останавливает игру, поэтому они переключаются вместе.
        if (mod.id == "podium" && !enabled) {
            mods.byId("sodium")?.takeIf { it.enabled }?.let {
                mods.setEnabled(it.file, false)
                note = "Sodium тоже отключён: без Podium он не запустится"
            }
        }
        if (mod.id == "sodium" && enabled) mods.byId("podium")?.takeIf { !it.enabled }?.let { mods.setEnabled(it.file, true) }
        if (mod.id == "pocketui") save(build.copy(pocketUi = enabled))
        return buildJsonObject { put("note", note) }
    }

    private fun deleteMod(args: JsonObject): JsonElement {
        val build = build(args)
        val file = args.text("file") ?: throw TurboException("Мод не выбран")
        if (args.flag("backup") != false) backup(build, "перед удалением мода", false)
        modFiles(build).delete(file)
        return JsonNull
    }

    private suspend fun search(args: JsonObject): JsonElement {
        val build = args.text("build")?.let(::find)
        val type = ProjectType.entries.firstOrNull { it.id == args.text("type") } ?: ProjectType.MOD
        val query = args.text("query").orEmpty()
        val page = api.search(
            SearchRequest(
                query = query,
                type = type,
                gameVersion = if (type == ProjectType.MODPACK) args.text("gameVersion") ?: build?.gameVersion else build?.gameVersion,
                loader = when {
                    type == ProjectType.MODPACK -> Loader.FABRIC
                    type.usesLoader -> build?.loader
                    else -> null
                },
                sort = if (query.isBlank()) SortIndex.DOWNLOADS else SortIndex.RELEVANCE,
                offset = args.int("offset") ?: 0,
            ),
        )
        return buildJsonObject {
            put("next", page.nextOffset)
            put("items", buildJsonArray {
                page.hits.forEach { hit ->
                    add(buildJsonObject {
                        put("id", hit.projectId)
                        put("title", hit.title)
                        put("description", hit.description)
                        put("icon", hit.iconUrl?.takeIf { it.startsWith("https://cdn.modrinth.com/") })
                    })
                }
            })
        }
    }

    private suspend fun install(args: JsonObject, device: DeviceState, progress: ProgressSink): JsonElement {
        val project = args.text("project") ?: throw TurboException("Ничего не выбрано")
        return when (val type = ProjectType.entries.firstOrNull { it.id == args.text("type") } ?: ProjectType.MOD) {
            ProjectType.MODPACK -> installPack(project, args.text("gameVersion"), progress)
            ProjectType.MOD -> installMod(build(args), project, args.flag("backup") != false, progress)
            else -> installPlain(build(args), project, type, progress)
        }
    }

    private suspend fun installMod(build: Build, project: String, backup: Boolean, progress: ProgressSink): JsonElement {
        if (build.loader == Loader.VANILLA) throw TurboException("В сборке без загрузчика моды не работают. Создайте сборку Fabric.")
        progress.report("Проверяю, что нужно моду", -1f)
        val version = api.versions(project, build.gameVersion, build.loader).newestStable()
            ?: throw TurboException("Для ${build.gameVersion} и ${build.loader.id} этого мода нет")
        val mods = modFiles(build)
        val present = mods.jars().filter { !it.name.endsWith(ModFiles.DISABLED) }
        val hashes = present.associateBy { Hashing.sha512(it) }
        val known = if (hashes.isEmpty()) emptyMap() else api.versionsByHashes(hashes.keys.toList())
        val installed = known.values.map { it.projectId }.toSet()
        if (version.projectId in installed) throw TurboException("Этот мод уже стоит")
        val plan = DependencyResolver(api).resolve(listOf(version), build.gameVersion, build.loader, installed)
        requireInstallable(plan)
        if (backup) backup(build, "перед установкой мода", false)
        downloader.downloadAll(plan.mods.map { task(it.version, "mods") }, dir(build)) { progress.report("Скачиваю", it) }
        // Тот же мод мог лежать отключённым: старый файл больше не нужен.
        val fresh = plan.mods.mapNotNull { it.version.primaryFile?.filename }.toSet()
        fresh.forEach { File(dir(build), "mods/$it${ModFiles.DISABLED}").delete() }
        val extra = plan.mods.size - 1
        return buildJsonObject { put("note", if (extra > 0) "Установлено вместе с нужными модами: $extra" else null) }
    }

    private suspend fun installPlain(build: Build, project: String, type: ProjectType, progress: ProgressSink): JsonElement {
        val version = api.versions(project, build.gameVersion, null).newestStable()
            ?: throw TurboException("Для ${build.gameVersion} версии нет")
        val folder = if (type == ProjectType.SHADER) "shaderpacks" else "resourcepacks"
        downloader.downloadAll(listOf(task(version, folder)), dir(build)) { progress.report("Скачиваю", it) }
        val note = if (type == ProjectType.SHADER) {
            "Скачано. Для шейдеров нужен мод Iris, а на этом телефоне они сильно снизят FPS"
        } else {
            "Скачано. Включите в игре: Настройки → Наборы ресурсов"
        }
        return buildJsonObject { put("note", note) }
    }

    private suspend fun installPack(project: String, gameVersion: String?, progress: ProgressSink): JsonElement {
        progress.report("Ищу подходящую версию сборки", -1f)
        val version = api.versions(project, gameVersion, Loader.QUILT).newestStable()
            ?: throw TurboException("Для Fabric подходящей версии сборки нет")
        val packs = File(root, "cache")
        val downloaded = downloader.downloadAll(listOf(task(version, "packs")), packs) { progress.report("Скачиваю сборку", it) }.single()
        val index = MrpackParser.read(downloaded)
        if (index.loader !in listOf(Loader.FABRIC, Loader.QUILT, Loader.VANILLA)) {
            throw TurboException("Сборка сделана для ${index.loader.id}. Пока поддерживаются только Fabric и Quilt.")
        }
        progress.report("Готовлю загрузчик", -1f)
        val installed = loaders.install(index.loader, index.gameVersion, index.loaderVersion)
        val build = Build(
            UUID.randomUUID().toString(), cleanName(index.name), index.gameVersion, index.loader,
            installed.loaderVersion, installed.versionId,
        )
        buildsDir.mkdirs()
        MrpackInstaller(downloader).install(downloaded, dir(build)) { stage ->
            when (stage) {
                is InstallStage.Downloading -> progress.report("Скачиваю моды сборки", stage.progress)
                InstallStage.Unpacking -> progress.report("Распаковываю", -1f)
            }
        }
        register(build)
        downloaded.delete()
        var note: String? = null
        val mods = modFiles(build)
        if (mods.byId("sodium") != null && mods.byId("podium") == null) {
            val podium = api.versions(PerformancePack.PODIUM, build.gameVersion, build.loader).newestStable()
            if (podium != null) {
                downloader.downloadAll(listOf(task(podium, "mods")), dir(build))
                save(build.copy(minimumJava = 21))
                note = "Добавлен Podium: без него Sodium не запускается на телефоне"
            } else {
                mods.byId("sodium")?.let { mods.setEnabled(it.file, false) }
                note = "Sodium отключён: для этой версии он не работает на телефоне"
            }
        }
        return buildJsonObject {
            describe(find(build.id)).forEach { (key, value) -> put(key, value) }
            put("note", note)
        }
    }

    private fun task(version: ProjectVersion, folder: String): DownloadTask {
        val file = version.primaryFile ?: throw TurboException("У версии нет файла для скачивания")
        return DownloadTask(listOf(file.url), "$folder/${file.filename}", file.size, file.hashes["sha512"], file.hashes["sha1"])
    }

    private fun requireInstallable(plan: DependencyPlan) {
        if (plan.missing.isNotEmpty()) throw TurboException("Не нашлись нужные моды: ${plan.missing.joinToString()}")
        if (plan.conflicts.isNotEmpty()) throw TurboException("Этот мод не работает вместе с тем, что уже стоит в сборке")
    }

    // ---- копии ----

    private fun snapshotsOf(build: Build) = Snapshots(dir(build), File(backupsDir, build.id))

    private fun backup(build: Build, reason: String, withWorlds: Boolean) = snapshotsOf(build).create(reason, withWorlds)

    private fun snapshots(args: JsonObject): JsonElement = buildJsonArray {
        snapshotsOf(build(args)).list().forEach { snapshot ->
            add(buildJsonObject {
                put("id", snapshot.id)
                put("reason", snapshot.reason)
                put("worlds", snapshot.withWorlds)
            })
        }
    }

    private fun makeSnapshot(args: JsonObject, progress: ProgressSink): JsonElement {
        progress.report("Делаю копию", -1f)
        backup(build(args), "сделана вручную", true)
        return JsonNull
    }

    private fun restore(args: JsonObject, progress: ProgressSink): JsonElement {
        val build = build(args)
        val id = (args["id"] as? JsonPrimitive)?.longOrNull ?: throw TurboException("Копия не выбрана")
        val snapshots = snapshotsOf(build)
        val target = snapshots.list().firstOrNull { it.id == id } ?: throw TurboException("Копия не найдена")
        progress.report("Возвращаю сборку", -1f)
        snapshots.restore(target.id)
        val pocket = modFiles(build).byId("pocketui")
        if (build.pocketUi != null) save(build.copy(pocketUi = pocket?.enabled == true))
        return JsonNull
    }

    // ---- ошибки ----

    /** Разбирает журнал, если с прошлой проверки появился новый. */
    private fun crash(args: JsonObject): JsonElement {
        val log = File(root, "latestlog.txt")
        val seen = File(root, ".log-seen")
        val stamp = "${log.lastModified()}-${log.length()}"
        if (!log.isFile || (args.flag("force") != true && seen.isFile && seen.readText() == stamp)) return JsonNull
        seen.writeText(stamp)
        val text = log.inputStream().use { input ->
            input.skip(maxOf(0L, log.length() - MAX_LOG))
            input.readBytes().decodeToString()
        }
        val report = CrashAnalyzer.analyze(text) ?: return JsonNull
        val build = args.text("build")?.let { id -> builds().firstOrNull { it.id == id } }
        val culprit = report.disableMod?.let { id -> build?.let { modFiles(it).byId(id) } }?.takeIf { it.enabled }
        return buildJsonObject {
            put("title", report.title)
            put("text", report.text)
            put("install", report.installMod)
            put("disableFile", culprit?.file)
            put("disableName", culprit?.name)
            put("lessMemory", report.lessMemory)
        }
    }

    // ---- запуск ----

    @Throws(IOException::class)
    @JvmOverloads
    fun prepareLaunch(buildId: String, device: DeviceState, invertCamera: Boolean = false): LaunchPlan {
        val build = find(buildId)
        val config = Snapdragon685Profile.build(device, build.gameVersion, build.preset, renderer(build), build.minimumJava)
        val folder = dir(build)
        GameOptions.apply(folder, config, overwrite = build.appliedPreset != null && build.appliedPreset != build.preset)
        val options = File(folder, "options.txt")
        options.writeText(GameOptions.merge(options.readText(), mapOf("lang" to "ru_ru"), overwrite = false))
        options.writeText(GameOptions.merge(options.readText(), mapOf("invertYMouse" to invertCamera.toString()), overwrite = true))
        if (build.pocketUi == true) applyPocketUi(build)
        if (build.appliedPreset != build.preset) save(build.copy(appliedPreset = build.preset))
        return LaunchPlan(
            buildId = build.id,
            name = build.name,
            versionId = build.versionId,
            gameDir = "builds/${build.id}",
            renderer = config.renderer.engineId,
            javaArgs = config.jvmArgs.joinToString(" "),
            preferences = config.toEnginePreferences(),
            pocketUi = build.pocketUi == true,
        )
    }

    private fun ProgressSink.report(text: String, progress: DownloadProgress) = report(text, progress.fraction)

    private fun cleanName(raw: String?): String =
        raw?.filter { it >= ' ' }?.trim()?.take(32)?.ifEmpty { null } ?: "Моя сборка"

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull

    private companion object {
        const val META = "turbo.json"
        const val CREATED = ".created"
        const val POCKET_JAR = "PocketUI.jar"
        const val MAX_LOG = 4L * 1024 * 1024
    }
}
