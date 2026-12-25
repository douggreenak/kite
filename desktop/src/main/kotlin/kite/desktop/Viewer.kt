package kite.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.awt.Desktop
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.util.UUID
import java.util.concurrent.Executors

/** Shows models in the web browser. Only this computer can connect, and only with the secret in the address. */
object Viewer {
    private val secret = UUID.randomUUID().toString()
    private val models = HashMap<String, File>()
    private val server by lazy {
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/", ::answer); executor = Executors.newFixedThreadPool(4) { Thread(it).apply { isDaemon = true } }; start()
        }
    }
    fun address(model: File): String { val id = UUID.nameUUIDFromBytes(model.path.toByteArray()).toString(); synchronized(models) { models[id] = model }; return "http://127.0.0.1:${server.address.port}/$secret/index.html?model=$id" }

    /** A splat and the camera positions to start from. */
    fun address(s: SplatResult) = address(s.file).replace("index.html?model=", "splat.html?model=") + "&view=" + address(s.view).substringAfter("model=")

    private fun answer(x: HttpExchange) = x.use {
        val p = x.requestURI.path.removePrefix("/").split('/', limit = 2)
        val name = p.getOrElse(1) { "" }
        if (p[0] != secret || ".." in name) { x.sendResponseHeaders(404, -1); return@use }
        val file = if (name.startsWith("model/")) synchronized(models) { models[name.removePrefix("model/")] } else null
        val type = when (name.substringAfterLast('.')) { "html" -> "text/html; charset=utf-8"; "js" -> "text/javascript"; "wasm" -> "application/wasm"; else -> "application/octet-stream" }
        x.responseHeaders.add("Content-Type", type); x.responseHeaders.add("X-Content-Type-Options", "nosniff")
        if (file != null && file.exists()) { x.sendResponseHeaders(200, file.length()); file.inputStream().use { it.copyTo(x.responseBody) } }
        else { val b = Viewer::class.java.getResourceAsStream("/viewer/$name")?.use { it.readBytes() }; if (b == null) x.sendResponseHeaders(404, -1) else { x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.write(b) } }
    }
}

/** Opens a web page, file or folder in whatever the computer normally uses. */
fun openOutside(target: String) {
    val f = File(target)
    try {
        val os = System.getProperty("os.name").lowercase()
        when {
            "linux" in os -> ProcessBuilder("xdg-open", target).start()
            f.exists() -> Desktop.getDesktop().open(f)
            else -> Desktop.getDesktop().browse(URI(target))
        }
    } catch (e: Exception) { }
}
