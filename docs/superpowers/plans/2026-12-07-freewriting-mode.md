# 自由写作模式 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在笔记详细页右上角菜单提供「自由写作」：选择 5/10/20/自定义时长，进入全屏计时模式；已写内容只显示噪声预览，输入区只保留当前行（最多 80 字），锁死编辑只能向前追加；结束/到点后完整恢复正文。

**Architecture:** 纯逻辑集中在 `FreewritingRules`（窗口计算、追加校验、噪声、计时）；`FreewritingScreen` 只承载可见行输入与噪声预览；`NoteEditScreen` 持有真实正文 `content`，每次输入把“隐藏前缀 + 可见行”写回，因此保存、草稿、旋转、图片 GC 全部复用现有路径。

**Tech Stack:** Kotlin + Jetpack Compose Material 3，零新增依赖；测试为 JUnit4 + Robolectric（纯规则不需要图形）。

**Spec:** `docs/superpowers/specs/2026-12-07-freewriting-mode-design.md`

## Global Constraints

- 零新增第三方依赖、零新增权限；不改 Room 结构。
- 混淆只在显示层；真实正文 `content` 不得被噪声替换或打乱。
- 自由写作输入只能追加：删除、选中替换、回看均拒绝；IME 组合输入例外。
- 可见窗口：当前行（最后一个换行之后），且最多 80 字；旧边界只前进不后退。
- 计时基于 `SystemClock.elapsedRealtime()`；退后台继续，回前台超时自动结束。
- 注释、文档、提交信息用中文；提交前缀 `feat:`。

## Review Focus

- 输入过长/按回车时，窗口推进后不能吞字或重复字。
- 退格/全选替换不能破坏原文；IME 组合不能误伤。
- 旋转后计时、窗口、正文一致；退后台超时能自动结束。
- 超长正文不能每帧复制全文；预览只取末尾 240 字。
- 结束/到点后正文完整、光标在末尾、撤销栈不包含自由写作内容。

---

### Task 1: FreewritingRules

**Files:**
- Create: `app/src/main/java/com/mynote/app/ui/freewriting/FreewritingRules.kt`
- Test: `app/src/test/java/com/mynote/app/ui/freewriting/FreewritingRulesTest.kt`

**Interfaces:**
- Produces:
  - `const val MAX_VISIBLE_CHARS = 80`
  - `const val PREVIEW_CHARS = 240`
  - `const val MIN_CUSTOM_MINUTES = 1`
  - `const val MAX_CUSTOM_MINUTES = 120`
  - `fun isValidMinutes(minutes: Int): Boolean`
  - `fun committedLengthAfter(fullText: String, currentCommitted: Int, composing: Boolean = false): Int`
  - `fun allowEdit(old: TextFieldValue, new: TextFieldValue): Boolean`
  - `fun maskPreview(hidden: String, seed: Long, maxChars: Int = PREVIEW_CHARS): String`
  - `fun remainingMs(durationMs: Long, elapsedMs: Long): Long`
  - `fun formatRemaining(remainingMs: Long): String`

- [ ] **Step 1: 写失败测试**

`FreewritingRulesTest` 覆盖：

