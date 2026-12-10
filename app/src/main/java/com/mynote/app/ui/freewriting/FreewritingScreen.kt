package com.mynote.app.ui.freewriting

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mynote.app.ui.components.HairlineDivider
import kotlin.math.max

/**
 * 全屏自由写作页：只显示计时、隐藏内容的噪声预览和当前行输入。
 *
 * [fullText] 是真实正文（隐藏前缀 + 可见行），[committedLength] 是隐藏边界。
 * 输入区只持有可见行；每次输入把新全文回写给编辑页，因此保存/草稿/旋转都复用现有路径。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FreewritingScreen(
    fullText: String,
    committedLength: Int,
    remainingMs: Long,
    durationMs: Long,
    sessionChars: Int,
    seed: Long,
    snackbarHostState: SnackbarHostState,
    onEdit: (fullText: String, committedLength: Int) -> Unit,
    onEndRequest: () -> Unit
) {
    val safeCommitted = committedLength.coerceIn(0, fullText.length)
    var currentFull by remember { mutableStateOf(fullText) }
    var currentCommitted by remember { mutableStateOf(safeCommitted) }
    var visibleValue by remember {
        val visible = fullText.substring(safeCommitted)
        mutableStateOf(TextFieldValue(visible, TextRange(visible.length)))
    }
    // 本页输入产生的更新不回灌，避免打断 IME 组合；只有外部正文变化才同步
    var lastSentFull by remember { mutableStateOf(fullText) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(fullText, safeCommitted) {
        if (fullText != lastSentFull || safeCommitted != currentCommitted) {
            currentFull = fullText
            currentCommitted = safeCommitted
            val visible = fullText.substring(safeCommitted)
            visibleValue = TextFieldValue(visible, TextRange(visible.length))
            lastSentFull = fullText
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboard?.show()
    }

    val hiddenLength = currentCommitted.coerceIn(0, currentFull.length)
    val previewSource = if (hiddenLength > 0) {
        currentFull.substring(max(0, hiddenLength - FreewritingRules.PREVIEW_CHARS), hiddenLength)
    } else {
        ""
    }
    val maskedPreview = remember(previewSource, seed) {
        FreewritingRules.maskPreview(previewSource, seed)
    }
    val progress = if (durationMs <= 0L) 0f else {
        (1f - remainingMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
    // 键盘可见时折叠噪声预览与说明，把高度让给当前行输入
    val imeVisible = WindowInsets.isImeVisible

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "自由写作",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    FreewritingRules.formatRemaining(remainingMs),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                TextButton(onClick = onEndRequest) { Text("结束") }
            }
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "已隐藏 $hiddenLength 字 · 本次已写 $sessionChars 字",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!imeVisible) {
                Spacer(Modifier.height(8.dp))
                if (maskedPreview.isNotEmpty()) {
                    Text(
                        maskedPreview,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        "还没有已写内容，从这一行开始。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(10.dp))
                HairlineDivider()
                Spacer(Modifier.height(8.dp))
                Text(
                    "已隐藏的内容不可修改；当前这一行可以自由编辑（最多 ${FreewritingRules.MAX_VISIBLE_CHARS} 字），换行或超出后会滚入上方。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
            } else {
                Spacer(Modifier.height(8.dp))
                HairlineDivider()
                Spacer(Modifier.height(4.dp))
            }
            BasicTextField(
                value = visibleValue,
                onValueChange = { newValue ->
                    val composing = newValue.composition != null
                    val oldFull = currentFull
                    val oldCommitted = currentCommitted
                    val edit = FreewritingRules.applyVisibleEdit(
                        fullText = currentFull,
                        committedLength = currentCommitted,
                        visible = newValue.text,
                        composing = composing
                    )
                    visibleValue = newValue.copy(
                        text = edit.visibleText,
                        selection = FreewritingRules.mapSelectionAfterRebalance(
                            editedText = newValue.text,
                            visibleText = edit.visibleText,
                            selection = newValue.selection
                        ),
                        composition = if (composing) newValue.composition else null
                    )
                    // 只移动光标时不回写父级，避免每次点选都触发整页重组
                    if (edit.fullText != oldFull || edit.committedLength != oldCommitted) {
                        currentFull = edit.fullText
                        currentCommitted = edit.committedLength
                        lastSentFull = edit.fullText
                        onEdit(edit.fullText, edit.committedLength)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .focusRequester(focusRequester),
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onBackground
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { innerTextField ->
                    if (visibleValue.text.isEmpty()) {
                        Text(
                            "继续写…",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    innerTextField()
                }
            )
        }
    }
}
