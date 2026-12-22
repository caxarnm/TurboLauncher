import com.sun.net.httpserver.HttpServer
import dev.turbolauncher.core.*
import dev.turbolauncher.modrinth.FakeModrinth
import dev.turbolauncher.runtime.DeviceState
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors
fun main(a: Array<String>) {
    val root = File(a[0]); val web = File(a[1]); val fake = FakeModrinth(); FakeCatalog.fill(fake)
    val core = FakeCatalog.core(fake, root); val phone = DeviceState("SM6225-AD", 5500, 5000, 220, 1080, 2400)
    val s = HttpServer.create(InetSocketAddress("127.0.0.1", 8799), 0); s.executor = Executors.newCachedThreadPool()
    s.createContext("/call") { x -> val (m, args) = x.requestBody.readBytes().decodeToString().split("\n", limit = 2)
        val r = try { 200 to (if (m == "play") { val p = core.prepareLaunch(Regex("\"build\":\"([^\"]+)").find(args)!!.groupValues[1], phone); File(root, "controls.json").writeText(args); "null" } else core.call(m, args, phone) { _, _ -> }) } catch (e: TurboException) { 500 to (e.message ?: "") }
        val b = r.second.toByteArray(); x.sendResponseHeaders(r.first, if (b.isEmpty()) -1 else b.size.toLong()); x.responseBody.use { it.write(b) } }
    s.createContext("/") { x -> val f = File(web, x.requestURI.path.ifEmpty { "/" }.let { if (it == "/") "/index.html" else it }); if (!f.isFile) { x.sendResponseHeaders(404, -1); return@createContext }
        x.responseHeaders.add("Content-Type", when (f.extension) { "html" -> "text/html; charset=utf-8"; "css" -> "text/css"; "jpg" -> "image/jpeg"; else -> "font/woff2" }); x.sendResponseHeaders(200, f.length()); x.responseBody.use { o -> f.inputStream().use { it.copyTo(o) } } }
    s.start(); println("ready")
}