```kotlin
@Test fun committedLengthKeepsCurrentLineAndCapsAtEighty() {
    assertEquals(0, FreewritingRules.committedLengthAfter("abc", 0))
    assertEquals(4, FreewritingRules.committedLengthAfter("abc\n", 0))
    assertEquals(20, FreewritingRules.committedLengthAfter("a".repeat(100), 0))
    assertEquals(50, FreewritingRules.committedLengthAfter("a".repeat(100), 50))
    assertEquals(100, FreewritingRules.committedLengthAfter("abc", 100))
    assertEquals(3, FreewritingRules.committedLengthAfter("abcdef", 3, composing = true))
}

@Test fun allowEditOnlyAllowsAppendAndComposition() {
    assertTrue(FreewritingRules.allowEdit(TextFieldValue("abc"), TextFieldValue("abcd")))
    assertTrue(FreewritingRules.allowEdit(TextFieldValue("abc"), TextFieldValue("abc", selection = TextRange(1))))
    assertFalse(FreewritingRules.allowEdit(TextFieldValue("abcd"), TextFieldValue("abc")))
    assertFalse(FreewritingRules.allowEdit(TextFieldValue("abcd"), TextFieldValue("x")))
    assertTrue(
        FreewritingRules.allowEdit(
            TextFieldValue("ni", composition = TextRange(0, 2)),
            TextFieldValue("你好")
        )
    )
    assertFalse(
        FreewritingRules.allowEdit(
            TextFieldValue("abni", composition = TextRange(2, 4)),
            TextFieldValue("你好")
        )
    )
}

@Test fun maskPreviewHidesCharactersAndKeepsNewlines() {
    val hidden = "第一行\n第二行"
    val masked = FreewritingRules.maskPreview(hidden, seed = 7L)
    assertEquals(hidden.length, masked.length)
    assertEquals('\n', masked[3])
    assertTrue(masked.filter { it != '\n' }.none { it in hidden })
    assertEquals(masked, FreewritingRules.maskPreview(hidden, seed = 7L))
    assertTrue(FreewritingRules.maskPreview("x".repeat(1000), 7L).length <= 240)
}

@Test fun remainingAndFormat() {
    assertEquals(0L, FreewritingRules.remainingMs(1000L, 1500L))
    assertEquals(600L, FreewritingRules.remainingMs(1000L, 400L))
    assertEquals("05:00", FreewritingRules.formatRemaining(300_000L))
    assertEquals("01:01", FreewritingRules.formatRemaining(61_000L))
    assertEquals("00:00", FreewritingRules.formatRemaining(-5L))
}

@Test fun durationValidation() {
    assertFalse(FreewritingRules.isValidMinutes(0))
    assertTrue(FreewritingRules.isValidMinutes(1))
    assertTrue(FreewritingRules.isValidMinutes(120))
    assertFalse(FreewritingRules.isValidMinutes(121))
}
```

- [ ] **Step 2: 运行确认失败**

Run: `./gradlew :app:testDebugUnitTest --tests "com.mynote.app.ui.freewriting.FreewritingRulesTest"`
Expected: 编译失败，`FreewritingRules` 未定义。

- [ ] **Step 3: 实现**

- `committedLengthAfter`：`composing` 为 true 原样返回；否则 `maxOf(currentCommitted, lastIndexOf('\n') + 1, fullText.length - 80)`，再 `coerceIn(0, fullText.length)`。
- `allowEdit`：文本相同 → true；新文本以旧文本开头 → true；旧 `composition` 非空时，要求新文本保留组合区前后的前缀/后缀 → true；其余 false。
- `maskPreview`：只取末尾 `maxChars`，逐字符用固定字形表 + 种子映射，`\n` 原样保留。
- 计时/格式/时长校验按测试。

- [ ] **Step 4: 运行确认通过**

