# 主页多选批量导出图片 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在主页多选态提供「导出图片」，按列表顺序逐篇生成纯白 PNG（普通笔记一张长图、超长自动分页），完成后可保存到文件夹或分享。

**Architecture:** 复用 `NoteImageRenderer.renderPages` 的逐页回调管线：`BatchExportViewModel` 逐篇测量/渲染/写缓存并立即回收位图，状态经 `StateFlow` 驱动全屏 `BatchExportDialog`；`NotesViewModel` 负责按当前可见顺序取完整正文，`ImageExportManager` 新增批量文件名。

**Tech Stack:** Kotlin 2.0 + Jetpack Compose Material 3 + ViewModel/StateFlow + Robolectric（原生图形）+ SAF/FileProvider。

**Spec:** `docs/superpowers/specs/2026-12-02-batch-image-export-design.md`

## Global Constraints

- 零新增第三方依赖、零新增权限；只用 SAF + FileProvider。
- 图片固定纯白 1080px 宽、无品牌元素，版式与单篇导出一致。
- 逐页写盘后立即 `recycle()`，不得在内存里收集全部页位图。
- 单篇高度阈值 12000px（导出像素），超过改自动分页。
- minSdk 24；Robolectric 测试 `@Config(sdk = [34])`，位图/文字测试加 `@GraphicsMode(NATIVE)`。
- 注释、文档、提交信息用中文；提交前缀 `feat:`。

## Review Focus

- 同名标题 + 分页后缀：两篇同名笔记的文件不得互相覆盖（序号前缀）。
- 超长笔记单张长图 OOM：必须回退分页并只保留最终文件。
- 保存在中途失败：目标目录里已写入的张数要如实报告，不能假装成功。
- 选中项在读取前被删除：跳过已删项；全部不可用时不打开空导出页。
- 大量选中（几十篇）时的顺序与进度：文件顺序必须与列表顺序一致，进度不能倒退。

---

### Task 1: 批量文件名

**Files:**
- Modify: `app/src/main/java/com/mynote/app/data/export/ImageExportManager.kt`
- Test: `app/src/test/java/com/mynote/app/data/export/ImageExportManagerTest.kt`

**Interfaces:**
- Consumes: 现有 `baseName(title, timestamp)`、`pageFileName(base, index, total)`。
- Produces: `fun batchBaseName(order: Int, title: String, timestamp: Long = System.currentTimeMillis()): String`，返回 `NN-标题-yyyyMMdd`。

- [ ] **Step 1: 写失败测试**

在 `ImageExportManagerTest` 增加：

```kotlin
@Test
fun batchBaseNamePrefixesTwoDigitOrderAndDate() {
    val timestamp = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 2) }.timeInMillis
    assertEquals("01-旅行-20261202", manager.batchBaseName(1, "旅行", timestamp))
    assertEquals("12-笔记-20261202", manager.batchBaseName(12, "   ", timestamp))
}

@Test
fun batchBaseNameKeepsSameTitlesDistinct() {
    val timestamp = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 2) }.timeInMillis
    assertNotEquals(
        manager.batchBaseName(1, "同名", timestamp),
        manager.batchBaseName(2, "同名", timestamp)
    )
}
```

补 `import org.junit.Assert.assertNotEquals`。

- [ ] **Step 2: 运行并确认失败**

Run: `./gradlew :app:testDebugUnitTest --tests "com.mynote.app.data.export.ImageExportManagerTest"`
Expected: 编译失败，`batchBaseName` 未定义。

- [ ] **Step 3: 实现**

在 `ImageExportManager.baseName` 下方：

```kotlin
/** 批量导出的基名：两位序号 + 标题 + 日期，序号保证同名笔记/同名标题不覆盖。 */
fun batchBaseName(order: Int, title: String, timestamp: Long = System.currentTimeMillis()): String =
    "${order.toString().padStart(2, '0')}-${baseName(title, timestamp)}"
```

