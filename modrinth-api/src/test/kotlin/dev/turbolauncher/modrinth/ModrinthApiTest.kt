package dev.turbolauncher.modrinth

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModrinthApiTest {
    private val server = FakeModrinth()
    private val pauses = mutableListOf<Long>()
    private val api = ModrinthApi(TestTransport(server), server.url, sleep = { pauses += it })

    @After fun stop() = server.close()

    @Test fun `search sends facets and parses the page`() = runBlocking {
        server.json("/search", """{"hits":[{"project_id":"AANobbMI","slug":"sodium","project_type":"mod",
            "title":"Sodium","description":"d","author":"jellysquid3","downloads":100,"icon_url":null,"new_field":1}],
            "offset":0,"limit":20,"total_hits":45}""")
        val page = api.search(SearchRequest("fast & light", ProjectType.MOD, "1.21.1", Loader.FABRIC))
        assertEquals("AANobbMI", page.hits.single().projectId)
        assertNull(page.hits.single().iconUrl)
        assertEquals(1, page.nextOffset)
        val request = server.requests.single()
        assertTrue(request, request.contains("query=fast & light"))
        assertTrue(request, request.contains("""facets=[["project_type:mod"],["versions:1.21.1"],["categories:fabric"]]"""))
    }

    @Test fun `loader is ignored for shaders and widened for quilt`() {
        val shader = ModrinthApi.buildFacets(SearchRequest(type = ProjectType.SHADER, loader = Loader.FABRIC))
        assertEquals("""[["project_type:shader"]]""", shader)
        val quilt = ModrinthApi.buildFacets(SearchRequest(type = ProjectType.MOD, loader = Loader.QUILT))
        assertEquals("""[["project_type:mod"],["categories:quilt","categories:fabric"]]""", quilt)
    }

    @Test fun `rate limit is retried after the time the server asks for`() = runBlocking {
        server.on(
            "/project/sodium",
            FakeModrinth.Reply(429, ByteArray(0), mapOf("X-Ratelimit-Reset" to "7")),
            FakeModrinth.Reply(200, """{"id":"AANobbMI","title":"Sodium"}""".toByteArray()),
        )
        assertEquals("Sodium", api.project("sodium").title)
        assertEquals(listOf(7000L), pauses)
    }

    @Test fun `client errors are not retried`() {
        server.on("/search", FakeModrinth.Reply(400, ByteArray(0)))
        val error = assertThrows(HttpStatusException::class.java) { runBlocking { api.search(SearchRequest()) } }
        assertEquals(400, error.status)
        assertEquals(1, server.requests.size)
    }

    @Test fun `unknown project gives an empty version list`() = runBlocking {
        assertTrue(api.versions("nope", "1.21.1", Loader.FABRIC).isEmpty())
    }

    @Test fun `stable release wins over a newer beta`() {
        fun version(id: String, type: String, date: String) =
            ProjectVersion(id, "p", versionType = type, datePublished = date)
        val best = listOf(
            version("old", "release", "2026-01-01T00:00:00Z"),
            version("beta", "beta", "2026-09-01T00:00:00Z"),
            version("new", "release", "2026-05-01T00:00:00Z"),
        ).newestStable()
        assertEquals("new", best?.id)
    }

    @Test fun `podium needs sodium 0_5_13`() {
        assertTrue(PerformancePack.podiumSupports("mc1.20.1-0.5.13-fabric"))
        assertTrue(PerformancePack.podiumSupports("mc1.21.1-0.6.13-fabric"))
        assertTrue(PerformancePack.podiumSupports("mc26.1-0.8.7-fabric"))
        assertFalse(PerformancePack.podiumSupports("mc1.20.4-0.5.8"))
        assertFalse(PerformancePack.podiumSupports("unknown"))
    }
}