Run: `./gradlew :app:testDebugUnitTest --tests "com.mynote.app.ui.freewriting.FreewritingRulesTest"`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/mynote/app/ui/freewriting/FreewritingRules.kt app/src/test/java/com/mynote/app/ui/freewriting/FreewritingRulesTest.kt
git commit -m "feat: 自由写作窗口与追加校验规则"
```

---

### Task 2: FreewritingScreen + 时长选择

**Files:**
- Create: `app/src/main/java/com/mynote/app/ui/freewriting/FreewritingScreen.kt`
- Create: `app/src/main/java/com/mynote/app/ui/freewriting/FreewritingDurationDialog.kt`

**Interfaces:**
- Consumes: `FreewritingRules`。
- Produces:
  - `@Composable fun FreewritingScreen(fullText: String, committedLength: Int, remainingMs: Long, durationMs: Long, sessionChars: Int, seed: Long, snackbarHostState: SnackbarHostState, onEdit: (fullText: String, committedLength: Int) -> Unit, onEndRequest: () -> Unit)`
  - `@Composable fun FreewritingDurationDialog(onDismiss: () -> Unit, onStart: (minutes: Int) -> Unit)`

- [ ] **Step 1: FreewritingScreen**

- 全屏 `Scaffold`（背景跟随主题，SnackbarHost 用传入的 state）。
- 顶部 Row：`"自由写作"`、`formatRemaining(remainingMs)`、`TextButton("结束")`。
- `LinearProgressIndicator(progress = { 已过比例 })`。
- `"已隐藏 N 字 · 本次已写 M 字"`。
- 噪声预览：`fullText.substring(max(0, committedLength - 240), committedLength)` → `FreewritingRules.maskPreview`，`maxLines = 4`、`overflow = Ellipsis`、低透明度。
- 提示：`"只保留当前行（最多 80 字）；结束前只能向前写，不能删除或回看"`。
- 输入区：`BasicTextField` 只持有可见文本 `fullText.substring(committedLength)`；本地 `TextFieldValue` 保持 IME 组合态。
  - `onValueChange` 先 `allowEdit`，拒绝则 return；
  - 新全文 = 前缀 + 新可见文本；
  - `composing` 时窗口不推进，保留组合区；否则 `committedLengthAfter` 推进；
  - 更新本地值为新的可见后缀（光标在末尾），回调 `onEdit(newFull, newCommitted)`。
- `LaunchedEffect` 请求焦点并弹出软键盘；`LaunchedEffect(fullText, committedLength)` 只在外部全文变化（非本输入回调）时同步本地值。
- `Modifier.imePadding()`；不使用 `VisualTransformation`。

- [ ] **Step 2: FreewritingDurationDialog**

- `PaperAlertDialog(title = "自由写作")`，正文说明规则。
- 三个快捷按钮 5 / 10 / 20 分钟，点击立即 `onStart`。
- `OutlinedTextField` 自定义分钟（数字键盘，1–120），非法时禁用「开始」并显示提示。
- 取消按钮；不自动开始。

- [ ] **Step 3: 编译**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 4: 提交**

```bash
git add app/src/main/java/com/mynote/app/ui/freewriting/FreewritingScreen.kt app/src/main/java/com/mynote/app/ui/freewriting/FreewritingDurationDialog.kt
git commit -m "feat: 自由写作全屏页与时长选择"
```

---

### Task 3: 接入 NoteEditScreen

**Files:**
- Modify: `app/src/main/java/com/mynote/app/ui/notes/NoteEditScreen.kt`

- [ ] **Step 1: 状态与计时**

新增 saveable 状态：

```kotlin
var freewritingActive by rememberSaveable(noteId) { mutableStateOf(false) }
var freewritingDurationMs by rememberSaveable(noteId) { mutableLongStateOf(0L) }
var freewritingStartElapsed by rememberSaveable(noteId) { mutableLongStateOf(0L) }
var freewritingCommittedLength by rememberSaveable(noteId) { mutableIntStateOf(0) }
var freewritingBaseLength by rememberSaveable(noteId) { mutableIntStateOf(0) }
var freewritingRemainingMs by remember { mutableLongStateOf(0L) }
var showFreewritingDurationDialog by rememberSaveable { mutableStateOf(false) }
var showEndFreewritingDialog by rememberSaveable { mutableStateOf(false) }
```

- `startFreewriting(minutes)`：关闭选择框、`previewMode = false`、光标到末尾、记录 base/committed/duration/start、`undoController.reset()`。
- `endFreewriting(timeUp)`：停止模式、光标到末尾、清零窗口、`undoController.reset()`；`timeUp` 时 snackbar「时间到，已恢复显示」。
- `LaunchedEffect(freewritingActive, startElapsed, durationMs)` 每 250ms 用 `elapsedRealtime` 计算剩余；到 0 调 `endFreewriting(true)`。
- `LifecycleEventEffect(ON_RESUME)` 重新计算剩余，超时则结束。
- `DisposableEffect(freewritingActive)` 设置 `view.keepScreenOn`。

- [ ] **Step 2: 分支与输入回写**

- 在正常 `Scaffold` 之前加：
  ```kotlin
  if (freewritingActive) {
      FreewritingScreen(...)
      if (showEndFreewritingDialog) { 结束确认 PaperAlertDialog }
      return
  }
  ```
- `onEdit` 回写：`content = content.copy(text = newFull, selection = TextRange(newFull.length)); freewritingCommittedLength = newCommitted`。
- `sessionChars = content.text.length - freewritingBaseLength`。
- 退出后用 `LaunchedEffect(freewritingActive)` 把焦点还给正文输入框（用 `wasFreewriting` 防首次进入抢焦点）。

- [ ] **Step 3: 入口与返回**

- overflow 菜单新增 `DropdownMenuItem("自由写作")`（`loaded && !isSaving`），点击打开时长选择。
- `BackHandler` 改为：自由写作中 → 结束确认；否则原有未保存逻辑。
- 时长选择框、结束确认框放在正常对话框区域；自由写作中提前 `return`，不会显示其他编辑弹层。
- 结束时正文已是最新（每次输入已写回 `content`），无需合并/保存。

- [ ] **Step 4: 验证**

Run: `./gradlew :app:assembleDebug`
Expected: BUILD SUCCESSFUL。

Run: `./gradlew :app:testDebugUnitTest`
Expected: BUILD SUCCESSFUL，755 + 新增用例全绿。

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/com/mynote/app/ui/notes/NoteEditScreen.kt
git commit -m "feat: 笔记页接入自由写作模式"
```