- [ ] **Step 4: 运行并确认通过**

Run: `./gradlew :app:testDebugUnitTest --tests "com.mynote.app.data.export.ImageExportManagerTest"`
Expected: BUILD SUCCESSFUL，全部用例通过。

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/mynote/app/data/export/ImageExportManager.kt app/src/test/java/com/mynote/app/data/export/ImageExportManagerTest.kt
git commit -m "feat: 批量导出图片文件名（序号前缀）"
```

---

### Task 2: 按可见顺序取完整笔记

**Files:**
- Modify: `app/src/main/java/com/mynote/app/ui/notes/NotesViewModel.kt`
- Test: `app/src/test/java/com/mynote/app/ui/notes/NotesViewModelTest.kt`

**Interfaces:**
- Consumes: `repository.getNotesByIds(ids)`、`notes.value: List<NoteListItem>?`、`_selectedIds`。
- Produces: `fun prepareBatchExport(onReady: (List<NoteEntity>) -> Unit, onUnavailable: () -> Unit)`；成功回调按当前可见列表顺序、已过滤 `deletedAt != null`；空选中不回调；读取失败或全部不可用走 `onUnavailable`。

- [ ] **Step 1: 写失败测试**

在 `NotesViewModelTest` 多选区块增加：

```kotlin
@Test
fun prepareBatchExportReturnsSelectedNotesInVisibleOrder() = runTest(dispatcher) {
    val a = repo.saveNote(null, "a", "正文 a", null, false, null)
    val b = repo.saveNote(null, "b", "正文 b", null, false, null)
    val c = repo.saveNote(null, "c", "正文 c", null, false, null)
    val visible = vm.notes.first { it?.size == 3 }.orEmpty()
    vm.enterSelection(a)
    vm.toggleSelect(c)

    val result = CompletableDeferred<List<NoteEntity>>()
    vm.prepareBatchExport(
        onReady = { result.complete(it) },
        onUnavailable = { result.complete(emptyList()) }
    )

    val expected = visible.filter { it.id == a || it.id == c }.map { it.id }
    assertEquals(expected, result.await().map { it.id })
    assertEquals(setOf("正文 a", "正文 c"), result.await().map { it.content }.toSet())
}

@Test
fun prepareBatchExportSkipsDeletedAndReportsUnavailableWhenAllGone() = runTest(dispatcher) {
    val id = repo.saveNote(null, "待删", "正文", null, false, null)
    vm.notes.first { it?.any { n -> n.id == id } == true }
    vm.enterSelection(id)
    db.noteDao().update(db.noteDao().getById(id)!!.copy(deletedAt = 1L))

    val unavailable = CompletableDeferred<Boolean>()
    vm.prepareBatchExport(
        onReady = { unavailable.complete(false) },
        onUnavailable = { unavailable.complete(true) }
    )
    assertTrue(unavailable.await())
}
```

补 `import com.mynote.app.data.db.NoteEntity`。

- [ ] **Step 2: 运行并确认失败**

Run: `./gradlew :app:testDebugUnitTest --tests "com.mynote.app.ui.notes.NotesViewModelTest"`
Expected: 编译失败，`prepareBatchExport` 未定义。

- [ ] **Step 3: 实现**

在 `NotesViewModel` 批量操作区块 `batchSetPinned` 之后：

```kotlin
/**
 * 批量导出图片前取完整笔记：按当前可见列表顺序（置顶/排序/搜索结果）重排，
 * 跳过已被删除的条目；全部不可用时回调 onUnavailable，避免打开空的导出页。
 */
