package com.mynote.app.ui.categories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mynote.app.data.db.CategoryEntity
import com.mynote.app.data.repository.NoteRepository
import com.mynote.app.ui.components.CategoryDot
import com.mynote.app.ui.components.EmptyState
import com.mynote.app.ui.components.HairlineDivider
import com.mynote.app.ui.components.PaperAlertDialog
import com.mynote.app.ui.components.PaperInputDialog
import com.mynote.app.ui.components.PaperTopBar
import com.mynote.app.ui.theme.NoteColors
import com.mynote.app.ui.theme.PaperPalette
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CategoriesScreen(repository: NoteRepository, onBack: () -> Unit) {
    val vm: CategoriesViewModel = viewModel(factory = CategoriesViewModel.factory(repository))
    val categoriesState by vm.categories.collectAsStateWithLifecycle()
    val noteCounts by vm.noteCounts.collectAsStateWithLifecycle()
    // 条目 92：null = 首帧加载中，避免进页面先闪「暂无分类」
    val categories = categoriesState.orEmpty()
    val snackbarHostState = remember { SnackbarHostState() }

    var showAddDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    val renameFocusRequester = remember { FocusRequester() }
    var editingCategoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editingCategoryName by rememberSaveable { mutableStateOf("") }

    fun startRename(category: CategoryEntity) {
        editingCategoryId = category.id
        editingCategoryName = category.name
    }

    fun saveRename() {
        val id = editingCategoryId ?: return
        val category = categories.firstOrNull { it.id == id }
        if (category == null) {
            editingCategoryId = null
            return
        }
        val newName = editingCategoryName.trim()
        if (newName.isBlank() || newName == category.name) {
            editingCategoryId = null
            keyboard?.hide()
            return
        }
        vm.rename(category, newName) { success ->
            if (success) {
                editingCategoryId = null
                keyboard?.hide()
            } else {
                scope.launch { snackbarHostState.showSnackbar("该分类已存在") }
            }
        }
    }

    // 进入行内编辑后把该行滚到顶部再聚焦，键盘弹出时不会盖住输入框；
    // 编辑状态放在列表项外，滚动导致 item 回收也不会丢草稿。
    LaunchedEffect(editingCategoryId, categoriesState != null) {
        if (categoriesState == null) return@LaunchedEffect
        val id = editingCategoryId ?: return@LaunchedEffect
        val index = categories.indexOfFirst { it.id == id }
        if (index < 0) {
            editingCategoryId = null
            return@LaunchedEffect
        }
        withFrameNanos { }
        listState.scrollToItem(index + 1)
        withFrameNanos { }
        runCatching { renameFocusRequester.requestFocus() }
    }

    LaunchedEffect(categoriesState) {
        if (categoriesState == null) return@LaunchedEffect
        val id = editingCategoryId ?: return@LaunchedEffect
        if (categories.none { it.id == id }) editingCategoryId = null
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            PaperTopBar(
                title = "分类管理",
                onBack = onBack,
                actions = {
                    TextButton(onClick = { showAddDialog = true }) { Text("新建") }
                }
            )
        }
    ) { padding ->
        if (categoriesState == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
            }
        } else if (categories.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.Label,
                text = "暂无分类",
                actionLabel = "新建分类",
                onAction = { showAddDialog = true },
                modifier = Modifier.padding(padding)
            )
        } else {
            LazyColumn(
                modifier = Modifier.padding(padding).fillMaxSize(),
                state = listState
            ) {
                // 可发现性提示：行内色点与名称各自可点，光看界面猜不到
                item(key = "hint") {
                    Text(
                        "点按色点可循环换色，点按名称可重命名",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
                itemsIndexed(categories, key = { _, cat -> cat.id }) { index, cat ->
                    CategoryRow(
                        cat = cat,
                        noteCount = noteCounts[cat.id] ?: 0,
                        editing = editingCategoryId == cat.id,
                        editName = editingCategoryName,
                        onEditNameChange = { editingCategoryName = it },
                        onStartEdit = { startRename(cat) },
                        onSave = { saveRename() },
                        onCancel = {
                            editingCategoryId = null
                            keyboard?.hide()
                        },
                        renameFocusRequester = renameFocusRequester,
                        onDelete = { vm.delete(cat) },
                        onCycleColor = { vm.cycleColor(cat) }
                    )
                    if (index < categories.lastIndex) HairlineDivider()
                }
            }
        }
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        // 默认选中「最少使用色」：在既有分类中出现次数最少的色板颜色
        var selectedColor by remember { mutableStateOf(vm.leastUsedColor(categories)) }
        val addFocusRequester = remember { FocusRequester() }

        fun submit() {
            if (name.isNotBlank()) vm.add(name, selectedColor) { showAddDialog = false }
        }

        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { addFocusRequester.requestFocus() }
        }

        PaperInputDialog(
            onDismissRequest = { showAddDialog = false },
            title = "新建分类",
            confirmText = "确定",
            // 条目 49：空名不可提交（以前点了没反应）
            confirmEnabled = name.isNotBlank(),
            onConfirm = { submit() },
            content = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(addFocusRequester),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() })
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "颜色",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                // 条目 99：每个色板 48dp 触达区包住 28dp 圆点，触屏与读屏都够用。
                // 用 FlowRow：对话框内容宽度有限，6 × 48dp 在窄屏上会换行而不是被裁掉。
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    NoteColors.forEachIndexed { index, color ->
                        val argb = color.toArgb()
                        val selected = argb == selectedColor
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .semantics { contentDescription = "颜色 " + (index + 1) }
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = { selectedColor = argb }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(color)
                                    .then(
                                        if (selected) {
                                            Modifier.border(
                                                2.dp,
                                                MaterialTheme.colorScheme.onSurface,
                                                CircleShape
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                            )
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun CategoryRow(
    cat: CategoryEntity,
    noteCount: Int,
    editing: Boolean,
    editName: String,
    onEditNameChange: (String) -> Unit,
    onStartEdit: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    renameFocusRequester: FocusRequester,
    onDelete: () -> Unit,
    onCycleColor: () -> Unit
) {
    var showDelete by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (editing) {
            BasicTextField(
                value = editName,
                onValueChange = onEditNameChange,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 12.dp)
                    .focusRequester(renameFocusRequester),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSave() }),
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onBackground
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { innerTextField ->
                    if (editName.isEmpty()) {
                        Text(
                            "分类名称",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    innerTextField()
                }
            )
            TextButton(onClick = onSave) { Text("保存") }
            TextButton(onClick = onCancel) { Text("取消") }
        } else {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onStartEdit() }
                    .padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 色点可点击：循环切到色板下一个颜色（独立于整行点击进入编辑）
                // 条目 99：视觉 24dp、触达区 48dp，并给读屏一句描述
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable { onCycleColor() }
                        .semantics { contentDescription = "切换「" + cat.name + "」的分类颜色" },
                    contentAlignment = Alignment.Center
                ) {
                    CategoryDot(PaperPalette.nearest(cat.color))
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    cat.name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
            IconButton(onClick = { showDelete = true }) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = "删除",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showDelete) {
        PaperAlertDialog(
            onDismissRequest = { showDelete = false },
            title = "删除分类？",
            text = {
                // 条目 49：说清影响面（分类名 + 会移到未分类的笔记数）
                Text(
                    "删除分类「" + cat.name + "」后，" +
                        (if (noteCount > 0) noteCount.toString() + " 条笔记会移到「未分类」，" else "") +
                        "笔记本身不会被删除。"
                )
            },
            confirmButton = {
                TextButton(onClick = { onDelete(); showDelete = false }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { showDelete = false }) { Text("取消") }
            }
        )
    }
}