# 自由写作可见行可编辑实现计划（2.1.0）

## 步骤

1. `FreewritingRules` 移除 append-only 的 `allowEdit`，新增可见窗口回滚后的选区映射；保留 `applyVisibleEdit` 的前缀拼接与边界只前进。
2. `FreewritingScreen` 接收任意可见行编辑，保留 `TextFieldValue.selection`，只在 80 字/换行截断时映射光标；光标移动不回写父级。
3. 更新提示文案与单元测试：删除、中间插入、选中替换、整行删空、窗口回滚、隐藏前缀不变。
4. 同步移除 AI 助手模块与 `INTERNET` 权限，Room 升 v7（删除 AI 表），版本升 2.1.0。
5. 跑全量单测、lint、release 构建，合入 master 并发布。

## 修订记录

- 2026-12-08：按用户确认「允许整行删空」实现；同时按目标移除 AI 助手模块并准备 2.1.0 发布。
