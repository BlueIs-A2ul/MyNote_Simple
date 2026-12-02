# 主页多选批量导出图片 — 设计文档

- 日期：2026-12-02
- 状态：已实现（2026-12-02，755 个单测全绿 + `assembleDebug` 通过；真机 UI 手工验证待做）
- 关联：`docs/superpowers/specs/2026-09-10-note-image-export-design.md`（单篇图片导出）、`docs/superpowers/specs/2026-09-13-multi-select-design.md`（主页多选）
- 前置：brainstorming 结论 —— 选中多篇后批量导出；普通笔记一篇一张长图，单篇超长时自动分页，避免 OOM；完成后可保存到文件夹或分享。

## 1. 背景与问题

主页已支持长按进入多选，并对选中笔记批量置顶、移动分类、删除（`NotesScreen.kt` 多选态「操作」组）。图片导出目前只在编辑页可用，一次只能导出一篇。用户希望选中多篇后一次性导出为图片。

现有图片引擎 `NoteImageRenderer` 已具备逐页回调（`renderPages`）与纯白版式，调用方写盘后立即 `recycle()`，峰值内存约一页；`ImageExportManager` 已具备 SAF 写目录、FileProvider 分享与缓存清理。批量导出应复用这条管线，不引入新的渲染实现。

## 2. 目标与非目标

**目标**

- 多选态「操作」组新增「导出图片」；无选中时置灰。
- 按当前列表可见顺序逐篇导出，顺序与用户看到的一致。
- 每篇默认一张长图；单篇导出高度超过 12000px 时该篇自动改为分页（多张 PNG），控制单张位图内存。
- 全屏进度页展示「第 N/总数 篇」与页进度，生成完成后提供「保存到文件夹」与「分享」。
- 文件名带两位序号，避免同名笔记/多篇同名标题互相覆盖。
- 纯白 PNG、无品牌元素；零新增第三方依赖、零敏感权限（沿用 SAF + FileProvider）。

**非目标**

- 不把所有选中笔记合并成一张总长图（长内容容易 OOM，且不符合逐篇导出的直觉）。
- 不提供逐篇预览、逐篇切换「分页/长图」；模式由单篇高度自动决定。
- 不改动编辑页的单篇导出流程、txt 导出与 zip 备份。
- 不导出回收站笔记，不处理未保存的编辑器草稿。

## 3. 交互流程

### 3.1 入口

- 多选态「操作」组，在「移动到分类」与「删除」之间新增「导出图片」。
- 点击后：关闭操作面板 → `NotesViewModel.prepareBatchExport` 按 id 读取完整正文并按当前可见列表排序 → 退出多选 → 打开全屏 `BatchExportDialog`。
- 读取失败或笔记已被删除：Snackbar「选中的笔记已不存在」，不打开 Dialog。

### 3.2 生成

- Dialog 打开即开始渲染，不要求用户再点一次按钮。
- 逐篇串行：`measure` 判定模式 → `renderPages` 逐页写缓存并回收位图 → 下一篇。
- 进度区：进度条（已完成篇数/总篇数）、当前笔记标题、当前页/总页数。
- 返回键/顶栏返回：取消协程并关闭 Dialog；已写入的缓存由下一次导出前的 `prepareCache` 清理。
- 旋转：笔记快照由 `NotesViewModel` 持有（正文不放进 saved state），Dialog 随 composition 重建并重新开始渲染（不做断点续渲）。

### 3.3 完成

- 摘要：已生成 X 张图片（N 篇）；有失败时追加「M 篇生成失败」；有缺图时追加「有 K 张图片无法读取，已跳过」。
- 底部按钮：
  - 「保存到文件夹」：`OpenDocumentTree` 选择目录后写入全部 PNG；成功提示「已保存 X 张」，中途失败提示「已保存 X 张，写入中断：…」。
  - 「分享」：`ACTION_SEND` / `ACTION_SEND_MULTIPLE` + chooser；无可用应用时提示。
- 写入期间按钮禁用；返回时提示「正在写入文件，请稍候」，不直接关闭。
- 保存/分享后 Dialog 保持打开（与单篇导出一致），用户可继续分享或返回。

### 3.4 失败

- 单篇 `SINGLE` 渲染抛 OOM/IllegalArgumentException：删除该篇已写文件，自动改用 `PAGED` 重试一次。
- 单篇仍失败：删除该篇全部已写文件，计入失败篇数，继续下一篇。
- 全部失败：Error 状态，展示「生成图片失败」与「重试」。
- 部分失败：Ready 状态照常提供保存/分享，摘要中标注失败篇数。

## 4. 输出规则

| 项目 | 规则 |
|---|---|
| 顺序 | 当前列表可见顺序（置顶分组 + 当前排序 / 搜索结果） |
| 模式 | `measure(EXPORT_SCALE).totalHeightPx <= 12000` → 单张长图；否则自动分页 |
| 文件名 | `NN-标题-yyyyMMdd.png`；分页为 `NN-标题-yyyyMMdd-1.png`、`-2.png`… |
| 序号 | 两位起（`01`、`02`…，超过 99 自然增长），保证同名标题不覆盖 |
| 日期 | 整批共用导出当天日期（同一时间戳），避免跨零点文件名不一致 |
| 标题清洗 | 复用 `ImageExportManager.sanitizeName`（`FileNameSanitizer`，上限 40 字符） |
| 版式 | 与单篇导出完全一致：1080px 宽、纯白、无品牌元素 |
| 输出目录 | `cacheDir/exports`（FileProvider 已暴露），复用 `prepareCache` 清理旧文件 |