fun prepareBatchExport(onReady: (List<NoteEntity>) -> Unit, onUnavailable: () -> Unit) {
    val ids = _selectedIds.value
    if (ids.isEmpty()) return
    viewModelScope.launch {
        try {
            val byId = repository.getNotesByIds(ids.toList()).associateBy { it.id }
            val visible = notes.value.orEmpty()
            val ordered = (if (visible.isEmpty()) byId.values.toList() else visible.mapNotNull { byId[it.id] })
                .filter { it.deletedAt == null }
            if (ordered.isEmpty()) onUnavailable() else onReady(ordered)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            onUnavailable()
        }
    }
}
```

- [ ] **Step 4: 运行并确认通过**

Run: `./gradlew :app:testDebugUnitTest --tests "com.mynote.app.ui.notes.NotesViewModelTest"`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/mynote/app/ui/notes/NotesViewModel.kt app/src/test/java/com/mynote/app/ui/notes/NotesViewModelTest.kt
git commit -m "feat: 批量导出按可见顺序读取完整笔记"
```

---

### Task 3: BatchExportViewModel

**Files:**
- Create: `app/src/main/java/com/mynote/app/ui/export/BatchExportViewModel.kt`
- Test: `app/src/test/java/com/mynote/app/ui/export/BatchExportViewModelTest.kt`

**Interfaces:**
- Consumes: `NoteImageRenderer.measure(note, EXPORT_SCALE, measurer)`、`renderPages(note, mode, EXPORT_SCALE, measurer) { page, total -> }`、`ImageExportManager.prepareCache/cacheFile/batchBaseName/writePageFile/cachePageUri/buildShareIntent`。
- Produces:
  - `sealed interface State { Working(done, total, title, page, pageTotal); Ready(files, noteCount, pageCount, failedNotes, skippedImages); Error(message) }`
  - `val state: StateFlow<State>`、`fun retry()`、`suspend fun shareIntentFor(files: List<File>): Result<Intent>`
  - `companion object { internal fun modeForHeight(heightPx: Int): PageMode; fun factory(...) }`
  - `internal const val BATCH_SINGLE_MAX_HEIGHT_PX = NoteImageRenderer.SINGLE_WARN_HEIGHT_PX`

- [ ] **Step 1: 写失败测试**

新建 `BatchExportViewModelTest`（Robolectric + NATIVE，参考 `NoteExportViewModelTest` 的 setup）：

```kotlin
@Test
fun shortNotesProduceOneOrderedPngEach() = runTest(dispatcher) {
    val vm = newVm(listOf(
        NoteImageRenderer.NoteData("第一篇", "正文", "2026-12-02"),
        NoteImageRenderer.NoteData("第二篇", "正文", "2026-12-02")
    ))
    val ready = vm.state.filterIsInstance<BatchExportViewModel.State.Ready>().first()

    assertEquals(2, ready.noteCount)
    assertEquals(2, ready.pageCount)
    assertEquals(2, ready.files.size)
    assertTrue(ready.files[0].name.startsWith("01-第一篇-"))
    assertTrue(ready.files[1].name.startsWith("02-第二篇-"))
    assertEquals(0, ready.failedNotes)
    ready.files.forEach { file ->
        assertTrue(file.exists())
        assertEquals(listOf(0x89, 0x50, 0x4E, 0x47), file.readBytes().take(4).map { it.toInt() and 0xFF })
    }
}

@Test
fun longNoteFallsBackToPagedFilesWithSameBaseName() = runTest(dispatcher) {
    val vm = newVm(listOf(
        NoteImageRenderer.NoteData("长文", "长文本。".repeat(2000), "2026-12-02")
    ))
    val ready = vm.state.filterIsInstance<BatchExportViewModel.State.Ready>().first()

    assertTrue("超长笔记应分页，实际 ${ready.files.size} 张", ready.files.size > 1)
    assertTrue(ready.files.all { it.name.startsWith("01-长文-") })
    assertTrue(ready.files.first().name.endsWith("-1.png"))
    assertEquals(ready.files.size, ready.pageCount)
}

@Test
fun modeForHeightUsesSingleAtThresholdAndPagedAbove() {
    assertEquals(PageMode.SINGLE, BatchExportViewModel.modeForHeight(12000))
    assertEquals(PageMode.PAGED, BatchExportViewModel.modeForHeight(12001))
}

@Test
fun exportClearsStaleCacheBeforeRendering() = runTest(dispatcher) {
    val stale = File(exportManager.exportsForTest(), "old.png").apply { writeText("x") }
    val vm = newVm(listOf(NoteImageRenderer.NoteData("标题", "正文", "2026-12-02")))
    vm.state.filterIsInstance<BatchExportViewModel.State.Ready>().first()
    assertFalse(stale.exists())
}

@Test
fun emptyNoteListEndsInError() = runTest(dispatcher) {
    val vm = newVm(emptyList())
    val error = vm.state.filterIsInstance<BatchExportViewModel.State.Error>().first()
    assertEquals("没有可导出的笔记", error.message)
}
```

