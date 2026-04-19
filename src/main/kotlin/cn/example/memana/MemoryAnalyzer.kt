package cn.example.memana

import taboolib.common.platform.Plugin
import taboolib.common.platform.function.info
import taboolib.module.configuration.Config
import taboolib.module.configuration.Configuration

object MemoryAnalyzer : Plugin() {

    @Config(value = "config.yml", autoReload = true)
    lateinit var conf: Configuration
        private set

    val webPort: Int get() = conf.getInt("web-port", 8765)

    override fun onEnable() {
        info("enabled. /memana 生成报告; /memana web 打开实时面板。")
    }

    override fun onDisable() {
        WebServer.stop()
    }
}