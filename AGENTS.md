# AGENTS.md

MyNote 安卓备忘录（原生 Android，单模块 `:app`）。本文件只记录容易踩坑、从代码里不易看出的约定。

## 项目与约束

- 技术栈：Kotlin + Jetpack Compose (Material 3) + MVVM/UDF；Room(KSP) + Coil 2 + kotlinx.serialization + Navigation Compose；手写 DI（`di/AppContainer.kt`，无 Hilt）。minSdk 24 / target 34 / JDK 17；依赖统一加在 `gradle/libs.versions.toml`。AI 助手为应用首个联网功能（`INTERNET` 普通权限），其余仍保持零敏感权限与零新增三方依赖。
- 硬约束（设计文档反复强调）：内存占用小、**零新增第三方依赖**、零敏感存储权限（只用 SAF / Photo Picker / FileProvider）。
- 远程 `origin` = GitHub `BlueIs-A2ul/MyNote_Simple`；历史在 `master` 线性推进；不要主动 push（仅用户明确要求时执行）。提交信息用中文 + `feat|fix|docs|chore|refactor:` 前缀（与现有历史一致）。
- 版本规则：`versionName` 语义化 `major.minor.patch`；`versionCode = major*10000 + minor*100 + patch`（定义在 `app/build.gradle.kts` 顶部）；release 产物名 `MyNote-<versionName>-release.apk`；设置页底部显示版本号。发 release 前先递增 minor（功能）/ patch（修复），并同步 README 的版本行。
- Release 发布流程：`assembleRelease` 后创建注解 tag `v<versionName>` 并推送，再用 `gh release create v<versionName> --title "MyNote v<versionName>" --notes-file <说明> app/build/outputs/apk/release/MyNote-<versionName>-release.apk`；说明沿用累积式 changelog（自上一个 tag 起逐版本列要点）+ 末尾附 APK 的 SHA-256（格式参照 v1.4.0 / v1.5.0）。

## 开发隔离约定（worktree）

- **每个开发会话（功能/修复）必须在独立 worktree 中进行**：主工作树只做「合入 master、release 构建发布、push」等收尾操作，勿在主树直接开发；多会话并发时互不污染（同一分支/暂存区冲突均不会发生）。
- 会话开始先检测隔离状态：`git rev-parse --git-dir` 与 `--git-common-dir` 不同即已在 worktree（`git worktree list` 可查全部）；若在主树，到仓库根创建：`git worktree add .worktrees/<分支名> -b <分支名>`（`.worktrees/` 已在 `.gitignore`，勿提交其内容）。
- 分支命名 `英文任务名-序号/日期`（如 `ai-provider-0915`）；master 只留在主树（git 不允许两个 worktree 同时检出同一分支）；功能分支只在本地用，不推送远程。
- 收尾（主树）：`git merge --ff-only <分支>`（需要时先在该分支 worktree 里 `git rebase master`）保持 master 线性、无合并提交 → `git worktree remove .worktrees/<分支>` + `git branch -d <分支>`。
- release 构建/发布必须在主树做（既定策略，非构建限制）：worktree 里可以复制签名文件跑 debug/单测，但 release 的构建与发布统一在主树进行；各 worktree 的 `app/build` 相互独立，首次构建偏慢属正常。

## 命令（Windows PowerShell，统一 `.\gradlew`）

| 目的 | 命令 |
|---|---|
| debug APK | `.\gradlew :app:assembleDebug` |
| 全部单测（当前 761 个） | `.\gradlew :app:testDebugUnitTest` |
| 单个测试类 | `.\gradlew :app:testDebugUnitTest --tests "com.mynote.app.data.db.NoteDaoTest"` |
| release（R8 + 资源压缩 + 签名） | `.\gradlew :app:assembleRelease` |

产物在 `app/build/outputs/apk/{debug,release}/`。构建/换机前先读 `docs/build-guide.md`（已记录的三个构建坑与根因）。

## 构建环境坑（勿"整理"）

