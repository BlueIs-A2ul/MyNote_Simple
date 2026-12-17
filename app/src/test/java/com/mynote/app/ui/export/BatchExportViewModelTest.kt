package com.mynote.app.ui.export

import android.content.Context
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.mynote.app.data.export.ImageExportManager
import com.mynote.app.data.export.NoteImageRenderer
import com.mynote.app.data.export.PageMode
import com.mynote.app.data.image.ImageStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatchExportViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var measurer: TextMeasurer
    private lateinit var renderer: NoteImageRenderer
    private lateinit var exportManager: ImageExportManager
    private var vm: BatchExportViewModel? = null

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        context = ApplicationProvider.getApplicationContext()
        measurer = TextMeasurer(
            defaultFontFamilyResolver = createFontFamilyResolver(context),
            defaultDensity = Density(1f, 1f),
            defaultLayoutDirection = LayoutDirection.Ltr,
            cacheSize = 0
        )
        renderer = NoteImageRenderer(ImageStore(context))
        exportManager = ImageExportManager(context)
    }

    @After
    fun teardown() {
        vm?.viewModelScope?.cancel()
        Dispatchers.resetMain()
    }

    private fun newVm(notes: List<NoteImageRenderer.NoteData>): BatchExportViewModel =
        BatchExportViewModel(renderer, exportManager, measurer, notes).also { vm = it }

    @Test
    fun shortNotesProduceOneOrderedPngEach() = runTest(dispatcher) {
        val vm = newVm(
            listOf(
                NoteImageRenderer.NoteData("第一篇", "正文", "2026-12-02"),
                NoteImageRenderer.NoteData("第二篇", "正文", "2026-12-02")
            )
        )
        val ready = vm.state.filterIsInstance<BatchExportViewModel.State.Ready>().first()

        assertEquals(2, ready.noteCount)
        assertEquals(2, ready.pageCount)
        assertEquals(2, ready.files.size)
        assertTrue(ready.files[0].name.startsWith("01-第一篇-"))
        assertTrue(ready.files[1].name.startsWith("02-第二篇-"))
        assertEquals(0, ready.failedNotes)
        ready.files.forEach { file ->
            assertTrue(file.exists())
            assertEquals(
                listOf(0x89, 0x50, 0x4E, 0x47),
                file.readBytes().take(4).map { it.toInt() and 0xFF }
            )
        }
    }

    @Test
    fun longNoteUsesPagedFilesWithSameBaseName() = runTest(dispatcher) {
        val vm = newVm(
            listOf(
                NoteImageRenderer.NoteData("长文", "长文本。".repeat(800), "2026-12-02")
            )
        )
        val ready = vm.state.filterIsInstance<BatchExportViewModel.State.Ready>().first()

        assertTrue("超长笔记应分页，实际 ${ready.files.size} 张", ready.files.size > 1)
        assertTrue(ready.files.all { it.name.startsWith("01-长文-") })
        assertTrue(ready.files.first().name.endsWith("-1.png"))
        assertEquals(ready.files.size, ready.pageCount)
        assertEquals(0, ready.failedNotes)
    }

    @Test
    fun modeForHeightUsesSingleAtThresholdAndPagedAbove() {
        assertEquals(PageMode.SINGLE, BatchExportViewModel.modeForHeight(12000))
        assertEquals(PageMode.PAGED, BatchExportViewModel.modeForHeight(12001))
    }

    @Test
    fun progressFractionTracksCompletedNotesAndCurrentPage() {
        assertEquals(0f, BatchExportViewModel.progressFraction(0, 0, 0, 2), 0.001f)
        assertEquals(0.125f, BatchExportViewModel.progressFraction(0, 1, 4, 2), 0.001f)
        assertEquals(0.5f, BatchExportViewModel.progressFraction(1, 0, 0, 2), 0.001f)
        assertEquals(1f, BatchExportViewModel.progressFraction(1, 4, 4, 2), 0.001f)
        assertEquals(0f, BatchExportViewModel.progressFraction(0, 0, 0, 0), 0.001f)
    }

    @Test
    fun exportUsesFreshSessionAndKeepsRecentCacheFiles() = runTest(dispatcher) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val recent = File(dir, "recent-export").apply { mkdirs() }
        val shared = File(recent, "old.png").apply { writeText("x") }
        val vm = newVm(listOf(NoteImageRenderer.NoteData("标题", "正文", "2026-12-02")))
        val ready = vm.state.filterIsInstance<BatchExportViewModel.State.Ready>().first()
        assertTrue(shared.exists())
        ready.files.forEach { file ->
            assertEquals(dir, file.parentFile?.parentFile)
            assertTrue(file.parentFile?.name.orEmpty().startsWith("export-"))
        }
    }

    @Test
    fun emptyNoteListEndsInError() = runTest(dispatcher) {
        val vm = newVm(emptyList())
        val error = vm.state.filterIsInstance<BatchExportViewModel.State.Error>().first()
        assertEquals("没有可导出的笔记", error.message)
    }
}
