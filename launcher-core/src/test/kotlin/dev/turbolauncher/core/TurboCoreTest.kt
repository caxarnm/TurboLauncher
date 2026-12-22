package dev.turbolauncher.core

import dev.turbolauncher.modrinth.FakeModrinth
import dev.turbolauncher.modrinth.ModrinthApi
import dev.turbolauncher.modrinth.TestTransport
import dev.turbolauncher.modrinth.toHexForTests
import dev.turbolauncher.runtime.DeviceState
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TurboCoreTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var server: FakeModrinth
    private lateinit var core: TurboCore
    private val phone = DeviceState("SM6225-AD", 5500, 5000, 220, 1080, 2400)

    @Before fun start() {
        server = FakeModrinth()
        FakeCatalog.fill(server)
        core = FakeCatalog.core(server, temp.root)
    }

    @After fun stop() = server.close()

    private fun call(method: String, args: String = "{}") =
        Json.parseToJsonElement(core.call(method, args, phone) { _, _ -> })

    private fun newBuild(): String =
        call("create", """{"name":"Тест","loader":"fabric","gameVersion":"1.21.1"}""").jsonObject.getValue("id").jsonPrimitive.content

    private fun mods(id: String) = call("mods", """{"build":"$id"}""").jsonArray
        .associate { it.jsonObject.getValue("id").jsonPrimitive.content to it.jsonObject }

    private fun enabled(id: String, mod: String) = mods(id).getValue(mod).getValue("enabled").jsonPrimitive.content.toBoolean()

    @Test fun `new fabric build gets the loader and performance mods`() {
        val id = newBuild()
        assertTrue(File(temp.root, ".minecraft/versions/fabric-loader-0.16.10-1.21.1/fabric-loader-0.16.10-1.21.1.json").isFile)
        assertEquals(setOf("lithium", "ferritecore", "entityculling", "immediatelyfast", "sodium", "podium"), mods(id).keys)
        val state = call("state").jsonObject.getValue("builds").jsonArray.single().jsonObject
        assertEquals("Тест", state.getValue("name").jsonPrimitive.content)
        assertEquals(JsonNull, state["ui"])
    }

    @Test fun `failed creation leaves no broken build`() {
        server.on("/cdn/sodium.jar", FakeModrinth.Reply(500, ByteArray(0)))
        assertThrows(Exception::class.java) { newBuild() }
        assertTrue(core.builds().isEmpty())
    }

    @Test fun `sodium and podium are switched together`() {
        val id = newBuild()
        val file = mods(id).getValue("podium").getValue("file").jsonPrimitive.content
        call("setMod", """{"build":"$id","file":"$file","enabled":false}""")
        assertFalse(enabled(id, "sodium"))
        val sodium = mods(id).getValue("sodium").getValue("file").jsonPrimitive.content
        call("setMod", """{"build":"$id","file":"$sodium","enabled":true}""")
        assertTrue(enabled(id, "podium"))
    }

    @Test fun `installing a mod adds its dependency and can be undone`() {
        val id = newBuild()
        call("install", """{"build":"$id","type":"mod","project":"ZOOM"}""")
        assertTrue(mods(id).keys.containsAll(setOf("zoomify", "fabric-language-kotlin")))
        assertThrows(TurboException::class.java) { call("install", """{"build":"$id","type":"mod","project":"ZOOM"}""") }
        val snapshot = call("snapshots", """{"build":"$id"}""").jsonArray.first().jsonObject.getValue("id").jsonPrimitive.content
        call("restore", """{"build":"$id","id":$snapshot}""")
        assertFalse("zoomify" in mods(id))
    }

    @Test fun `pocket ui follows the choice`() {
        val id = newBuild()
        call("update", """{"build":"$id","ui":true}""")
        assertTrue(enabled(id, "pocketui"))
        core.prepareLaunch(id, phone)
        call("update", """{"build":"$id","ui":false}""")
        assertFalse("pocketui" in mods(id))
    }

    @Test fun `launch plan is ready for the engine`() {
        val id = newBuild()
        val plan = core.prepareLaunch(id, phone)
        assertEquals("fabric-loader-0.16.10-1.21.1", plan.versionId)
        assertEquals("opengles_mobileglues", plan.renderer)
        assertEquals(72, plan.preferences["resolutionRatio"])
        val options = File(temp.root, "builds/$id/options.txt")
        assertTrue(options.readText().contains("lang:ru_ru") && options.readText().contains("renderDistance:7"))
        options.writeText(options.readText().replace("renderDistance:7", "renderDistance:4"))
        core.prepareLaunch(id, phone)
        assertTrue("свои настройки остаются", options.readText().contains("renderDistance:4"))
        call("update", """{"build":"$id","preset":2}""")
        core.prepareLaunch(id, phone)
        assertTrue("новый режим применяется", options.readText().contains("renderDistance:9"))
    }

    @Test fun `modpack becomes a build and gets podium`() {
        val build = call("install", """{"type":"modpack","project":"PACK"}""").jsonObject
        val id = build.getValue("id").jsonPrimitive.content
        assertEquals(setOf("sodium", "podium"), mods(id).keys)
        assertEquals("fov:0", File(temp.root, "builds/$id/options.txt").readText())
        assertTrue(build.getValue("note").jsonPrimitive.content.contains("Podium"))
    }

    @Test fun `errors are readable`() {
        server.on("/search", FakeModrinth.Reply(503, ByteArray(0)))
        val error = assertThrows(TurboException::class.java) { call("search", """{"type":"mod"}""") }
        assertTrue(error.message!!, error.message!!.contains("не отвечает"))
        assertThrows(TurboException::class.java) { call("mods", """{"build":"../.."}""") }
    }

    @Test fun `crash is shown once with a fix`() {
        val id = newBuild()
        call("install", """{"build":"$id","type":"mod","project":"ZOOM"}""")
        File(temp.root, "latestlog.txt").writeText(
            "\t - Mod 'Zoomify' (zoomify) 2.14 requires version 1.11.0 or later of fabric-language-kotlin, which is missing!\nJava Exit code: 1\n",
        )
        val report = call("crash", """{"build":"$id"}""") as JsonObject
        assertEquals("fabric-language-kotlin", report.getValue("install").jsonPrimitive.content)
        assertEquals("zoomify.jar", report.getValue("disableFile").jsonPrimitive.content)
        assertEquals(JsonNull, call("crash", """{"build":"$id"}"""))
    }
}