## 5. 架构与数据流

### 5.1 新增 / 修改文件

```
data/export/ImageExportManager.kt      # 新增 batchBaseName(order, title, timestamp)
ui/notes/NotesViewModel.kt             # 新增 prepareBatchExport：按可见顺序取完整 NoteEntity
ui/notes/NotesScreen.kt                # 多选入口、批量导出状态、挂载 Dialog
ui/navigation/AppNavHost.kt            # 向 NotesScreen 注入 renderer / exportManager
ui/export/BatchExportViewModel.kt      # 新增：逐篇渲染、进度、保存/分享意图
ui/export/BatchExportDialog.kt         # 新增：全屏进度/结果 UI + SAF 接线
app/src/test/...                       # 命名、批量 VM、列表取数顺序的测试
```

### 5.2 数据流

1. 用户点「导出图片」→ `NotesViewModel.prepareBatchExport` 用 `repository.getNotesByIds` 取完整正文，按 `notes.value` 顺序重排，回调给 UI。
2. UI 调 `NotesViewModel.startBatchExport` 把 `NoteImageRenderer.NoteData(title, content, TimeFormat.date(updatedAt))` 快照存进 ViewModel（旋转不丢），列表页据 `batchExportNotes` 挂载 `BatchExportDialog`。
3. Dialog 创建独立 `ViewModelStoreOwner`（关闭即取消）与 `BatchExportViewModel`，注入 `NoteImageRenderer`、`ImageExportManager`、`rememberTextMeasurer()`。
4. VM 启动：`prepareCache` → 逐篇 `measure` / `renderPages` → 每页写缓存文件并回收位图 → `StateFlow<State>` 更新进度/结果。
5. 完成后 UI 走 `OpenDocumentTree` + `copyCacheToTree`，或 `buildShareIntent` + chooser。

### 5.3 关键设计点

- **复用单页峰值内存模型**：不在内存中收集所有页，逐页写盘 + 立即回收；批量只是把单篇循环串行执行。
- **自动模式而非用户选择**：批量场景逐篇选择模式交互成本高；用高度阈值自动分页，普通笔记仍是一篇一张图。
- **序号前缀保证唯一**：同标题、同日期、分页后缀都可能撞名，序号放在最前最稳。
- **失败隔离**：单篇失败不终止整批；重试只在单篇内部发生，用户仍能拿到其余笔记的图片。
- **ViewModel 持有渲染状态**：Dialog 重建会取消并重新开始，但不会在 composition 里启动渲染，避免重复触发。

## 6. 错误处理

| 场景 | 行为 |
|---|---|
| 选中笔记在导出前被删除 | 回调「选中的笔记已不存在」，不打开 Dialog |
| 单篇单张长图 OOM/异常 | 删除该篇已写文件，自动改分页重试一次 |
| 单篇分页仍失败 | 计入失败篇数，继续下一篇 |
| 全部失败 | Error + 「重试」 |
| 缓存写入失败 | 该篇失败，继续下一批 |
| 保存目录写入失败 | 提示已保存张数与中断原因 |
| 分享无可用应用 | Snackbar「没有可分享的应用」 |
| 生成中返回 | 取消协程并关闭；缓存残留由下次清理 |
| 写入中返回 | 提示「正在写入文件，请稍候」 |

## 7. 测试策略

- `ImageExportManagerTest`：`batchBaseName` 序号补零、日期、空标题回退、同名不同序号不相等。
- `BatchExportViewModelTest`（Robolectric + `@GraphicsMode(NATIVE)`）：
  - 两篇短笔记 → 两张 PNG，文件名分别以 `01-`、`02-` 开头，状态为 Ready；
  - 一篇超长笔记 → 多页、文件名同基名带 `-1`/`-2` 后缀；
  - 高度阈值纯函数：12000 → SINGLE，12001 → PAGED；
  - 渲染前清理旧缓存文件。
- `NotesViewModelTest`：`prepareBatchExport` 按可见列表顺序返回完整正文；笔记被删除后回调失败；空选中不回调。
- 全量 755 个单测全绿（新增 11 个）；`assembleDebug` 通过。
- 真机手工验证（待做）：多选 3 篇短笔记 + 1 篇超长笔记 → 保存到文件夹 / 分享；同名标题不覆盖；旋转后重新生成；返回取消。

## 8. 涉及文件

| 文件 | 变更 |
|---|---|
| `data/export/ImageExportManager.kt` | 新增 `batchBaseName` |
| `ui/export/BatchExportViewModel.kt` | 新增 |
| `ui/export/BatchExportDialog.kt` | 新增 |
| `ui/notes/NotesViewModel.kt` | 新增 `prepareBatchExport` |
| `ui/notes/NotesScreen.kt` | 多选入口 + Dialog 挂载 |
| `ui/navigation/AppNavHost.kt` | 注入依赖 |
| `app/src/test/.../ImageExportManagerTest.kt` | 新增用例 |
| `app/src/test/.../BatchExportViewModelTest.kt` | 新增 |
| `app/src/test/.../NotesViewModelTest.kt` | 新增用例 |
| `README.md` | 功能列表补充批量导出 |
