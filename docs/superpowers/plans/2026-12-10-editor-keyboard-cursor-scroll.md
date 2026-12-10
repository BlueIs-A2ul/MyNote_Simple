# 编辑页键盘光标自动露出实现计划

## 步骤

1. 新增 `EditorCursorScroll.kt`：`cursorRevealTarget(...)` 计算目标滚动位置，含 margin 上限与边界夹取。
2. 新增 `EditorCursorScrollTest`：覆盖下方/上方露出、边界夹取、视口为 0、极短视口。
3. `NoteEditScreen` 正文改为 `BoxWithConstraints + verticalScroll + heightIn(min = 视口高)`，`BasicTextField` 上报 `onTextLayout`。
4. 正文聚焦时，视口/光标/最大滚动量变化触发滚动；键盘弹出导致视口缩小时自动补滚。
5. 跑全量单测、lint，合入 master。

## 修订记录

- 2026-12-10：实现并验证；全量单测 436 → 441。
