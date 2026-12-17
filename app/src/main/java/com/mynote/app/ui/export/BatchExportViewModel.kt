package com.mynote.app.ui.export

import android.content.Intent
import android.util.Log
import androidx.compose.ui.text.TextMeasurer
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mynote.app.data.export.ImageExportManager
import com.mynote.app.data.export.NoteImageRenderer
import com.mynote.app.data.export.PageMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 主页多选批量导出图片：按列表顺序逐篇渲染，普通笔记一篇一张长图，
 * 单篇导出高度超过 [BATCH_SINGLE_MAX_HEIGHT_PX] 时自动分页，避免单张位图过大。
 *
 * 复用单篇导出的「逐页回调 + 写盘 + 立即回收」管线，峰值内存仍约一页。
 */
class BatchExportViewModel(
    private val renderer: NoteImageRenderer,
    private val exportManager: ImageExportManager,
    private val measurer: TextMeasurer,
    private val notes: List<NoteImageRenderer.NoteData>
) : ViewModel() {

    sealed interface State {
        /** 正在生成：[done] 为已完成的篇数，[title] 为当前篇标题。 */
        data class Working(
            val done: Int,
            val total: Int,
            val title: String,
            val page: Int = 0,
            val pageTotal: Int = 0
        ) : State

        data class Ready(
            val files: List<File>,
            val noteCount: Int,
            val pageCount: Int,
            val failedNotes: Int,
            val skippedImages: Int
        ) : State

        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(
        State.Working(0, notes.size, notes.firstOrNull()?.title.orEmpty())
    )
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    init {
        if (notes.isEmpty()) {
            _state.value = State.Error("没有可导出的笔记")
        } else {
            renderAll()
        }
    }

    /** 失败后重试整批；有空任务在跑时忽略，避免重复渲染。 */
    fun retry() {
        if (notes.isEmpty() || job?.isActive == true) return
        renderAll()
    }

    /** 缓存文件的 FileProvider 分享 Intent；批量导出统一为多图分享。 */
    suspend fun shareIntentFor(files: List<File>): Result<Intent> =
        withContext(Dispatchers.IO) {
            runCatching {
                exportManager.buildShareIntent(files.map { exportManager.cachePageUri(it) })
            }
        }

    private fun renderAll() {
        job = viewModelScope.launch {
            _state.value = State.Working(0, notes.size, notes.firstOrNull()?.title.orEmpty())
            try {
                val sessionDir = withContext(Dispatchers.IO) { exportManager.prepareCache() }
                // 整批共用一个时间戳，跨零点时文件名日期也保持一致
                val stamp = System.currentTimeMillis()
                val files = mutableListOf<File>()
                val skippedImages = LinkedHashSet<String>()
                var successfulNotes = 0
                var totalPages = 0
                var failedNotes = 0

                notes.forEachIndexed { index, note ->
                    _state.value = State.Working(index, notes.size, note.title)
                    val base = exportManager.batchBaseName(index + 1, note.title, stamp)
                    val written = mutableListOf<File>()
                    try {
                        val measurement =
                            renderer.measure(note, NoteImageRenderer.EXPORT_SCALE, measurer)
                        skippedImages += measurement.unreadableImages
                        val mode = modeForHeight(measurement.totalHeightPx)
                        val pages = try {
                            renderToFiles(note, mode, base, sessionDir, index, written, skippedImages)
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            // 单张长图失败（最常见是 OOM）：删掉半成品，退回分页重试一次
                            if (mode != PageMode.SINGLE) throw t
                            deleteQuietly(written)
                            written.clear()
                            renderToFiles(note, PageMode.PAGED, base, sessionDir, index, written, skippedImages)
                        }
                        files += written
                        totalPages += pages
                        successfulNotes++
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        deleteQuietly(written)
                        Log.w(TAG, "批量导出第 ${index + 1} 篇失败", t)
                        failedNotes++
                    }
                }

                _state.value = if (files.isEmpty()) {
                    State.Error("生成图片失败")
                } else {
                    State.Ready(
                        files = files,
                        noteCount = successfulNotes,
                        pageCount = totalPages,
                        failedNotes = failedNotes,
                        skippedImages = skippedImages.size
                    )
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Log.w(TAG, "批量导出失败", t)
                _state.value = State.Error("生成图片失败")
            }
        }
    }

    /** 渲染一篇的全部页面；每页写盘后立即回收位图，返回页数。 */
    private suspend fun renderToFiles(
        note: NoteImageRenderer.NoteData,
        mode: PageMode,
        base: String,
        sessionDir: File,
        index: Int,
        written: MutableList<File>,
        skippedImages: MutableSet<String>
    ): Int {
        var pages = 0
        renderer.renderPages(note, mode, NoteImageRenderer.EXPORT_SCALE, measurer) { page, total ->
            pages = total
            skippedImages += page.skippedImages
            val file = exportManager.cacheFile(sessionDir, base, page.index, total)
            // 先登记再写：写入中途失败时，外层能把这个半成品一起删掉
            written += file
            try {
                withContext(Dispatchers.IO) { exportManager.writePageFile(file, page) }
            } finally {
                page.bitmap.recycle()
            }
            _state.value = State.Working(index, notes.size, note.title, page.index + 1, total)
        }
        return pages
    }

    private fun deleteQuietly(files: List<File>) {
        files.forEach { runCatching { it.delete() } }
    }

    companion object {
        private const val TAG = "BatchExport"

        /** 超过该导出高度就改分页；与单篇导出的「长图较大」提醒阈值一致。 */
        internal const val BATCH_SINGLE_MAX_HEIGHT_PX = NoteImageRenderer.SINGLE_WARN_HEIGHT_PX

        internal fun modeForHeight(heightPx: Int): PageMode =
            if (heightPx <= BATCH_SINGLE_MAX_HEIGHT_PX) PageMode.SINGLE else PageMode.PAGED

        /**
         * 进度条比例：已完成篇数 + 当前篇已写页数占比。
         * 不用 done+1，否则最后一篇还在渲染时进度条已到 100%。
         */
        internal fun progressFraction(done: Int, page: Int, pageTotal: Int, total: Int): Float {
            if (total <= 0) return 0f
            val within = if (pageTotal > 0) page.toFloat() / pageTotal else 0f
            return ((done + within) / total).coerceIn(0f, 1f)
        }

        fun factory(
            renderer: NoteImageRenderer,
            exportManager: ImageExportManager,
            measurer: TextMeasurer,
            notes: List<NoteImageRenderer.NoteData>
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { BatchExportViewModel(renderer, exportManager, measurer, notes) }
        }
    }
}