- `settings.gradle.kts` 里阿里云镜像**刻意置前** + `RepositoriesMode.PREFER_SETTINGS`：本机全局 init 脚本会向 project 注入仓库（`FAIL_ON_PROJECT_REPOS` 会冲突），且 dl.google.com TLS 不稳定，镜像置前保证解析不中断。
- 没有 `local.properties`，依赖环境变量 `ANDROID_HOME`。
- 根目录 `keystore.properties`（`storeFile` 相对 `app/` 解析，实际文件是 `app/mynote-release.keystore`；两者均已 gitignore）。`app/build.gradle.kts` 在配置阶段**无条件**创建 release signingConfig，因此任一任务在工作树缺这两个文件时都会配置失败（不止 release）；新 worktree 开发前先从未跟踪的主树把两个文件复制过去（`keystore.properties` → 仓库根，`app/mynote-release.keystore` → `app/`），勿提交。
- 本机直连 `github.com:443` TLS 会被重置（`SSL_ERROR_SYSCALL`）：push / `ls-remote` 需走本机代理，单命令加 `-c http.proxy=http://127.0.0.1:7897 -c https.proxy=http://127.0.0.1:7897`（gh 则设置进程环境变量 `HTTPS_PROXY`/`HTTP_PROXY`）；勿在全局 git 配置里固化代理。
- `app/build.gradle.kts` 单测 JVM 参数 `--add-opens=java.base/java.io=ALL-UNNAMED` 是 Robolectric + JDK 17 关闭文件流所必需，勿删。

## 测试约定

- Robolectric + `@Config(sdk = [34])`；涉及文字测量/位图渲染的测试必须加 `@GraphicsMode(GraphicsMode.Mode.NATIVE)`（LEGACY 图形下文本 layout 是桩实现，分页/长图断言会失真）。
- ViewModel 测试：`Dispatchers.setMain(StandardTestDispatcher())` + `runTest(dispatcher)`；等待真实 `Dispatchers.Default/IO` 的异步结果用 `Flow.first {}` 或 `CompletableDeferred`（参考 `NoteExportViewModelTest`）。
- 首次运行单测会下载 Robolectric android-all jar（约 100–200MB，一次性）。

## 数据与代码惯例

