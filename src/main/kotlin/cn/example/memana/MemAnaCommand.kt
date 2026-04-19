package cn.example.memana

import org.bukkit.Bukkit
import taboolib.common.platform.ProxyCommandSender
import taboolib.common.platform.command.CommandBody
import taboolib.common.platform.command.CommandHeader
import taboolib.common.platform.command.mainCommand
import taboolib.common.platform.command.subCommand
import taboolib.common.platform.function.getDataFolder
import taboolib.common.platform.function.submitAsync
import taboolib.module.chat.colored
import taboolib.module.configuration.Configuration
import taboolib.module.configuration.Type
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

@CommandHeader(name = "memana", aliases = ["memoryanalyzer"], permission = "memana.use")
object MemAnaCommand {

    private val fmt = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss")

    @CommandBody
    val main = mainCommand {
        execute<ProxyCommandSender> { sender, _, _ ->
            sender.sendMessage("&a[MemAna] &7正在生成内存分析报告...".colored())
            submitAsync {
                val file = generateReport()
                sender.sendMessage("&a[MemAna] &7已保存: &f${file.absolutePath}".colored())
            }
        }
    }

    @CommandBody
    val gc = subCommand {
        execute<ProxyCommandSender> { sender, _, _ ->
            System.gc()
            sender.sendMessage("&a[MemAna] &7已请求 JVM 进行 GC。".colored())
        }
    }

    @CommandBody
    val web = subCommand {
        execute<ProxyCommandSender> { sender, _, _ ->
            val target = MemoryAnalyzer.webPort
            if (WebServer.isRunning) {
                if (WebServer.currentPort == target) {
                    sender.sendMessage("&a[MemAna] &7Web 已在运行: &fhttp://localhost:${WebServer.currentPort}".colored())
                } else {
                    sender.sendMessage("&e[MemAna] &7检测到端口已改 (${WebServer.currentPort} → $target)，正在重启...".colored())
                    WebServer.stop()
                    val p = WebServer.start(target)
                    if (p != null) sender.sendMessage("&a[MemAna] &7Web 已切换到: &fhttp://localhost:$p".colored())
                    else sender.sendMessage("&c[MemAna] &7启动失败，详见控制台。".colored())
                }
            } else {
                val p = WebServer.start(target)
                if (p != null) sender.sendMessage("&a[MemAna] &7Web 已启动: &fhttp://localhost:$p".colored())
                else sender.sendMessage("&c[MemAna] &7启动失败：所有候选端口均不可用，详见控制台。".colored())
            }
        }
        literal("stop") {
            execute<ProxyCommandSender> { sender, _, _ ->
                if (WebServer.isRunning) {
                    WebServer.stop()
                    sender.sendMessage("&a[MemAna] &7Web 已停止。".colored())
                } else {
                    sender.sendMessage("&e[MemAna] &7Web 当前未运行。".colored())
                }
            }
        }
        literal("restart") {
            execute<ProxyCommandSender> { sender, _, _ ->
                WebServer.stop()
                val p = WebServer.start(MemoryAnalyzer.webPort)
                if (p != null) sender.sendMessage("&a[MemAna] &7Web 已重启: &fhttp://localhost:$p".colored())
                else sender.sendMessage("&c[MemAna] &7重启失败，详见控制台。".colored())
            }
        }
    }

    private fun generateReport(): File {
        val now = Date()
        val dir = File(getDataFolder(), "reports").apply { mkdirs() }
        val file = File(dir, "memory-${fmt.format(now)}.yml")

        val yaml = Configuration.empty(Type.YAML)
        yaml["meta.timestamp"] = SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(now)

        val mb2 = 1024.0 * 1024.0
        val stats = PluginMemoryProfiler.profileAll()
            .filter { !isTaboolibPlugin(it.name) }

        stats.forEach { s ->
            val k = "plugins.${s.name}"
            yaml["$k.version"] = s.version
            yaml["$k.loaded-classes"] = s.loadedClasses
            yaml["$k.static-bytes"] = s.staticBytes
            yaml["$k.static-mb"] = String.format("%.3f", s.staticBytes / mb2).toDouble()
            yaml["$k.scheduled-tasks"] = s.scheduledTasks
            if (s.note != null) yaml["$k.note"] = s.note

            yaml["$k.top-static-fields"] = s.topFields
                .filter { !isTaboolibClass(it.owner) && !isTaboolibClass(it.typeName) }
                .map {
                    mapOf(
                        "field" to "${it.owner}#${it.name}",
                        "type" to it.typeName,
                        "bytes" to it.bytes,
                        "mb" to String.format("%.3f", it.bytes / mb2).toDouble(),
                    )
                }

            yaml["$k.listeners"] = s.listeners
                .filter { !isTaboolibClass(it.listenerClass) }
                .map {
                    mapOf(
                        "class" to it.listenerClass,
                        "events" to it.events,
                        "methods" to it.methods,
                    )
                }
        }

        yaml.saveToFile(file)
        return file
    }

    private fun isTaboolibPlugin(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("taboolib") || n == "memoryanalyzer"
    }

    private fun isTaboolibClass(fqcn: String): Boolean {
        // 每个插件会把 taboolib 重定向到 <插件包>.taboolib.* 下，因此匹配中段
        return fqcn.contains(".taboolib.")
                || fqcn.startsWith("taboolib.")
                || fqcn.startsWith("kotlin.")
                || fqcn.startsWith("kotlinx.")
                || fqcn.startsWith("io.izzel.taboolib")
                || fqcn.contains(".tabooproject.")
                || fqcn.startsWith("org.tabooproject.")
    }
}
