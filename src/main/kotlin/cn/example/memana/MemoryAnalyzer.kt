package cn.example.memana

import taboolib.common.platform.Plugin

object MemoryAnalyzer : Plugin() {

    override fun onEnable() {
        info("[MemoryAnalyzer] enabled. 使用 /memana 生成内存分析报告。")
    }
}

internal fun info(msg: String) = println(msg)
