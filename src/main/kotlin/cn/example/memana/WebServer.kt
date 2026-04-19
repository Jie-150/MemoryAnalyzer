package cn.example.memana

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import taboolib.common.platform.function.info
import taboolib.common.platform.function.warning
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * 内嵌 HTTP 服务，提供实时插件内存视图。
 *  - GET /            返回 HTML 页面（自动轮询）
 *  - GET /api/stats   返回 JSON（带缓存，避免高频 BFS 重算）
 */
object WebServer {

    private const val CACHE_MS = 5_000L

    private var server: HttpServer? = null
    private var port: Int = 8765
    private val cache = AtomicReference<Pair<Long, String>?>(null)

    val isRunning: Boolean get() = server != null
    val currentPort: Int get() = port

    fun start(port: Int, autoFallback: Boolean = true, fallbackRange: Int = 10): Int? {
        if (server != null) return this.port
        pageCache = loadPageFromJar()
        val candidates = if (autoFallback) (port..port + fallbackRange).toList() else listOf(port)
        var lastErr: Throwable? = null
        for (p in candidates) {
            if (!isPortFree(p)) {
                warning("端口 $p 被占用，尝试下一个...")
                continue
            }
            try {
                val s = HttpServer.create(InetSocketAddress(p), 0)
                s.createContext("/") { ex -> respond(ex, 200, "text/html; charset=utf-8", pageCache ?: "") }
                s.createContext("/api/stats") { ex -> respond(ex, 200, "application/json; charset=utf-8", statsJson()) }
                s.executor = Executors.newSingleThreadExecutor { r ->
                    Thread(r, "MemAna-Web").apply { isDaemon = true }
                }
                s.start()
                server = s
                this.port = p
                if (p != port) info("配置端口 $port 不可用，已回退到 $p")
                info("Web 已启动: http://localhost:$p")
                return p
            } catch (e: Throwable) {
                lastErr = e
                warning("端口 $p 启动失败: ${e.message}")
            }
        }
        warning("所有候选端口均不可用，Web 面板未启动。最后错误: ${lastErr?.message}")
        return null
    }

    private fun isPortFree(port: Int): Boolean = try {
        java.net.ServerSocket().use { ss ->
            ss.reuseAddress = false
            ss.bind(InetSocketAddress(port))
            true
        }
    } catch (_: Throwable) {
        false
    }

    fun stop() {
        server?.let {
            it.stop(0)
            (it.executor as? java.util.concurrent.ExecutorService)?.shutdownNow()
            info("Web 已停止 (port=$port)")
        }
        server = null
        cache.set(null)
        pageCache = null
    }

    private fun statsJson(): String {
        val now = System.currentTimeMillis()
        val cached = cache.get()
        if (cached != null && now - cached.first < CACHE_MS) return cached.second
        val json = buildJson()
        cache.set(now to json)
        return json
    }

    private fun buildJson(): String {
        val stats = PluginMemoryProfiler.profileAll()
            .filter { !isTaboolibPlugin(it.name) }
        val rt = Runtime.getRuntime()
        val mb = 1024.0 * 1024.0
        val sb = StringBuilder()
        sb.append("{")
        sb.append("\"timestamp\":").append(System.currentTimeMillis()).append(',')
        sb.append("\"runtime\":{")
            .append("\"used\":").append(rt.totalMemory() - rt.freeMemory()).append(',')
            .append("\"total\":").append(rt.totalMemory()).append(',')
            .append("\"max\":").append(rt.maxMemory())
            .append("},")
        sb.append("\"plugins\":[")
        stats.forEachIndexed { i, s ->
            if (i > 0) sb.append(',')
            sb.append("{")
                .append("\"name\":").appendStr(s.name).append(',')
                .append("\"version\":").appendStr(s.version).append(',')
                .append("\"classes\":").append(s.loadedClasses).append(',')
                .append("\"bytes\":").append(s.staticBytes).append(',')
                .append("\"mb\":").append(String.format("%.3f", s.staticBytes / mb)).append(',')
                .append("\"tasks\":").append(s.scheduledTasks).append(',')
                .append("\"top\":[")
            s.topFields.filter { !PluginMemoryProfiler.isTaboolibClass(it.owner) && !PluginMemoryProfiler.isTaboolibClass(it.typeName) }
                .forEachIndexed { j, f ->
                    if (j > 0) sb.append(',')
                    sb.append("{")
                        .append("\"field\":").appendStr("${f.owner}#${f.name}").append(',')
                        .append("\"type\":").appendStr(f.typeName).append(',')
                        .append("\"bytes\":").append(f.bytes)
                        .append("}")
                }
            sb.append("]}")
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun StringBuilder.appendStr(s: String): StringBuilder {
        append('"')
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append(String.format("\\u%04x", ch.code)) else append(ch)
            }
        }
        append('"')
        return this
    }

    private fun isTaboolibPlugin(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("taboolib") || n == "memoryanalyzer"
    }

    private fun respond(ex: HttpExchange, code: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders["Content-Type"] = listOf(contentType)
        ex.responseHeaders["Cache-Control"] = listOf("no-store")
        ex.responseHeaders["Access-Control-Allow-Origin"] = listOf("*")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private var pageCache: String? = null
    private fun loadPageFromJar(): String {
        val stream = WebServer::class.java.classLoader.getResourceAsStream("index.html")
            ?: return "<h1>index.html not found in plugin jar</h1>"
        return stream.use { it.readBytes().toString(StandardCharsets.UTF_8) }
    }

}