---

### Task 4: 文档、版本与 2.0.0 Release

**Files:**
- Modify: `app/build.gradle.kts`, `README.md`, `AGENTS.md`, `docs/backlog.md`, `docs/superpowers/specs/2026-12-07-freewriting-mode-design.md`

- [ ] **Step 1: 版本与文档**

- `versionName = "2.0.0"`、`versionCode = 20000`。
- README 功能列表增加自由写作；版本行改 2.0.0；单测数同步。
- AGENTS 单测数同步。
- 设计文档状态改「已实现」；计划补「修订记录」。
- 写 release notes（累积 changelog：自 v1.15.0 起，含 v1.16? 实际当前 master 只有自由写作；列出自由写作 + 批量导出若已发布？按 tag v1.15.0 之后的提交：批量导出图片 + 自由写作）。

- [ ] **Step 2: 全量验证**

Run: `./gradlew :app:testDebugUnitTest`
Expected: 全绿。

Run: `./gradlew :app:lintDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 3: 合并与 release 构建（主树）**

```bash
git merge --ff-only freewriting-1207
./gradlew :app:assembleRelease
```

- [ ] **Step 4: tag 与 GitHub release**

```bash
git tag -a v2.0.0 -m "MyNote v2.0.0"
git push origin master v2.0.0   # 走代理
gh release create v2.0.0 --title "MyNote v2.0.0" --notes-file <release-notes> app/build/outputs/apk/release/MyNote-2.0.0-release.apk
```

- [ ] **Step 5: 提交文档**

```bash
git add app/build.gradle.kts README.md AGENTS.md docs/backlog.md docs/superpowers/specs/2026-12-07-freewriting-mode-design.md docs/superpowers/plans/2026-12-07-freewriting-mode.md
git commit -m "docs: 自由写作 2.0.0 版本与发布说明"
```

---

## 修订记录

- 2026-12-07：初版。用户拍板：只保留当前行/最近 80 字（方案 C）；锁死编辑；不做新建弹窗，入口放笔记右上角 overflow；其余按默认。
- 2026-12-07：实现完成。把可见行编辑合并逻辑抽成 `FreewritingRules.applyVisibleEdit` 并单测（新增 6 个规则用例，755 → 761 全绿）；`assembleDebug`、`lintDebug` 通过。`NoteEditScreen` 采用提前 `return` 的全屏分支，真实正文每次输入写回 `content`，保存/草稿/旋转复用原路径。
