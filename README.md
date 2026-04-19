# MemoryAnalyzer

基于 TabooLib 的 Bukkit 插件，用于按 **插件维度** 分析服务器内存占用，并以 YAML 文件保存报告。

## 构建

```bash
./gradlew build
```

产物位于 `build/libs/MemoryAnalyzer-1.0.0.jar`，丢入服务端 `plugins/` 目录即可。

## 指令

| 指令 | 说明 |
|------|------|
| `/memana` | 异步生成内存报告，保存到 `plugins/MemoryAnalyzer/reports/memory-yyyy-MM-dd_HH-mm-ss.yml` |
| `/memana gc` | 请求 JVM 进行一次 GC |

权限节点：`memana.use`

## 报告内容

每个非 TabooLib 插件输出：

- `version` — 插件版本
- `loaded-classes` — 已加载类数量
- `static-bytes` / `static-mb` — 静态字段引用对象图的估算大小
- `scheduled-tasks` — 当前调度任务数
- `top-static-fields` — 占用最大的 Top-15 静态字段（含 `类名#字段名`、类型、大小）
- `listeners` — 注册的事件监听类与方法名

示例片段：

```yaml
plugins:
  SomePlugin:
    version: 1.2.3
    loaded-classes: 187
    static-mb: 43.501
    scheduled-tasks: 4
    top-static-fields:
      - field: com.foo.Cache#GLOBAL_MAP
        type: java.util.concurrent.ConcurrentHashMap
        mb: 29.755
    listeners:
      - class: com.foo.JoinListener
        methods: [onJoin, onQuit]
```

## 说明

- 大小为 **估算值**（无 Java Agent 无法精确）。仅覆盖静态字段引用的对象图；玩家/实体等非静态持有不会归属到具体插件，需用 Heap Dump (jmap/JFR) 进一步分析。
- 自动过滤 TabooLib 自身及其重定向类（`*.taboolib.*`、`kotlin.*`、`kotlinx.*` 等）。
- 通过 Bukkit `PluginClassLoader.classes` 反射枚举类，无需 `--add-opens` 启动参数。