class CrashAnalyzerTest {
    private fun title(log: String) = CrashAnalyzer.analyze(log)?.title

    @Test fun `known failures are recognised`() {
        assertEquals(null, title("OutOfMemoryError\nJava Exit code: 0"))
        assertEquals(null, title("Stopping!"))
        assertEquals("Игре не хватило памяти", title("java.lang.OutOfMemoryError: Java heap space\nJava Exit code: 1"))
        assertEquals("Моду «Mod Menu» не хватает другого мода",
            title("- Mod 'Mod Menu' (modmenu) 11.0.3 requires any version of mod 'Text Placeholder API' (placeholder-api), which is missing!"))
        val fapi = CrashAnalyzer.analyze("- Mod 'Jade' (jade) 15 requires any version of fabric, which is missing!")
        assertEquals("fabric-api", fapi?.installMod)
        assertEquals("Мод «Iris» не подходит к этой сборке",
            title("- Mod 'Iris' (iris) 1.8 requires version 0.6.x of mod 'Sodium' (sodium), but only the wrong version is present: 0.8.1!"))
        assertEquals("iris", CrashAnalyzer.analyze("Mixin apply for mod iris failed iris.mixins.json\nJava Exit code: 1")?.disableMod)
        assertEquals("zoomify", CrashAnalyzer.analyze("Could not execute entrypoint stage 'client' due to errors, provided by 'zoomify' at")?.disableMod)
        assertEquals("podium", CrashAnalyzer.analyze("It appears that you are using PojavLauncher, which is not supported when using Sodium.")?.installMod)
        assertEquals("Игра закрылась с ошибкой", title("Java Exit code: 134"))
    }
}

class SnapshotsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `restore returns files, shares storage and keeps worlds safe`() {
        val game = temp.newFolder("game")
        val store = File(temp.root, "store")
        fun file(path: String, text: String) = File(game, path).apply { parentFile!!.mkdirs(); writeText(text) }
        file("mods/a.jar", "A"); file("config/x.toml", "x=1"); file("saves/w/level.dat", "world1"); file("options.txt", "o")
        val snapshots = Snapshots(game, store)
        val full = snapshots.create("вручную", true, 1000)
        file("saves/w/level.dat", "world2-longer"); file("mods/b.jar", "B"); File(game, "mods/a.jar").delete()
        val light = snapshots.create("моды", false, 1001)
        File(game, "mods/b.jar").delete()
        snapshots.restore(light.id)
        assertTrue(File(game, "mods/b.jar").isFile)
        assertEquals("world2-longer", File(game, "saves/w/level.dat").readText())
        snapshots.restore(full.id)
        assertEquals("A", File(game, "mods/a.jar").readText())
        assertFalse(File(game, "mods/b.jar").exists())
        assertEquals("world1", File(game, "saves/w/level.dat").readText())
        assertEquals("без повторов", 5, File(store, "objects").list()!!.size)
        repeat(7) { file("options.txt", "o$it"); snapshots.create("авто $it", false, 2000L + it) }
        assertEquals("пять последних и копия миров", 6, snapshots.list().size)
        assertTrue(snapshots.list().any { it.withWorlds })
        snapshots.restore(full.id)
        assertEquals("o", File(game, "options.txt").readText())
    }
}