若 `ImageExportManager` 没有可用的目录读取方法，缓存清理测试改用 `File(context.cacheDir, "exports")` 直接构造（`prepareCache` 固定使用该目录）。

- [ ] **Step 2: 运行并确认失败**

Run: `./gradlew :app:testDebugUnitTest --tests "com.mynote.app.ui.export.BatchExportViewModelTest"`
Expected: 编译失败，`BatchExportViewModel` 未定义。

- [ ] **Step 3: 实现**

创建 `BatchExportViewModel`：

```kotlin
class BatchExportViewModel(
    private val renderer: NoteImageRenderer,
    private val exportManager: ImageExportManager,
    private val measurer: TextMeasurer,
    private val notes: List<NoteImageRenderer.NoteData>
) : ViewModel()
```

- `init` 调用 `renderAll()`；空列表直接 `State.Error("没有可导出的笔记")`。
- `renderAll()` 在 `viewModelScope` 中：`prepareCache` → 逐篇 `measure` 判定 `modeForHeight` → `renderToFiles`；单篇失败先删该篇文件，SINGLE 改 PAGED 重试一次，仍失败计入 `failedNotes` 并继续；全部失败 `Error("生成图片失败")`，否则 `Ready`。
- `renderToFiles`：`renderPages` 回调里 `cacheFile(base, page.index, total)` → `writePageFile` → `finally { page.bitmap.recycle() }`，并更新 `Working` 页进度。
- 基名用 `exportManager.batchBaseName(index + 1, note.title, stamp)`，整批共用 `System.currentTimeMillis()`。
- `skippedImages` 汇总 `measurement.unreadableImages` 与每页 `page.skippedImages`。
- `CancellationException` 一律重新抛出；其它异常单篇记录日志后继续。
- 顶部 `catch (t: Throwable)` 兜底 `Error("生成图片失败")`。
- `retry()` 仅在无在途任务时重新启动。

- [ ] **Step 4: 运行并确认通过**

