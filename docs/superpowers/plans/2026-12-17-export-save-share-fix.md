# 多图导出修复实施计划

- 日期：2026-12-17

## 任务

1. 写设计文档（本批）、计划文档。
2. **测试先行**：更新/新增 `ImageExportManagerTest`、`BatchExportViewModelTest` 用例：
   - 父文档 Uri 可由 `DocumentsContract.getDocumentId` 解析为树根文档 Id；
   - `prepareCache` 返回新会话目录、隔离旧文件、按 TTL 清理过期条目；
   - `cacheFile` 基于会话目录；
   - 分享 Intent 的 ClipData 完整。
   运行相关测试确认红灯。
3. 修改 `ImageExportManager`：SAF 父文档 Uri、会话缓存目录与 TTL 清理、ClipData。
4. 修改 `NoteExportViewModel` / `BatchExportViewModel` 使用会话目录。
5. 更新旧设计文档中错误的 `createDocument(treeUri)` 用法与相关说明。
6. 运行导出相关测试，再跑全量 `:app:testDebugUnitTest`。
7. 在 worktree 提交（中文 + `fix:` 前缀），回主树 `merge --ff-only`，清理 worktree/分支。

## 修订记录

- 2026-12-17：初版；同日完成修复，导出相关单测与全量 444 单测通过，更新旧设计文档中的 SAF 用法与缓存说明。
