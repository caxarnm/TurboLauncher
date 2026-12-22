package dev.turbolauncher.modrinth

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InstallTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var server: FakeModrinth
    private lateinit var api: ModrinthApi
    private lateinit var downloader: Downloader

    @Before fun start() {
        server = FakeModrinth()
        val transport = TestTransport(server)
        api = ModrinthApi(transport, server.url, sleep = {})
        downloader = Downloader(transport, sleep = {})
    }

    @After fun stop() = server.close()

    private fun hash(algorithm: String, bytes: ByteArray) = MessageDigest.getInstance(algorithm).digest(bytes).toHex()

    /** Публикует мод на поддельном сервере и возвращает JSON его версии. */
    private fun publish(
        slug: String,
        id: String,
        number: String = "1.0.0",
        dependencies: String = "",
        content: ByteArray = "jar of $slug".toByteArray(),
    ): String {
        server.on("/cdn/$slug.jar", FakeModrinth.Reply(200, content))
        val json = """{"id":"v-$id","project_id":"$id","version_number":"$number","version_type":"release",
            "date_published":"2026-01-01T00:00:00Z","game_versions":["1.21.1"],"loaders":["fabric"],
            "files":[{"url":"https://cdn.modrinth.com/$slug.jar","filename":"$slug.jar","size":${content.size},"primary":true,
            "hashes":{"sha512":"${hash("SHA-512", content)}","sha1":"${hash("SHA-1", content)}"}}],
            "dependencies":[$dependencies]}"""
        server.json("/project/$slug/version", "[$json]")
        server.json("/project/$id/version", "[$json]")
        return json
    }

    private fun publishPerformanceMods() {
        publish("lithium", "LI")
        publish("ferrite-core", "FE")
        publish("entityculling", "EC", dependencies = """{"project_id":"API","dependency_type":"required"}""")
        publish("immediatelyfast", "IF")
        publish("fabric-api", "API")
        publish("sodium", "SO", "mc1.21.1-0.6.13-fabric",
            """{"project_id":"API","dependency_type":"required"},{"project_id":"EMB","dependency_type":"embedded"}""")
        publish("podium", "PO", "1.1.1", """{"project_id":"SO","dependency_type":"required"}""")
    }

    @Test fun `performance pack installs sodium together with podium`() = runBlocking {
        publishPerformanceMods()
        val pack = PerformancePack(api)
        val plan = pack.plan("1.21.1", Loader.FABRIC, rendererRunsSodium = true)
        assertEquals(21, plan.minimumJava)
        assertTrue(plan.skipped.isEmpty())
        val root = temp.newFolder("instance")
        pack.install(plan, root, downloader)
        assertEquals(
            setOf("lithium.jar", "ferrite-core.jar", "entityculling.jar", "immediatelyfast.jar", "fabric-api.jar", "sodium.jar", "podium.jar"),
            File(root, "mods").list()!!.toSet(),
        )
    }

    @Test fun `sodium is left out on gl4es`() = runBlocking {
        publishPerformanceMods()
        val plan = PerformancePack(api).plan("1.21.1", Loader.FABRIC, rendererRunsSodium = false)
        assertEquals(PerformancePackPlan.Reason.RENDERER_UNSUPPORTED, plan.skipped.single().reason)
        assertFalse(plan.dependencies.mods.any { it.version.projectId in setOf("SO", "PO") })
        assertEquals(0, plan.minimumJava)
    }

    @Test fun `sodium is left out when podium has no build`() = runBlocking {
        publishPerformanceMods()
        server.json("/project/podium/version", "[]")
        val plan = PerformancePack(api).plan("1.21.1", Loader.FABRIC, rendererRunsSodium = true)
        assertEquals(PerformancePackPlan.Reason.NEEDS_COMPANION, plan.skipped.single().reason)
        assertFalse(plan.dependencies.mods.any { it.version.projectId == "SO" })
    }

    @Test fun `resolver reports missing mods, conflicts and survives cycles`() = runBlocking {
        val root = ModrinthApi.json.decodeFromString(
            ProjectVersion.serializer(),
            publish("a", "A", dependencies = """{"project_id":"B","dependency_type":"required"},
                {"project_id":"GONE","dependency_type":"required"},{"project_id":"OPT","dependency_type":"optional"}"""),
        )
        publish("b", "B", dependencies = """{"project_id":"A","dependency_type":"required"},
            {"project_id":"OLD","dependency_type":"incompatible"}""")
        val plan = DependencyResolver(api).resolve(listOf(root), "1.21.1", Loader.FABRIC, setOf("OLD"))
        assertEquals(listOf("A", "B"), plan.mods.map { it.version.projectId })
        assertEquals(listOf("GONE"), plan.missing)
        assertEquals(listOf("B" to "OLD"), plan.conflicts)
        assertEquals(setOf("OPT"), plan.optionalProjectIds)
        assertFalse(plan.isInstallable)
    }

    @Test fun `corrupted download is rejected and leaves nothing behind`() {
        server.on("/cdn/x.jar", FakeModrinth.Reply(200, "bad".toByteArray()))
        val root = temp.newFolder("bad")
        val task = DownloadTask(listOf("https://cdn.modrinth.com/x.jar"), "mods/x.jar", 3, "00")
        assertThrows(IOException::class.java) { runBlocking { downloader.downloadAll(listOf(task), root) } }
        assertEquals(0, File(root, "mods").list()!!.size)
        assertEquals(3, server.requests.size)
    }

    @Test fun `intact file is not downloaded again and progress reaches the end`() = runBlocking {
        val content = ByteArray(5000) { it.toByte() }
        server.on("/cdn/x.jar", FakeModrinth.Reply(200, content))
        val root = temp.newFolder("again")
        val task = DownloadTask(listOf("https://cdn.modrinth.com/x.jar"), "mods/x.jar", 5000, hash("SHA-512", content))
        var last: DownloadProgress? = null
        repeat(2) { downloader.downloadAll(listOf(task), root) { last = it } }
        assertEquals(1, server.requests.size)
        assertEquals(1f, last!!.fraction)
        assertEquals(1, last.doneFiles)
    }

    @Test fun `broken download continues from the same place`() = runBlocking {
        val content = ByteArray(200_000) { (it * 7).toByte() }
        val task = DownloadTask(listOf("https://cdn.modrinth.com/big.jar"), "mods/big.jar", 200_000, hash("SHA-512", content))
        for (range in listOf(true, false)) {
            server.on("/cdn/big.jar", FakeModrinth.Reply(200, content))
            server.supportsRange = range
            server.cutAfter = 120_000
            val root = temp.newFolder("resume$range")
            var last: DownloadProgress? = null
            downloader.downloadAll(listOf(task), root) { last = it }
            assertTrue(content.contentEquals(File(root, "mods/big.jar").readBytes()))
            assertEquals(200_000L, last!!.doneBytes)
            assertEquals(listOf("big.jar"), File(root, "mods").list()!!.toList())
        }
        assertTrue("докачка с ${server.ranges}", server.ranges.first() > 0)
    }

    private fun entry(name: String, content: ByteArray, client: String, path: String = "mods/$name.jar"): String {
        server.on("/cdn/$name.jar", FakeModrinth.Reply(200, content))
        return """{"path":"$path","hashes":{"sha1":"${hash("SHA-1", content)}","sha512":"${hash("SHA-512", content)}"},
            "env":{"client":"$client","server":"required"},"downloads":["https://cdn.modrinth.com/$name.jar"],"fileSize":${content.size}}"""
    }

    private fun index(files: String, dependencies: String = """"minecraft":"1.21.1","fabric-loader":"0.16.10"""") =
        """{"formatVersion":1,"game":"minecraft","versionId":"1","name":"Pack","files":[$files],"dependencies":{$dependencies}}"""

    private fun zip(name: String, vararg entries: Pair<String, String>) = temp.newFile(name).also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (path, text) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
    }

    @Test fun `mrpack installs client files and layers overrides`() = runBlocking {
        val files = listOf(
            entry("need", "1".toByteArray(), "required"),
            entry("maybe", "2".toByteArray(), "optional"),
            entry("server", "3".toByteArray(), "unsupported"),
        ).joinToString(",")
        val pack = zip(
            "ok.mrpack",
            "client-overrides/config/a.txt" to "client",
            "overrides/config/a.txt" to "common",
            "overrides/options.txt" to "fov:0",
            "server-overrides/server.txt" to "x",
            MrpackParser.INDEX_NAME to index(files),
        )
        val summary = MrpackParser.summarize(MrpackParser.read(pack))
        assertEquals(2, summary.modCount)
        assertEquals("maybe", summary.optionalFiles.single().path.substringAfter('/').removeSuffix(".jar"))

        val target = File(temp.root, "profile")
        val result = MrpackInstaller(downloader).install(pack, target, acceptOptional = { false })
        assertEquals(Loader.FABRIC, result.loader)
        assertEquals("0.16.10", result.loaderVersion)
        assertEquals(listOf("need.jar"), File(target, "mods").list()!!.toList())
        assertEquals("client", File(target, "config/a.txt").readText())
        assertFalse(File(target, "server.txt").exists())
    }

    @Test fun `failed install removes the unfinished profile`() {
        val pack = zip("slip.mrpack", MrpackParser.INDEX_NAME to index(""), "overrides/../../evil.txt" to "x")
        val target = File(temp.root, "slip")
        assertThrows(UnsafePathException::class.java) {
            runBlocking { MrpackInstaller(downloader).install(pack, target) }
        }
        assertFalse(target.exists())
        assertFalse(File(temp.root, "evil.txt").exists())
        assertTrue(temp.root.list()!!.none { it.startsWith(".install-") })
    }

    @Test fun `unpacked size is limited`() {
        val pack = zip("bomb.mrpack", MrpackParser.INDEX_NAME to index(""), "overrides/big" to "0".repeat(10_000))
        assertThrows(MrpackException::class.java) {
            runBlocking { MrpackInstaller(downloader, maxUnpackedBytes = 1000).install(pack, File(temp.root, "bomb")) }
        }
    }

    @Test fun `unsafe or broken indexes are refused`() {
        val good = entry("x", "1".toByteArray(), "required")
        val bad = listOf(
            index(entry("x", "1".toByteArray(), "required", path = "../x.jar")),
            index(entry("x", "1".toByteArray(), "required", path = "C:/x.jar")),
            index(good.replace("https://cdn.modrinth.com", "https://evil.example")),
            index(good.replace("https://", "http://")),
            index(good, """"fabric-loader":"1""""),
            index(good, """"minecraft":"1.21.1","forge":"1","fabric-loader":"1""""),
            index(good).replace("\"formatVersion\":1", "\"formatVersion\":2"),
            "{}",
        )
        bad.forEach { text -> assertThrows(text, IOException::class.java) { MrpackParser.parse(text) } }
    }

    @Test fun `exported pack can be installed again`() = runBlocking {
        val version = publish("lithium", "LI")
        val source = temp.newFolder("source")
        File(source, "mods").mkdirs()
        File(source, "mods/lithium.jar").writeText("jar of lithium")
        File(source, "mods/own.jar").writeText("local mod")
        File(source, "options.txt").writeText("fov:0")
        File(source, "saves/world").mkdirs()
        File(source, "saves/world/level.dat").writeText("private")
        server.json("/version_files", """{"${hash("SHA-512", "jar of lithium".toByteArray())}":$version}""")

        val output = File(temp.root, "export.mrpack")
        val exporter = MrpackExporter(api)
        val index = exporter.export(source, output, "Моя сборка", "1", "1.21.1", Loader.FABRIC, "0.16.10")
        assertEquals("mods/lithium.jar", index.files.single().path)

        val copy = File(temp.root, "copy")
        val installed = MrpackInstaller(downloader).install(output, copy)
        assertEquals("Моя сборка", installed.name)
        assertEquals("local mod", File(copy, "mods/own.jar").readText())
        assertEquals("jar of lithium", File(copy, "mods/lithium.jar").readText())
        assertFalse(File(copy, "saves").exists())
    }
}
