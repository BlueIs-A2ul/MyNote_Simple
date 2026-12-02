package com.mynote.app.ui.notes

import android.content.Context
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mynote.app.data.backup.BackupManager
import com.mynote.app.data.db.AppDatabase
import com.mynote.app.data.db.NoteEntity
import com.mynote.app.data.db.NoteSortMode
import com.mynote.app.data.image.ImageStore
import com.mynote.app.data.repository.NoteRepository
import com.mynote.app.data.settings.NoteFilterStore
import com.mynote.app.data.settings.NoteSortStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotesViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repo: NoteRepository
    private lateinit var vm: NotesViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().build()
        repo = NoteRepository(db.noteDao(), db.categoryDao(), db.noteRevisionDao(), ImageStore(context), db)
        // 排序与筛选偏好跨测试共享同一 SharedPreferences，显式复位避免顺序依赖
        NoteSortStore(context).setMode(NoteSortMode.UPDATED_DESC)
        NoteFilterStore(context).write(CategoryFilter.All.encodeToken())
        vm = newVm()
    }

    @After
    fun teardown() {
        vm.viewModelScope.cancel()
        Dispatchers.resetMain()
        db.close()
    }

    @Test
    fun enterSelectionSelectsNoteAndEnablesMode() {
        vm.enterSelection(1L)
        assertTrue(vm.selectionMode.value)
        assertEquals(setOf(1L), vm.selectedIds.value)
    }

    @Test
    fun toggleSelectAddsAndRemoves() {
        vm.enterSelection(1L)
        vm.toggleSelect(2L)
        assertEquals(setOf(1L, 2L), vm.selectedIds.value)
        vm.toggleSelect(1L)
        assertEquals(setOf(2L), vm.selectedIds.value)
    }

    @Test
    fun selectAllSelectsVisibleNotes() = runTest(dispatcher) {
        val a = repo.saveNote(null, "a", "c", null, false, null)
        val b = repo.saveNote(null, "b", "c", null, false, null)
        vm.notes.first { it != null && it.isNotEmpty() }
        vm.selectAll()
        assertEquals(setOf(a, b), vm.selectedIds.value)
    }

    @Test
    fun exitSelectionClearsState() {
        vm.enterSelection(1L)
        vm.exitSelection()
        assertFalse(vm.selectionMode.value)
        assertTrue(vm.selectedIds.value.isEmpty())
    }

    @Test
    fun toggleLastSelectedExitsSelectionMode() {
        vm.enterSelection(1L)
        vm.toggleSelect(1L)
        assertFalse(vm.selectionMode.value)
        assertTrue(vm.selectedIds.value.isEmpty())
    }

    @Test
    fun selectAllOnEmptyListDoesNothing() = runTest(dispatcher) {
        // 首帧加载中（notes == null）时全选不动作也不崩溃
        assertNull(vm.notes.value)
        vm.selectAll()
        assertTrue(vm.selectedIds.value.isEmpty())

        // 列表为空时全选同样不动作
        vm.notes.first { it != null }
        assertTrue(vm.notes.value.orEmpty().isEmpty())
        vm.selectAll()
        assertTrue(vm.selectedIds.value.isEmpty())
    }

    @Test
    fun onFilterSelectClearsSelection() {
        vm.enterSelection(1L)
        assertTrue(vm.selectionMode.value)

        vm.onFilterSelect(CategoryFilter.Uncategorized)

        assertFalse(vm.selectionMode.value)
        assertTrue(vm.selectedIds.value.isEmpty())
        assertEquals(CategoryFilter.Uncategorized, vm.selectedFilter.value)
    }

    @Test
    fun batchDeleteSoftDeletesSelectedNotesAndExits() = runTest(dispatcher) {
        val a = repo.saveNote(null, "a", "c", null, false, null)
        val b = repo.saveNote(null, "b", "c", null, false, null)
        vm.enterSelection(a)
        vm.toggleSelect(b)

        // 批次 K（v1.15.0）：batchDelete 改为回传被删的 id 列表，供列表页「撤销」恢复
        val done = CompletableDeferred<List<Long>>()
        vm.batchDelete(onDone = { done.complete(it) }, onFailed = { done.complete(emptyList()) })
        assertEquals(setOf(a, b), done.await().toSet())

        assertNotNull(db.noteDao().getById(a)?.deletedAt)
        assertNotNull(db.noteDao().getById(b)?.deletedAt)
        assertFalse(vm.selectionMode.value)
        assertTrue(vm.selectedIds.value.isEmpty())
    }

    /** 批次 K（条目 117）：批量删除后的「撤销」把这一批笔记恢复回可见列表。 */
    @Test
    fun restoreDeletedListBringsBackBatchDeletedNotes() = runTest(dispatcher) {
        val a = repo.saveNote(null, "a", "c", null, false, null)
        val b = repo.saveNote(null, "b", "c", null, false, null)
        vm.enterSelection(a)
        vm.toggleSelect(b)

        val deleted = CompletableDeferred<List<Long>>()
        vm.batchDelete(onDone = { deleted.complete(it) }, onFailed = { deleted.complete(emptyList()) })
        val ids = deleted.await()
        assertEquals(setOf(a, b), ids.toSet())
        assertNotNull(db.noteDao().getById(a)?.deletedAt)

        vm.restoreDeleted(ids)

        // 恢复在 viewModelScope 里异步执行：等列表流重新出现这两条（Room 失效通知驱动）
        val visible = vm.notes.first { list ->
            list?.map { it.id }?.containsAll(listOf(a, b)) == true
        }.orEmpty()
        assertTrue(visible.map { it.id }.containsAll(listOf(a, b)))
        assertNull(db.noteDao().getById(a)?.deletedAt)
    }

    @Test
    fun batchSetCategoryMovesSelectedNotes() = runTest(dispatcher) {
        val a = repo.saveNote(null, "a", "c", null, false, null)
        val b = repo.saveNote(null, "b", "c", null, false, null)
        val catId = repo.addCategory("工作", 0)
        vm.enterSelection(a)
        vm.toggleSelect(b)

        val done = CompletableDeferred<Int>()
        vm.batchSetCategory(catId, onDone = { done.complete(it) }, onFailed = { done.complete(-1) })
        assertEquals(2, done.await())
        assertEquals(catId, db.noteDao().getById(a)?.categoryId)
        assertEquals(catId, db.noteDao().getById(b)?.categoryId)
    }

    @Test
    fun batchSetCategoryNullMovesToUncategorized() = runTest(dispatcher) {
        val catId = repo.addCategory("工作", 0)
        val a = repo.saveNote(null, "a", "c", catId, false, null)
        vm.enterSelection(a)

        val done = CompletableDeferred<Int>()
        vm.batchSetCategory(null, onDone = { done.complete(it) }, onFailed = { done.complete(-1) })
        assertEquals(1, done.await())
        assertNull(db.noteDao().getById(a)?.categoryId)
    }

    @Test
    fun batchSetPinnedUpdatesSelectedNotes() = runTest(dispatcher) {
        val a = repo.saveNote(null, "a", "c", null, false, null)
        val b = repo.saveNote(null, "b", "c", null, false, null)
        vm.enterSelection(a)
        vm.toggleSelect(b)

        val done = CompletableDeferred<Int>()
        vm.batchSetPinned(true, onDone = { done.complete(it) }, onFailed = { done.complete(-1) })
        assertEquals(2, done.await())
        assertTrue(db.noteDao().getById(a)?.pinned == true)
        assertTrue(db.noteDao().getById(b)?.pinned == true)
    }

    /** 批量导出图片：按当前可见列表顺序返回完整正文（不是选中顺序/主键顺序）。 */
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
        val actual = result.await()
        assertEquals(expected, actual.map { it.id })
        assertEquals(setOf("正文 a", "正文 c"), actual.map { it.content }.toSet())
    }

    /** 批量导出快照由 ViewModel 持有：旋转重建 Dialog 时内容不丢，关闭后清空。 */
    @Test
    fun startBatchExportKeepsSnapshotUntilCleared() = runTest(dispatcher) {
        val id = repo.saveNote(null, "标题", "正文", null, false, null)
        val note = db.noteDao().getById(id)!!
        assertNull(vm.batchExportNotes.value)

        vm.startBatchExport(listOf(note))
        val snapshot = vm.batchExportNotes.value
        assertEquals(1, snapshot?.size)
        assertEquals("标题", snapshot?.first()?.title)
        assertEquals("正文", snapshot?.first()?.content)

        vm.clearBatchExport()
        assertNull(vm.batchExportNotes.value)
    }

    /** 选中项在读取前被删除：不返回已删笔记；全部不可用时回调失败。 */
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

    @Test
    fun batchOpWithEmptySelectionDoesNotCallback() = runTest(dispatcher) {
        var called = false
        vm.batchDelete(onDone = { called = true }, onFailed = { called = true })
        vm.batchSetPinned(true, onDone = { called = true }, onFailed = { called = true })
        vm.batchSetCategory(null, onDone = { called = true }, onFailed = { called = true })
        assertFalse(called)
    }

    /** 条目 76：批量操作失败时回调 onFailed 并保留选中态（便于重试），不再让异常逃出协程崩溃。 */
    @Test
    fun batchFailureReportsErrorAndKeepsSelection() = runTest(dispatcher) {
        val id = repo.saveNote(null, "t", "c", null, false, null)
        vm.notes.first { !it.isNullOrEmpty() }
        vm.enterSelection(id)
        // 制造确定性的 DB 失败：删掉 notes 表（Robolectric 下 db.close() 之后查询仍能成功，不可靠）
        db.openHelper.writableDatabase.execSQL("DROP TABLE notes")
        assertTrue("表被删后查询应失败", runCatching { repo.getNotesByIds(listOf(id)) }.isFailure)

        val outcome = CompletableDeferred<String>()
        vm.batchDelete(onDone = { outcome.complete("done") }, onFailed = { outcome.complete("failed") })

        assertEquals("失败分支被回调", "failed", outcome.await())
        assertTrue("失败后应保留多选态，selectionMode=${vm.selectionMode.value}", vm.selectionMode.value)
        assertTrue("失败后应保留选中项，selected=${vm.selectedIds.value}", vm.selectedIds.value.contains(id))
    }

    // ---------- 分类筛选（全部 / 未分类 / 某个分类） ----------

    @Test
    fun filterAllObservesAllNotes() = runTest(dispatcher) {
        val catId = repo.addCategory("工作", 0)
        repo.saveNote(null, "a", "c", null, false, null)
        repo.saveNote(null, "b", "c", catId, false, null)
        vm.notes.first { it != null && it.isNotEmpty() }
        assertEquals(setOf("a", "b"), vm.notes.value.orEmpty().map { it.title }.toSet())
    }

    @Test
    fun filterUncategorizedObservesOnlyUncategorizedNotes() = runTest(dispatcher) {
        val catId = repo.addCategory("工作", 0)
        repo.saveNote(null, "有分类", "c", catId, false, null)
        repo.saveNote(null, "未分类", "c", null, false, null)
        vm.onFilterSelect(CategoryFilter.Uncategorized)
        vm.notes.first { it != null && it.isNotEmpty() }
        assertEquals(listOf("未分类"), vm.notes.value.orEmpty().map { it.title })
    }

    @Test
    fun filterSingleObservesOnlyThatCategoryNotes() = runTest(dispatcher) {
        val catA = repo.addCategory("工作", 0)
        val catB = repo.addCategory("生活", 0)
        repo.saveNote(null, "工作笔记", "c", catA, false, null)
        repo.saveNote(null, "生活笔记", "c", catB, false, null)
        vm.onFilterSelect(CategoryFilter.Single(catA))
        vm.notes.first { it != null && it.isNotEmpty() }
        assertEquals(listOf("工作笔记"), vm.notes.value.orEmpty().map { it.title })
    }

    @Test
    fun filterUncategorizedIgnoresDeletedNotes() = runTest(dispatcher) {
        val keep = repo.saveNote(null, "未分类", "c", null, false, null)
        val trash = repo.saveNote(null, "待删", "c", null, false, null)
        vm.onFilterSelect(CategoryFilter.Uncategorized)
        vm.notes.first { it != null && it.any { n -> n.id == trash } }

        db.noteDao().update(db.noteDao().getById(trash)!!.copy(deletedAt = 9L))

        vm.notes.first { it != null && it.none { n -> n.id == trash } }
        assertEquals(listOf(keep), vm.notes.value.orEmpty().map { it.id })
    }

    @Test
    fun newNoteCategoryIdFollowsFilter() {
        vm.onFilterSelect(CategoryFilter.All)
        assertNull(vm.newNoteCategoryId)
        vm.onFilterSelect(CategoryFilter.Uncategorized)
        assertNull(vm.newNoteCategoryId)
        vm.onFilterSelect(CategoryFilter.Single(7L))
        assertEquals(7L, vm.newNoteCategoryId)
    }

    /** 条目 92：空查询（冷启动首帧）不参与 200ms 防抖，非空输入仍然防抖。 */
    @Test
    fun searchDebounceSkipsEmptyQuery() {
        assertEquals(0L, NotesViewModel.searchDebounceMillis(""))
        assertEquals(200L, NotesViewModel.searchDebounceMillis("a"))
        assertEquals(200L, NotesViewModel.searchDebounceMillis("会议"))
    }

    /** 条目 78：备份导出在 ViewModel 作用域执行（旋转不取消），结果经状态回传。 */
    @Test
    fun exportBackupReportsCountThroughState() = runTest(dispatcher) {
        repo.saveNote(null, "a", "c", null, false, null)
        val out = java.io.ByteArrayOutputStream()
        val backup = BackupManager(
            context,
            ImageStore(context),
            db,
            openOutput = { out },
            openInput = { null }
        )
        val backupVm = newVm(backup)

        backupVm.exportBackup(android.net.Uri.parse("content://test/backup.zip"))

        val state = backupVm.backupUi.first { it.message != null }
        assertTrue("应报告导出条数，实际=" + state.message, state.message!!.contains("已导出 1 条笔记"))
        assertFalse(state.exporting)
        assertTrue("zip 应已写入", out.size() > 0)
        backupVm.viewModelScope.cancel()
    }

    @Test
    fun notesIsNullBeforeFirstEmission() {
        // 冷启动首帧（尚未订阅）时 notes 初始为 null，供页面渲染「加载中」占位而非空态
        assertNull(vm.notes.value)
    }

    @Test
    fun queryDebounceDelaysSearchResults() = runTest(dispatcher) {
        repo.saveNote(null, "abc", "c", null, false, null)
        repo.saveNote(null, "xyz", "c", null, false, null)
        vm.notes.first { it != null && it.size == 2 }

        vm.onQueryChange("abc")
        // 防抖窗口（200ms）内：搜索结果尚未触发，列表仍是旧全量值
        assertEquals(2, vm.notes.value.orEmpty().size)

        advanceTimeBy(210)
        runCurrent()
        vm.notes.first { it != null && it.size == 1 && it[0].title == "abc" }
        assertEquals(1, vm.notes.value.orEmpty().size)
    }

    @Test
    fun sortModeAppliesToUncategorizedFilter() = runTest(dispatcher) {
        repo.saveNote(null, "banana", "c", null, false, null)
        repo.saveNote(null, "Apple", "c", null, false, null)
        vm.onFilterSelect(CategoryFilter.Uncategorized)
        vm.notes.first { it != null && it.isNotEmpty() }

        vm.onSortSelect(NoteSortMode.TITLE_ASC)
        vm.notes.first { it != null && it.size == 2 && it[0].title == "Apple" }
        assertEquals(listOf("Apple", "banana"), vm.notes.value.orEmpty().map { it.title })
    }

    @Test
    fun sortModeAppliesToCategoryFilter() = runTest(dispatcher) {
        val catId = repo.addCategory("工作", 0)
        repo.saveNote(null, "banana", "c", catId, false, null)
        repo.saveNote(null, "Apple", "c", catId, false, null)
        vm.onFilterSelect(CategoryFilter.Single(catId))
        vm.notes.first { it != null && it.isNotEmpty() }

        vm.onSortSelect(NoteSortMode.TITLE_ASC)
        vm.notes.first { it != null && it.size == 2 && it[0].title == "Apple" }
        assertEquals(listOf("Apple", "banana"), vm.notes.value.orEmpty().map { it.title })
    }

    // ---------- 条目 91：多选随搜索 / 数据收敛 ----------

    /** 查询词变化后可见集合随之变化，多选必须清零，避免「看不见却被删」。 */
    @Test
    fun onQueryChangeClearsSelection() {
        vm.enterSelection(1L)
        assertTrue(vm.selectionMode.value)

        vm.onQueryChange("a")

        assertFalse(vm.selectionMode.value)
        assertTrue(vm.selectedIds.value.isEmpty())
    }

    /** 选中项被别处删除（软删/彻底删）后应从选中集剔除，避免计数虚高后删错。 */
    @Test
    fun selectionIsPrunedWhenNoteLeavesList() = runTest(dispatcher) {
        val a = repo.saveNote(null, "a", "c", null, false, null)
        val b = repo.saveNote(null, "b", "c", null, false, null)
        vm.notes.first { it != null && it.size == 2 }
        vm.enterSelection(a)
        vm.toggleSelect(b)
        assertEquals(setOf(a, b), vm.selectedIds.value)

        db.noteDao().update(db.noteDao().getById(b)!!.copy(deletedAt = 9L))
        vm.notes.first { it != null && it.size == 1 }
        runCurrent()

        assertEquals(setOf(a), vm.selectedIds.value)
        assertTrue(vm.selectionMode.value)
    }

    // ---------- 分类筛选记忆（1.14.1：退出重进不再回「全部」） ----------

    /** 预置存储后构造 ViewModel：冷启动直接是上次的筛选。 */
    @Test
    fun restoresPersistedFilterOnColdStart() {
        NoteFilterStore(context).write(CategoryFilter.Single(9L).encodeToken())
        val restored = newVm()
        try {
            assertEquals(CategoryFilter.Single(9L), restored.selectedFilter.value)
        } finally {
            restored.viewModelScope.cancel()
        }
    }

    /** 三种筛选都要落盘；回到「全部」也要落盘，否则旧分类会一直粘着。 */
    @Test
    fun onFilterSelectPersistsEveryKind() {
        vm.onFilterSelect(CategoryFilter.Uncategorized)
        assertEquals("uncategorized", NoteFilterStore(context).read())

        vm.onFilterSelect(CategoryFilter.Single(3L))
        assertEquals("category:3", NoteFilterStore(context).read())

        vm.onFilterSelect(CategoryFilter.All)
        assertEquals("all", NoteFilterStore(context).read())
    }

    /** 记住的分类已被删除：启动校验静默回落「全部」，并把存储覆写掉。 */
    @Test
    fun dropsRememberedCategoryThatNoLongerExists() = runTest(dispatcher) {
        NoteFilterStore(context).write(CategoryFilter.Single(999L).encodeToken())
        val restored = newVm()
        try {
            assertEquals(
                CategoryFilter.All,
                restored.selectedFilter.first { it == CategoryFilter.All }
            )
            assertEquals("all", NoteFilterStore(context).read())
        } finally {
            restored.viewModelScope.cancel()
        }
    }

    /** 记住的分类还在：启动校验不得改动用户的选择（空列表才算「删到一个不剩」）。 */
    @Test
    fun keepsRememberedCategoryThatStillExists() = runTest(dispatcher) {
        val catId = repo.addCategory("工作", 0)
        NoteFilterStore(context).write(CategoryFilter.Single(catId).encodeToken())
        val restored = newVm()
        try {
            // 等分类真正可读，并把 init 校验排空后再断言「没有被改回全部」
            repo.observeCategories().first { list -> list.any { it.id == catId } }
            advanceUntilIdle()
            assertEquals(CategoryFilter.Single(catId), restored.selectedFilter.value)
        } finally {
            restored.viewModelScope.cancel()
        }
    }

    private fun newVm(
        backup: BackupManager = BackupManager(context, ImageStore(context), db)
    ): NotesViewModel = NotesViewModel(
        repo,
        NoteSortStore(context),
        NoteFilterStore(context),
        backup
    )
}