/** Небольшой каталог модов для тестов и для проверки экранов. */
object FakeCatalog {
    private fun hash(algorithm: String, bytes: ByteArray) = MessageDigest.getInstance(algorithm).digest(bytes).toHexForTests()

    private fun zip(vararg entries: Pair<String, String>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name).apply { time = 0 })
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray()

    fun core(server: FakeModrinth, root: File): TurboCore {
        val http = TestTransport(server)
        return TurboCore(
            root, File(root, ".minecraft/versions"), http,
            pocketUiJar = { zip("fabric.mod.json" to """{"id":"pocketui","name":"Pocket UI","description":"Инвентарь под палец"}""").inputStream() },
            api = ModrinthApi(http, server.url, sleep = {}),
            loaders = LoaderInstaller(http, File(root, ".minecraft/versions"), server.url + "/fabric", server.url + "/quilt"),
            downloader = dev.turbolauncher.modrinth.Downloader(http, sleep = {}),
        )
    }

    fun fill(server: FakeModrinth) {
        val all = HashMap<String, String>()
        fun publish(slug: String, project: String, id: String, name: String, description: String, number: String = "1.0.0",
                    needs: String = "", file: String = "$slug.jar", body: ByteArray? = null) {
            val content = body ?: zip("fabric.mod.json" to """{"id":"$id","name":"$name","description":"$description"}""")
            server.on("/cdn/$file", FakeModrinth.Reply(200, content))
            val json = """{"id":"v-$project","project_id":"$project","version_number":"$number","version_type":"release",
                "date_published":"2026-01-01T00:00:00Z","game_versions":["1.21.1"],"loaders":["fabric"],
                "files":[{"url":"https://cdn.modrinth.com/$file","filename":"$file","size":${content.size},"primary":true,
                "hashes":{"sha512":"${hash("SHA-512", content)}","sha1":"${hash("SHA-1", content)}"}}],"dependencies":[$needs]}"""
            all[hash("SHA-512", content)] = json
            server.json("/project/$slug/version", "[$json]")
            server.json("/project/$project/version", "[$json]")
        }
        publish("lithium", "LI", "lithium", "Lithium", "Ускоряет физику и мобов")
        publish("ferrite-core", "FE", "ferritecore", "FerriteCore", "Экономит память")
        publish("entityculling", "EC", "entityculling", "EntityCulling", "Не рисует скрытых мобов")
        publish("immediatelyfast", "IF", "immediatelyfast", "ImmediatelyFast", "Ускоряет интерфейс")
        publish("sodium", "SO", "sodium", "Sodium", "Быстрая отрисовка", "mc1.21.1-0.6.13-fabric")
        publish("podium", "PO", "podium", "Podium", "Нужен Sodium на телефоне", needs = """{"project_id":"SO","dependency_type":"required"}""")
        publish("fabric-language-kotlin", "KT", "fabric-language-kotlin", "Fabric Language Kotlin", "Библиотека")
        publish("zoomify", "ZOOM", "zoomify", "Zoomify", "Приближение", needs = """{"project_id":"KT","dependency_type":"required"}""")
        val sodium = zip("fabric.mod.json" to """{"id":"sodium","name":"Sodium","description":"Быстрая отрисовка"}""")
        val index = """{"formatVersion":1,"game":"minecraft","versionId":"1","name":"Быстрая сборка","files":[{"path":"mods/sodium.jar",
            "hashes":{"sha1":"${hash("SHA-1", sodium)}","sha512":"${hash("SHA-512", sodium)}"},"downloads":["https://cdn.modrinth.com/sodium.jar"],
            "fileSize":${sodium.size}}],"dependencies":{"minecraft":"1.21.1","fabric-loader":"0.16.10"}}"""
        publish("fast-pack", "PACK", "", "", "", file = "fast.mrpack",
            body = zip("modrinth.index.json" to index, "overrides/options.txt" to "fov:0"))
        server.json("/version_files", "{" + all.entries.joinToString(",") { "\"${it.key}\":${it.value}" } + "}")
        server.json("/search", """{"offset":0,"limit":20,"total_hits":2,"hits":[
            {"project_id":"ZOOM","title":"Zoomify","description":"Приближение, как подзорная труба","project_type":"mod"},
            {"project_id":"PACK","title":"Быстрая сборка","description":"Готовая сборка <b>для теста</b>","project_type":"modpack"}]}""")
        server.json("/fabric/versions/loader/1.21.1", """[{"loader":{"version":"0.17.0-beta","stable":false}},{"loader":{"version":"0.16.10","stable":true}}]""")
        server.json("/fabric/versions/loader/1.21.1/0.16.10/profile/json", """{"id":"fabric-loader-0.16.10-1.21.1","inheritsFrom":"1.21.1"}""")
    }
}
