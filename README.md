# MemoryAnalyzer

基于 TabooLib 的 Bukkit 插件，按插件维度查看服务器内存占用。

## 安装

把构建好的 jar 放入服务端 `plugins/`，启动一次生成配置。

## 配置

`plugins/MemoryAnalyzer/config.yml`：

```yaml
web-port: 8765
```

改完保存即可，无需重启（下次执行 `/memana web` 会用新端口）。

## 指令

| 指令 | 说明 |
|------|------|
| `/memana` | 生成一份内存快照报告 |
| `/memana gc` | 触发一次 GC |
| `/memana web` | 启动网页面板（端口变更会自动切换） |
| `/memana web stop` | 停止网页面板 |
| `/memana web restart` | 重启网页面板 |

权限：`memana.use`

## 网页使用

执行 `/memana web` 后，控制台与聊天框会给出地址，例如：

```
http://localhost:8765
```

浏览器打开即可。点击列头排序，点击行展开详情，工具栏可调刷新间隔、过滤、暂停。

远程访问请放行对应端口。
