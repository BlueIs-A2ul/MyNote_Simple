# 多图导出保存失败与分享缓存竞态修复 — 设计文档

- 日期：2026-12-17
- 状态：已实现（2026-12-17，全量 444 单测通过）

## 问题

1. **多图保存必然失败（已保存 0 张，写入中断）**：`ImageExportManager.copyCacheToTree` 把 `OpenDocumentTree` 返回的目录树 Uri 直接当作父文档 Uri 传给 `DocumentsContract.createDocument`。`createDocument` 内部解析文档 Id 时要求 Uri 形如 `…/tree/<treeId>/document/<docId>`，纯 tree Uri 会抛 `IllegalArgumentException: Invalid URI`，在第一张即失败，`done = 0`。
2. **直接分享偶发图片局部文字缺失**：保存与分享共用同一份渲染结果，渲染器正常路径无丢行逻辑问题；风险在于分享 Uri 指向 `cacheDir/exports/` 这一全局可变目录，每次导出开头 `prepareCache()` 会清空整个目录并复用同名文件。目标应用异步读取分享 Uri 期间，若再次导出、再次分享或批量导出页旋转重建触发新一轮渲染，旧文件可能被删除/覆盖，目标应用可能读到半截 PNG。此外多图分享只设置 `EXTRA_STREAM`，未设置 `ClipData`，部分目标应用对列表 Uri 的授权兼容性不足。

## 方案

### 1. SAF 父文档 Uri

`ImageExportManager` 新增内部方法 `treeParentDocumentUri(treeUri): Uri`：
```kotlin
DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
```
`copyCacheToTree` 用其作为 `createDocument` 的父文档 Uri，其余写入逻辑不变。

### 2. 分享缓存隔离

- `prepareCache(): File` 每次导出创建独立会话子目录 `cacheDir/exports/export-<时间戳>-<UUID>/` 并返回。
- `cacheFile(sessionDir, base, index, total)` 将页面写入该会话目录，不再复用全局文件名。
- 清理策略：清理 `cacheDir/exports/` 下最后修改时间早于 24 小时（`EXPORT_CACHE_TTL_MS`）的条目（兼容旧版遗留根目录文件），近期会话保留，避免正在被分享目标读取的文件被下一次导出删除。
- FileProvider `file_paths.xml` 已暴露整个 `exports/`，子目录无需改配置。

### 3. 多图分享 ClipData

`buildShareIntent` 为单图/多图都设置 `ClipData`（mime `image/png`，逐项加入全部 Uri），保留 `EXTRA_STREAM` 与 `FLAG_GRANT_READ_URI_PERMISSION`。

## 测试

- `treeParentDocumentUri` 生成合法父文档 Uri，`DocumentsContract.getDocumentId` 得到树根文档 Id。
- `prepareCache` 每次返回新会话目录；近期旧会话保留，超过 TTL 的旧会话与旧文件被清理。
- `cacheFile` 输出位于当前会话目录。
- 分享 Intent 单图/多图均带 ClipData 且包含全部 Uri、mime 正确。
- 批量导出的新会话不会删除近期旧会话文件。
