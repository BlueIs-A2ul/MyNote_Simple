package com.mynote.app.ui.export

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mynote.app.data.export.ImageExportManager
import com.mynote.app.data.export.NoteImageRenderer
import com.mynote.app.ui.components.PaperTopBar
import kotlinx.coroutines.launch
import java.io.File

/** 让导出 Dialog 拥有独立 ViewModel 生命周期，关闭时取消渲染与清空缓存状态。 */
private class BatchDialogViewModelStoreOwner : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
}

/**
 * 主页多选批量导出图片的全屏 Dialog：打开即开始逐篇渲染，完成后可保存到文件夹或分享。
 *
 * 不提供逐篇预览与模式选择——模式由 [BatchExportViewModel] 按单篇高度自动决定。
 */
@Composable
fun BatchExportDialog(
    notes: List<NoteImageRenderer.NoteData>,
    renderer: NoteImageRenderer,
    exportManager: ImageExportManager,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val measurer = rememberTextMeasurer()
    val owner = remember { BatchDialogViewModelStoreOwner() }
    val vm: BatchExportViewModel = viewModel(
        viewModelStoreOwner = owner,
        factory = BatchExportViewModel.factory(renderer, exportManager, measurer, notes)
    )
    DisposableEffect(Unit) {
        onDispose { owner.viewModelStore.clear() }
    }

    val state by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbarHost = remember { SnackbarHostState() }
    // 与单篇导出一致：待写文件存路径进 saved state，旋转后 SAF 回调仍能写入
    var pendingPaths by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    val pendingFiles: List<File>? = remember(pendingPaths) { pendingPaths?.map { File(it) } }
    var writing by remember { mutableStateOf(false) }

    fun showMessage(message: String) {
        scope.launch { snackbarHost.showSnackbar(message) }
    }

    fun dismiss() {
        if (writing) showMessage("正在写入文件，请稍候") else onDismiss()
    }

    val chooseTree = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val files = pendingFiles
        if (uri != null && files != null) {
            writing = true
            scope.launch {
                try {
                    exportManager.copyCacheToTree(uri, files)
                        .onSuccess { showMessage("已保存 $it 张") }
                        .onFailure { showMessage(it.message ?: "保存失败") }
                } finally {
                    writing = false
                }
            }
        }
        pendingPaths = null
    }

    fun save() {
        val ready = state as? BatchExportViewModel.State.Ready ?: return
        pendingPaths = ArrayList(ready.files.map { it.absolutePath })
        chooseTree.launch(null)
    }

    fun share() {
        val ready = state as? BatchExportViewModel.State.Ready ?: return
        scope.launch {
            vm.shareIntentFor(ready.files)
                .onSuccess { intent ->
                    try {
                        context.startActivity(Intent.createChooser(intent, "分享图片"))
                    } catch (e: ActivityNotFoundException) {
                        showMessage("没有可分享的应用")
                    }
                }
                .onFailure { showMessage(it.message ?: "分享失败") }
        }
    }

    Dialog(
        onDismissRequest = { dismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Scaffold(
                topBar = { PaperTopBar(title = "导出图片", onBack = { dismiss() }) },
                snackbarHost = { SnackbarHost(snackbarHost) },
                bottomBar = {
                    if (state is BatchExportViewModel.State.Ready) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedButton(
                                onClick = { save() },
                                enabled = !writing,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.weight(1f)
                            ) { Text("保存到文件夹") }
                            Button(
                                onClick = { share() },
                                enabled = !writing,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.weight(1f)
                            ) { Text("分享") }
                        }
                    }
                }
            ) { padding ->
                Box(Modifier.padding(padding).fillMaxSize()) {
                    when (val current = state) {
                        is BatchExportViewModel.State.Working -> WorkingContent(current)
                        is BatchExportViewModel.State.Ready -> ReadyContent(current)
                        is BatchExportViewModel.State.Error -> ErrorContent(current, vm::retry)
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkingContent(state: BatchExportViewModel.State.Working) {
    val progress = BatchExportViewModel.progressFraction(
        done = state.done,
        page = state.page,
        pageTotal = state.pageTotal,
        total = state.total
    )
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(20.dp))
        Text(
            "正在生成 ${(state.done + 1).coerceAtMost(state.total)} / ${state.total}",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(6.dp))
        Text(
            state.title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (state.pageTotal > 0) {
            Spacer(Modifier.height(4.dp))
            Text(
                "第 ${state.page} / ${state.pageTotal} 页",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ReadyContent(state: BatchExportViewModel.State.Ready) {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text(
            "已生成 ${state.files.size} 张图片",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "共 ${state.noteCount} 篇笔记",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (state.failedNotes > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                "${state.failedNotes} 篇生成失败，已跳过",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (state.skippedImages > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                "有 ${state.skippedImages} 张图片无法读取，已跳过",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "普通笔记为一篇一张长图；内容过长的笔记已自动分页。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ErrorContent(
    state: BatchExportViewModel.State.Error,
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            state.message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        TextButton(onClick = onRetry) { Text("重试") }
    }
}
