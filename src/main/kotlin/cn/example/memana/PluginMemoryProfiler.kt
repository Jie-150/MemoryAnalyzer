package cn.example.memana

import org.bukkit.Bukkit
import org.bukkit.event.HandlerList
import org.bukkit.plugin.Plugin
import java.lang.reflect.Modifier
import java.util.IdentityHashMap

/**
 * 按插件归属内存占用：
 *  - 通过 PluginClassLoader 找到该插件加载的所有类
 *  - 扫描静态字段，BFS 估算引用对象图大小（shallow size 累加）
 *  - 输出 Top-N 静态字段、监听方法、调度任务
 *
 * 注意：
 *  - 大小为估算值（无 Instrumentation Agent，无法精确）
 *  - 只能覆盖静态字段引用的对象图；纯实例对象（玩家持有等）需 Heap Dump
 *  - 反射 ClassLoader.classes 在 Java 9+ 可能需 --add-opens java.base/java.lang=ALL-UNNAMED
 */
object PluginMemoryProfiler {

    private const val MAX_OBJECTS_PER_PLUGIN = 300_000
    private const val MAX_DEPTH = 12
    private const val TOP_FIELDS = 15

    data class FieldStat(val owner: String, val name: String, val typeName: String, val bytes: Long)
    data class ListenerStat(val listenerClass: String, val events: List<String>, val methods: List<String>)
    data class PluginStat(
        val name: String,
        val version: String,
        val loadedClasses: Int,
        val staticBytes: Long,
        val topFields: List<FieldStat>,
        val listeners: List<ListenerStat>,
        val scheduledTasks: Int,
        val note: String? = null,
    )

    fun profileAll(): List<PluginStat> {
        val taskCounts = Bukkit.getScheduler().pendingTasks
            .groupingBy { it.owner?.name ?: "unknown" }.eachCount()
        val listenerMap = collectListenersByPlugin()
        return Bukkit.getPluginManager().plugins.map { p ->
            profileOne(p, taskCounts[p.name] ?: 0, listenerMap[p.name].orEmpty())
        }.sortedByDescending { it.staticBytes }
    }

    private fun profileOne(plugin: Plugin, tasks: Int, listeners: List<ListenerStat>): PluginStat {
        val cl = plugin.javaClass.classLoader
        val classes = loadedClassesOf(cl) ?: return PluginStat(
            plugin.name, plugin.description.version, 0, 0, emptyList(), listeners, tasks,
            note = "无法读取 ClassLoader.classes（可能需 --add-opens java.base/java.lang=ALL-UNNAMED）"
        )
        val visited = IdentityHashMap<Any, Unit>()
        val fieldStats = mutableListOf<FieldStat>()
        var totalBytes = 0L
        for (c in classes) {
            if (c.classLoader !== cl) continue
            if (isTaboolibClass(c.name)) continue
            val fields = runCatching { c.declaredFields }.getOrNull() ?: continue
            for (f in fields) {
                if (!Modifier.isStatic(f.modifiers)) continue
                if (f.type.isPrimitive) continue
                runCatching { f.isAccessible = true }
                val v = runCatching { f.get(null) }.getOrNull() ?: continue
                if (visited.size >= MAX_OBJECTS_PER_PLUGIN) break
                val before = visited.size
                val bytes = deepSize(v, visited, 0)
                if (bytes > 0) {
                    fieldStats += FieldStat(c.name, f.name, v.javaClass.name, bytes)
                    totalBytes += bytes
                }
                if (before == visited.size && bytes == 0L) Unit
            }
        }
        val top = fieldStats.sortedByDescending { it.bytes }.take(TOP_FIELDS)
        return PluginStat(plugin.name, plugin.description.version, classes.size, totalBytes, top, listeners, tasks)
    }

    fun isTaboolibClass(fqcn: String): Boolean {
        return fqcn.contains(".taboolib.")
                || fqcn.startsWith("taboolib.")
                || fqcn.startsWith("kotlin.")
                || fqcn.startsWith("kotlinx.")
                || fqcn.startsWith("io.izzel.taboolib")
                || fqcn.contains(".tabooproject.")
                || fqcn.startsWith("org.tabooproject.")
    }

    // --- ClassLoader 反射 ---

    private fun loadedClassesOf(cl: ClassLoader): List<Class<*>>? {
        // 优先读 Bukkit PluginClassLoader.classes（不在 java.base，无需 --add-opens）
        runCatching {
            val cls = cl.javaClass
            // 向上找含 "classes" 字段的 PluginClassLoader（兼容 Paper/Spigot 各版本）
            var c: Class<*>? = cls
            while (c != null) {
                val f = c.declaredFields.firstOrNull { it.name == "classes" && Map::class.java.isAssignableFrom(it.type) }
                if (f != null) {
                    f.isAccessible = true
                    @Suppress("UNCHECKED_CAST")
                    val m = f.get(cl) as Map<String, Class<*>>
                    return synchronized(m) { m.values.toList() }
                }
                c = c.superclass
            }
        }
        // 回退：反射 java.lang.ClassLoader.classes（需 --add-opens）
        return runCatching {
            val f = ClassLoader::class.java.getDeclaredField("classes")
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val v = f.get(cl) as java.util.Vector<Class<*>>
            synchronized(v) { v.toList() }
        }.getOrNull()
    }