Run: `./gradlew :app:testDebugUnitTest --tests "com.mynote.app.ui.export.BatchExportViewModelTest"`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/mynote/app/ui/export/BatchExportViewModel.kt app/src/test/java/com/mynote/app/ui/export/BatchExportViewModelTest.kt
git commit -m "feat: 批量导出图片 ViewModel（逐篇渲染与进度）"
```

---

### Task 4: 导出 Dialog、主页入口与接线

**Files:**
- Create: `app/src/main/java/com/mynote/app/ui/export/BatchExportDialog.kt`
- Modify: `app/src/main/java/com/mynote/app/ui/notes/NotesScreen.kt`
- Modify: `app/src/main/java/com/mynote/app/ui/navigation/AppNavHost.kt`
- Modify: `README.md`

**Interfaces:**
- Consumes: `BatchExportViewModel` 与 `NotesViewModel.prepareBatchExport`。
- Produces: `@Composable fun BatchExportDialog(notes: List<NoteImageRenderer.NoteData>, renderer: NoteImageRenderer, exportManager: ImageExportManager, onDismiss: () -> Unit)`；`NotesScreen` 新增 `imageRenderer: NoteImageRenderer`、`imageExportManager: ImageExportManager` 参数。

- [ ] **Step 1: 实现 Dialog**

全屏 `Dialog(usePlatformDefaultWidth = false)` + `PaperTopBar("导出图片")` + Snackbar：

- 独立 `ViewModelStoreOwner`，`DisposableEffect` 中 `viewModelStore.clear()`。
- Working：居中 `LinearProgressIndicator(progress = { (done + 1f) / total })`、`"正在生成 ${done + 1} / $total"`、当前标题、`"第 p / P 页"`（pageTotal > 0 时）。
- Ready：摘要 `"已生成 ${files.size} 张图片"`、`"共 $noteCount 篇笔记"`，失败/缺图各一行警告，底部 `OutlinedButton("保存到文件夹")` 与 `Button("分享")`。
- Error：文案 + `TextButton("重试")`。
- 保存：`rememberSaveable` 存待写路径 → `OpenDocumentTree` → `copyCacheToTree` → Snackbar `"已保存 N 张"` / 失败信息；写入中按钮禁用，返回提示「正在写入文件，请稍候」。
- 分享：`shareIntentFor` → `Intent.createChooser`；`ActivityNotFoundException` 提示「没有可分享的应用」。

- [ ] **Step 2: 主页入口**

`NotesScreen`：

- 新增参数 `imageRenderer`、`imageExportManager`。
- 多选态「操作」组、`"移动到分类"` 与 `"删除"` 之间插入：

```kotlin
PaperPanelItem(text = "导出图片", enabled = selectedIds.isNotEmpty(), showChevron = false) {
    menuOpen = false
    viewModel.prepareBatchExport(
        onReady = { notes ->
            viewModel.exitSelection()
            batchExportNotes = notes.map {
                NoteImageRenderer.NoteData(it.title, it.content, TimeFormat.date(it.updatedAt))
            }
        },
        onUnavailable = { scope.launch { snackbarHostState.showSnackbar("选中的笔记已不存在") } }
    )
}
```

- 文件末尾挂载 `batchExportNotes?.let { BatchExportDialog(...) { batchExportNotes = null } }`。
- `state` 用 `remember { mutableStateOf<List<NoteImageRenderer.NoteData>?>(null) }`。

- [ ] **Step 3: 接线**

`AppNavHost` 的 `NotesScreen` 调用点补 `imageRenderer = container.noteImageRenderer`、`imageExportManager = container.imageExportManager`。

- [ ] **Step 4: 编译与全量单测**

Run: `./gradlew :app:assembleDebug`
Expected: BUILD SUCCESSFUL。

Run: `./gradlew :app:testDebugUnitTest`
Expected: BUILD SUCCESSFUL；原 744 + 新增用例全部通过。

- [ ] **Step 5: 文档与提交**

- README 功能列表「导出」一行补充「主页多选可批量导出图片」。
- 设计文档状态改「已实现（2026-12-02）」。
- 本计划末尾补「修订记录」。

```bash
git add app/src/main/java/com/mynote/app/ui/export/BatchExportDialog.kt app/src/main/java/com/mynote/app/ui/notes/NotesScreen.kt app/src/main/java/com/mynote/app/ui/navigation/AppNavHost.kt README.md docs/superpowers/specs/2026-12-02-batch-image-export-design.md docs/superpowers/plans/2026-12-02-batch-image-export.md
git commit -m "feat: 主页多选批量导出图片"
```

---

## 修订记录

- 2026-12-02：初版（选择「短笔记一张长图、超长自动分页」方案后编写）。
- 2026-12-02：实现完成。执行中的一处调整：批量导出快照改由 `NotesViewModel` 持有（`startBatchExport/clearBatchExport`），而不是 `NotesScreen` 的 `remember`——否则旋转会直接关掉导出页；现为 Dialog 重建后重新生成。新增 10 个用例，全量 744 → 754 全绿；`assembleDebug` 通过。