- 笔记正文为纯文本，图片以 `![](img/<name>)` 标记内嵌：解析/生成必须走 `util/NoteContentParser.kt`，不要手写正则。图片文件在 `filesDir/notes_images/`、不存库；删除笔记时由 `ImageStore.collectGarbage` 回收孤儿文件。
- Room `version = 6`、`exportSchema = true`（schema 提交在 `app/schemas/`）；已有手写 `MIGRATION_1_2`（历史表）、`MIGRATION_2_3`（AI 会话/消息表）、`MIGRATION_3_4`（软删除 `deletedAt` 列）、`MIGRATION_4_5`（notes 索引）与 `MIGRATION_5_6`（`noteDate` 列 + 索引）。修改 Entity 需升版本并自行补迁移与迁移测试（迁移测试的 `addMigrations` 列表必须含直到最新版本的全部迁移，v1 库手工建库模式见 `AppDatabaseMigrationTest`）。
- 日期与日历：`NoteEntity.noteDate` 存「所选日期的本地零点毫秒」（null = 未标记、不进日历）；M3 DatePicker 的 `selectedDateMillis` 是 **UTC 零点**，必须走 `util/CalendarDates.kt` 互转（`pickerMillisToLocalDay` / `localDayToPickerMillis`），否则 UTC+8 会偏移一天；历史快照不含日期，`restoreRevision` 恢复旧版时保留当前日期；日历页只读（入口在主页溢出菜单，`ui/calendar/`，月网格 + 当日笔记列表，切月选中日回到该月 1 号）。
- 笔记历史：每次保存写一条 `note_revisions` 快照（无变化不写；每篇上限 50 条，超出自动裁最旧，`NoteRevisionDao.MAX_PER_NOTE/WARN_AT`）；保存事务在 `NoteRepository.saveNote`，图片 GC 的引用集 = 当前正文 ∪ 含图片标记的历史快照（`getContentsWithImageMarkup`），勿只统计正文。
- 编辑页草稿兜底：退后台走 `LifecycleEventEffect(ON_STOP)` 静默保存——`NoteRepository.updateDraft` 只更新数据行、不写历史、不跑图片 GC；新笔记标题/正文非空才静默入库并记 `draftId`（之后保存/再静默保存按该 id 更新，勿重复插入）；空白新笔记禁用「保存」。新建笔记仅标题/正文非空才算有未保存变更。
- 图片导出：`data/export/`（自绘渲染 + 流式缓存导出）+ `ui/export/`（全屏预览 Dialog）。产物为纯白 PNG、无任何品牌元素；渲染用 `NoteImageRenderer.renderPages` 逐页回调，调用方写盘后立即 `recycle()`，峰值内存 ≈ 一页——不要改回"先收集全部页位图"的写法。FileProvider authority 为 `com.mynote.app.fileprovider`，`res/xml/file_paths.xml` 只暴露 `cacheDir/exports`。
- 主页多选批量导出复用同一管线：`BatchExportViewModel` 逐篇串行，普通笔记 `SINGLE`，单篇导出高度 >12000px 自动 `PAGED`；文件名 `NN-标题-yyyyMMdd`（分页再加 `-N`），不要改成合并成一张总长图。
- 自由写作：编辑页 overflow → 时长选择；`FreewritingRules` 把已写内容留成噪声、输入区只保留当前行（最多 80 字）并拒绝删除；真实正文始终在 `content` 里，禁止改成真实打乱/替换。
- 导出图片固定纯白，不跟随深色模式/主题色；界面主题在 `ui/theme/`（8 档色板 + 动态取色），设置持久化在 `data/settings/ThemeSettingsStore`。
- 新功能先写设计 `docs/superpowers/specs/YYYY-MM-DD-*-design.md`、计划 `docs/superpowers/plans/`（计划末尾记「修订记录」），再动代码；文档、注释、提交均为中文。
- AI 助手（多服务商）：`data/ai/AiProvider.kt` 是唯一扩展点——枚举预设（DeepSeek / 硅基流动 / 自定义 OpenAI 兼容）连同地址、思考参数样式 `ThinkingStyle`（`thinking` 对象 / `enable_thinking` 布尔 / 无）、余额样式 `BalanceStyle`（DeepSeek `/user/balance` / 硅基流动 `/user/info` / 无）、`/models` 过滤查询串、默认模型、Key 提示文案都在这里；**新增服务商 = 加一条枚举 + 必要时补样式分支**，存储命名空间、会话身份、设置页 UI、错误映射自动生效。`AiApiClient.kt`（原 DeepSeekApiClient）用 `HttpURLConnection` 手写 SSE（零新增依赖），请求体按端点样式 `buildJsonObject` 组装，手写 SSE 解析在 `AiSseParser`；`AiApiSession` 实现 `AiSession` 事件流（serviceId/displayName 来自端点，隐私确认按 serviceId 隔离）；`AiApiMessageBuilder` 组装历史（每次全量回传，笔记正文只进首条用户消息）。Key 走 `KeystoreApiKeyCipher`（AndroidKeyStore AES/GCM）存 SharedPreferences，**按服务商 serviceId 命名空间隔离**（DeepSeek 沿用历史 key 名 `api_key_encrypted` 等，老用户无感升级）；会话与消息存 `ai_sessions` / `ai_messages`（`remoteChatId` 为历史列不再写入）。测试用 Fake `AiSession` / 假 `HttpStreamTransport` 替换网络层（Robolectric 不支持 AndroidKeyStore，用假 `ApiKeyCipher`）；DeepSeek 模型常量集中在 `DeepSeekModels`（deepseek-flash / deepseek-v4-pro）。