    // --- 监听器 / 方法名 收集 ---

    private fun collectListenersByPlugin(): Map<String, List<ListenerStat>> {
        // 通过 HandlerList.getHandlerLists() 拿全部，再按 plugin 分组
        val out = mutableMapOf<String, MutableMap<String, MutableSet<String>>>() // plugin -> listenerClass -> events
        val handlerLists = runCatching {
            val m = HandlerList::class.java.getMethod("getHandlerLists")
            @Suppress("UNCHECKED_CAST")
            m.invoke(null) as ArrayList<HandlerList>
        }.getOrNull() ?: return emptyMap()
        for (hl in handlerLists) {
            val regs = runCatching { hl.registeredListeners }.getOrNull() ?: continue
            for (r in regs) {
                val pn = r.plugin?.name ?: continue
                val lc = r.listener.javaClass.name
                // 反向推断事件类型：用 registration 内部字段
                val eventName = guessEventName(hl)
                out.getOrPut(pn) { mutableMapOf() }
                    .getOrPut(lc) { mutableSetOf() }.add(eventName)
            }
        }
        // 再用反射列出每个 listener 类的 @EventHandler 方法名
        return out.mapValues { (_, m) ->
            m.map { (lc, events) ->
                val methods = runCatching {
                    Class.forName(lc).declaredMethods.filter { it.isAnnotationPresent(org.bukkit.event.EventHandler::class.java) }
                        .map { it.name }
                }.getOrDefault(emptyList())
                ListenerStat(lc, events.toList().sorted(), methods)
            }
        }
    }

    private fun guessEventName(hl: HandlerList): String = runCatching {
        // HandlerList 没有暴露事件类，遍历堆栈找其外部类是不靠谱的；用 toString 或父字段
        // 一个稳妥的办法：扫描所有 Event 子类的 getHandlerList() 静态方法返回值匹配 hl
        // 这里简化为显示 hashcode；想精确可启用下面的 deep-scan
        "HandlerList@${Integer.toHexString(System.identityHashCode(hl))}"
    }.getOrDefault("?")

    // --- shallow-size 估算 + BFS ---

    private const val HEADER = 16L
    private const val REF = 4L // 假设压缩指针；64-bit 无压缩为 8

    private fun shallowSize(o: Any): Long {
        val c = o.javaClass
        if (c.isArray) {
            val len = java.lang.reflect.Array.getLength(o).toLong()
            val ct = c.componentType
            val elem = if (ct.isPrimitive) primitiveSize(ct) else REF
            return align(HEADER + 4 + len * elem)
        }
        var size = HEADER
        var cls: Class<*>? = c
        while (cls != null && cls != Any::class.java) {
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                size += if (f.type.isPrimitive) primitiveSize(f.type) else REF
            }
            cls = cls.superclass
        }
        return align(size)
    }

    private fun primitiveSize(t: Class<*>): Long = when (t) {
        java.lang.Boolean.TYPE, java.lang.Byte.TYPE -> 1
        java.lang.Character.TYPE, java.lang.Short.TYPE -> 2
        java.lang.Integer.TYPE, java.lang.Float.TYPE -> 4
        java.lang.Long.TYPE, java.lang.Double.TYPE -> 8
        else -> REF
    }

    private fun align(n: Long): Long = (n + 7L) and -8L

    private fun deepSize(root: Any, visited: IdentityHashMap<Any, Unit>, startDepth: Int): Long {
        if (visited.size >= MAX_OBJECTS_PER_PLUGIN) return 0
        val stack = ArrayDeque<Pair<Any, Int>>()
        stack.addLast(root to startDepth)
        var total = 0L
        while (stack.isNotEmpty()) {
            val (obj, depth) = stack.removeLast()
            if (visited.containsKey(obj)) continue
            visited[obj] = Unit
            total += shallowSize(obj)
            if (depth >= MAX_DEPTH) continue
            if (visited.size >= MAX_OBJECTS_PER_PLUGIN) break
            val c = obj.javaClass
            if (c.isArray) {
                if (c.componentType.isPrimitive) continue
                val arr = obj as Array<*>
                for (e in arr) if (e != null) stack.addLast(e to depth + 1)
                continue
            }
            // String 内部 char/byte 数组已被 shallowSize 不含；此处不递归内部以省时
            if (obj is String) continue
            var cls: Class<*>? = c
            while (cls != null && cls != Any::class.java) {
                for (f in cls.declaredFields) {
                    if (Modifier.isStatic(f.modifiers)) continue
                    if (f.type.isPrimitive) continue
                    runCatching { f.isAccessible = true }
                    val v = runCatching { f.get(obj) }.getOrNull() ?: continue
                    stack.addLast(v to depth + 1)
                }
                cls = cls.superclass
            }
        }
        return total
    }
}
