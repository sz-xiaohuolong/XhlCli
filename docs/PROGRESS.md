# XhlCLI 项目全局进度 (Progress)

## 当前任务：桌面暖色 V4 视觉重构（2026-12-19）

已按确认原型迁移导航、会话排版、模型与推理面板、待处理审批和差异审阅。只调整 React 显示和交互，不变更 Java 引擎、Electron 桥接、权限与会话存储。见[设计基准](../DESIGN.md)、[验收条件](prd/desktop-codex-ui.md)和[验证记录](engineering/desktop-mvp-verification.md)。本机应用已原地更新，桌面 42 项、Java 专项 39 项、隔离窗口 29 项检查通过；分享包未更新，付费模型未调用。

## 前次任务：Phase 21 `/learn` 主动学习（2026-12-18）

终端和桌面端已支持从近期对话提炼规则，确认后按项目或全局保存。TASK-21-01～03 已通过离线验收；TASK-21-04 已同步文档并原地更新本机桌面应用。Java 903 项通过、1 项外部服务测试跳过，桌面 36 项通过。四个独立进程验证了预览失效、选择性保存和跨项目召回范围。真实模型提炼质量和 Electron 窗口点击未覆盖。详见[验收记录](engineering/phase-21-active-learning-verification.md)。

## 前次任务：Phase 20 Reflexion 跨任务异步反思与情景记忆（2026-12-16）

已完成 TASK-20-01 至 TASK-20-05 实现（Codex `gpt-6.1-sol high` 实现 + 主助手 Code Review 修复 6 项问题并补齐回归）、全量测试与真实双进程 Fat JAR 端到端闭环验收，并建立项目验证技能 `.agents/skills/verify-xhlcli/`。需求：[PRD](prd/phase-20-verification-repair.md)（`FROZEN`）；设计：[Spec](specs/2026-12-16-phase-20-verification-repair-design.md)（`APPROVED`）；计划：[Plan](plans/2026-12-16-phase-20-verification-repair.md)；验收证据：[验收报告](engineering/phase-20-verification-repair-verification.md)。真实付费模型反思质量与真机 Electron 图形窗口点击未覆盖。

## 前次任务：Agent 四维自动化评估流水线（2026-12-10）

范围：[需求](prd/agent-evaluation-pipeline.md)；方案：[设计](specs/2026-12-10-agent-evaluation-pipeline-design.md)；任务：[计划](plans/2026-12-10-agent-evaluation-pipeline.md)；实际证据：[验收](engineering/agent-evaluation-pipeline-verification.md)。已交付四维报告、独立评审与校准、证据留存、预算停止和基线对比；保留旧命令。真实 `deepseek-flash` 首轮六次记录完整保留，发现读取工具不暴露末尾 LF 后修正恢复题，升级 `engineering-8.v2`，受影响场景真实补测 2/2。真实 Team 新流水线和模型评分的人工作业准确率未覆盖，不合并不同题集版本的成功率。打包回执与远程引用核对见本次验收指向的 `.evidence/agent-evaluation-pipeline/`。

报告可读性修正：补充明确的四维总览和逐次四维矩阵，说明 `--repeats` 是测试题的独立重做次数。已有真实结果仅重新排版，原始 JSON 与历史报告保留；日常会话历史记录评估尚未实现。新增矩阵 CLI 回归与本次打包、同步结果见同一验收记录。

## 前次任务：Agent 执行轨迹与 `/trace` 可观测性（2026-12-08）

已完成本地优先的 Agent 执行轨迹子系统（`com.xhlcli.trace`）、引擎全链路采集（`ReactAgent`、`PlanExecuteAgent`、`TeamOrchestrator`、`DefaultToolExecutor`、`AuditLog`）、CLI `/trace` 四级渐进钻取命令族、桌面端私有 RPC（`traces.list/get/step/export`）与 React 轨迹检查面板（`desktop/src/trace-panel.jsx`）。需求：[PRD](prd/agent-trace-observability.md)（`FROZEN`）；方案：[Spec](specs/2026-12-08-agent-trace-observability-design.md)（`IMPLEMENTED`）；计划：[Plan](plans/2026-12-08-agent-trace-observability.md)（`COMPLETED`）；验收与人工步骤：[验收说明](engineering/agent-trace-observability-verification.md)。

验证事实：Trace 专项 25 项（0 失败/0 错误）、全量 `./mvnw -q test` 832 项（0 失败/0 错误，仅既有 `HeadroomLiveTest` 1 项跳过）、`./mvnw -q package -DskipTests` 与 `cd desktop && npm test && npm run build`（31 项全通过）均已通过；独立 `codex exec review --uncommitted` 捕获的 1 项 P1（嵌套 JSON 脱敏绕过）与 3 项 P2（超时状态覆盖、并行子 Agent `nextReaction` 隔离、超 100 条消息尾部保留）均已修复并补齐回归测试。真实收费模型与真机 Electron GUI 交互待人工验收。

## 前次任务：混合分层上下文压缩（2026-12-02）

已完成 P0/P1/P2 混合分层上下文压缩改造，已通过 PR #1 合入 `main`。范围涵盖 `TokenBudget` EMA 校准与统一预算口径、`ContextCompactionPolicy` / `ContextCompactionReport`、`ConversationTurnGrouper` 原子迭代组切分、`ToolObservationFolder`（零 LLM 语义失效优先折叠 + 入口脱敏原子归档）、`ToolResultBudget` 截断前归档、`ConversationHistoryCompactor` 分批滚动摘要与流式不完整/失败回滚、`ReactAgent` 统一主路径与历史图片剥离、`ChatLoop` `/compact` 与 `/context` 修复、`BackgroundTaskRunner` 补齐以及 `DesktopService` 跨轮校准持久化。需求：[PRD](prd/hybrid-context-compaction.md)（`FROZEN`）；方案：[Spec](specs/2026-12-02-hybrid-context-compaction-design.md)（`IMPLEMENTED`）；计划：[Plan](plans/2026-12-02-hybrid-context-compaction.md)（`COMPLETED`）；验收与人工步骤：[验收记录](engineering/hybrid-context-compaction-verification.md)。

验证事实：在最终代码上运行全量 `./mvnw -q test` 807 项（0 失败、0 错误，1 项既有 `HeadroomLiveTest` 因缺少外部服务环境变量跳过）；`./mvnw -q package -DskipTests` 构建 `target/xhlcli-1.0.1.jar` 成功；独立 `codex exec review` 捕获的 3 项 P1 与 5 项 P2 问题经 1 轮修复与新增回归测试全部关闭。真实收费模型多轮对照、外部 Headroom 实服务及真机 Electron GUI 尚未覆盖。

## 前次任务：多 Agent 最小化评估与三组同模型对照（2026-11-30）

已完成 `TeamRunMetrics`、`SubAgent` / `TeamOrchestrator` 分角色 Token 与耗时汇总、可配置 `workerPoolSize` 及 `com.xhlcli.team.eval` + `scripts/team_minimal_eval.py` 6 题三组同模型对照评测框架（`REACT_SINGLE` / `TEAM_SERIAL_1W` / `TEAM_PARALLEL_2W`）。需求：[PRD](prd/multi-agent-minimal-evaluation.md)（`FROZEN`）；方案：[Spec](specs/2026-11-30-multi-agent-minimal-evaluation-design.md)（`IMPLEMENTED`）；计划：[Plan](plans/2026-11-30-multi-agent-minimal-evaluation.md)（`COMPLETED`）；实测与人工验收步骤：[验收报告](engineering/multi-agent-minimal-evaluation-verification.md)。

验证事实：专项 51 项与全量 `./mvnw -q test` 753 项（0 失败/0 错误，1 项既有 `HeadroomLiveTest` 跳过）通过；`./mvnw -q package -DskipTests` 与 `--mode mock` 18/18 客观通过（加速比 1.72x / 并行题 1.97x）；独立 Review 修复了非 Java 题误注册 `execute_command` 导致 `[HITL]` 硬中止的夹具缺陷；真实 `deepseek-flash`（`reasoning=none`）三组对照完成：`REACT_SINGLE` 6/6（45,483 Token / 23.1s）、`TEAM_SERIAL_1W` 6/6（197,583 Token / 148.3s）、`TEAM_PARALLEL_2W` 4/6（441,599 Token / 222.6s，并行题子集加速比 1.24x，三组伪完成均为 0）。工作区原有未提交修改（`.gitignore`、`AGENTS.md`、`docs/PROJECT.md`、`docs/RESEARCH.md`、`GLOSSARY.md`、`docs/prd/phase-20-verification-repair.md`）均原样保留。

## 前次任务：桌面端 Plan 划线批注与 Diff 行内评论回发（2026-11-17）

桌面端 Plan 内联划词批注/双栏精审、备注执行及 Diff 行内评论回发闭环已完成实现与验证。范围涵盖 `ExecutionPlan`、`PlanExecuteAgent`、`DesktopService`（`execute + notes`、自动重规划透传备注、`32000` 字符上限与脱敏落盘）及桌面模块 `annotations.mjs`、`plan-review.jsx`、`diff-review.jsx`、`app.jsx`。需求：[REQ-PDA01～PDA04](prd/desktop-plan-diff-annotations.md)（`FROZEN`）；方案：[设计](specs/2026-11-17-desktop-plan-diff-annotations-design.md)（`APPROVED`）；计划：[实施计划](plans/2026-11-17-desktop-plan-diff-annotations.md)；验证与人工步骤：[验收记录](engineering/desktop-plan-diff-annotations-verification.md)。

验证事实：Java 专项 26 项（`PlanExecuteAgentTest`、`DesktopPlanReviewTest`、`DesktopServiceTest`）及全量 `./mvnw -q test` 735/736 项通过（0 失败/0 错误，1 项既有 `HeadroomLiveTest` 因缺少外部服务环境变量跳过）；`cd desktop && npm test` 28 项通过、`npm run build` 通过；基于隔离目录与本地模拟模型的真实 Electron CDP 端到端界面测试通过（覆盖真实指针拖拽 `.diff-gutter` 多行选区、`mixed` 删除行锚定、`<dialog>` 内嵌表单 `Esc` 分层关闭、`.diff-header` 样式与 `1160px` 加宽态不挤压、全屏填入后收起遮罩并聚焦以及草稿恢复与直接发送）。未覆盖真实收费模型质量、VoiceOver 语音测试、物理触控板手势及 macOS `.app` 安装包重打；`impeccable detect` 为首次实现阶段通过结果，末次前端交互修复后以 CDP 边界断言校验。工作区预置的 `.gitignore`、`AGENTS.md`、`docs/RESEARCH.md`、`GLOSSARY.md`、Phase 20 草稿及 `docs/PROJECT.md` 的 Phase 20 未提交修改均已保留，不混入本次提交。

## 前次任务：Headroom 工具正文压缩（2026-11-15）

2026-11-15 追加配置与真实 API 验证完成：当前项目 `.env` 已开启，原配置已备份；Headroom 0.44.0 由 macOS LaunchAgent 托管在 `127.0.0.1:8787`，当前健康，配置登录启动与异常重启。真实 `deepseek-flash` 三组对照输入 Token 为 1321 / 814 / 190（关闭 / 开启 / 空正文），减少 507 Token；扣除空正文对照后的工具正文增量减少 44.83%，两组均正确核对全部 40 条证据。真实 CLI 已显示开启。原始用量、请求、可重跑脚本及关闭方式见[追加验收](engineering/headroom-context-optimization-verification.md#8-本机自动配置与真实-deepseek-api-对照2026-11-15)。本次未改生产代码、未重装或替换桌面应用；未核对实际扣款金额。

初次实现交付记录：

范围为默认关闭的前台单 Agent 本机无损压缩，终端与桌面共用；原始历史、规则和调用控制字段保留。需求：[REQ-H01～H05](prd/headroom-context-optimization.md)；方案：[设计](specs/2026-11-15-headroom-context-optimization.md)；任务：[实施计划](plans/2026-11-15-headroom-context-optimization.md)；结果与人工步骤：[验收记录](engineering/headroom-context-optimization-verification.md)。TASK-H01～H06 完成：全量 Java 731 项、桌面 Node 19 项、JAR 打包、真实 Headroom 0.44.0 与 Java Agent / CLI 联调通过；独立审查发现的自动重发、JSON 边界及高精度 data 问题均已复核关闭。实现提交 `ff1df2b6c3f62e897abcbd03d89addc2b78a1cf4` 已推送 `origin/main`，远程 SHA 核对一致；本次验收服务已关闭，共享安装保留。真实模型质量、账单收益及本次桌面 GUI 操作未验证；桌面保存重启已由 Java 服务测试覆盖。原稳定基线 `c263c33`，工作区已有用户修改保留；本次不发布版本或替换已安装应用。

## 本次修复：计划确认与 Markdown（2026-11-06）

桌面 `/plan` 已改为独立人工确认：自动工具审批不能放行计划，支持修改、取消、过期/重复请求拒绝及持久化；修复工具摘要污染正文、任务编号破坏 Markdown 块结构、达到调用上限误报完成和取消后迟到事件回退状态。相关 Java 31 项、Node 19 项、前端与 Java 构建通过；agent-desktop 完成开发态计划修改/确认与截图，成品通过 Playwright 补查重启、待确认刷新和取消不写入。本机应用和分享 ZIP 已更新，代码与证据随本次提交同步，远程结果以 Git 引用核验为准；`.gitignore` 的既有修改未纳入本次工作。使用隔离模拟模型，未使用真实 Key。人工步骤、Codex 静态证据及边界见[修复验收](engineering/desktop-mvp-verification.md#计划确认与-markdown-修复2026-11-06)。

2026-11-07，用户明确约定功能完成后默认提交并推送远程，已写入 `AGENTS.md` 的 Git 规则。本次同步复用上述验证，不因提交推送重复测试。

## 最新同步：桌面功能与修复汇总（2026-11-06）

用户授权将本地尚未同步的开发与修复统一提交、推送。功能提交 `c68378602a5eb48837e74003d284f57a15f79475` 已推送 `origin/main`，远程引用已核对一致，共 59 个文件。范围包括每日定时任务、技能管理、九类斜杠指令、审批模式、模型推理强度与工具续轮兼容，以及剪贴板、MCP 退出和分发临时目录修复；对应测试、中文文档及定时任务截图一并纳入。

本次复用仍适用的已有验证：Java 全量构建后生产代码未再修改，追加推理专项通过，当前报告合计 661 项无失败/错误/跳过；桌面 10 项与前端构建、复制按钮真实 Electron 验收通过。没有因 Git 同步重复本机全量测试。CI 状态以本次提交的 GitHub Actions 结果为准。

同步后，功能提交的远程 CI `42236308715` 通过；文档提交的 CI `42236412765` 暴露旧 `ReactAgentTest` 超时用例计数竞态（同一生产代码、线程完成顺序不同）。仅修正测试辅助执行器：进入调用时先记录，再通知测试线程触发超时，保留超时状态、不继续请求模型及单终态断言。`./mvnw -q -Dtest=ReactAgentTest test` 28 项通过，该稳定性修复随本批追加同步。

另一个 `xhlcli-task-background` 工作区无未提交修改，其 HEAD 已包含在 `origin/main`。下文各增量的“未提交/未推送”保留当时交付状态，本节为本批当前同步事实。没有创建 Tag、Release 或重新打包应用；依赖、缓存、用户配置及应用/ZIP 继续按 Git 忽略规则留在本地。

| 范围 | 当前事实 | 阻塞/未验证 | 下一步 |
|---|---|---|---|
| 桌面每日定时任务 | task 复用、侧栏计划与结果完成；错过跳过、不补跑；Java 656 项、Node 7 项、真实 Electron/自动触发/内置 Java 成品验证通过 | 真实新闻质量与其他机器未验证；代码已纳入本次统一同步 | 打开独立 schedules 应用包人工验收，见[定时任务证据](engineering/desktop-schedules-verification.md) |
| 桌面压缩包分发 | Apple 芯片 Mac ZIP 内置 Java；空配置启动及隔离模型/文件/历史验收通过；Java 628 项、Node 5 项通过 | 未公证；未在另一台 Mac 或旧版 macOS 实测 | ZIP 与中文说明已生成，见[分发验收](engineering/desktop-mvp-verification.md#桌面压缩包增量验收2026-11-06) |
| 桌面审批模式修复 | “按需审批 / 帮我审批”已接通、持久化，真实 Electron 自动写入/命令、切换/重启及保存失败验收通过 | 使用本地测试模型；未新增真实 Provider 验收 | 本机打包完成；代码未提交，见[增量验收](engineering/desktop-mvp-verification.md#5-审批模式增量验收2026-11-06) |
| 桌面 MVP | 核心适配、独立审查和 GUI 验收完成；620 项 Java、2 项 Node、前端构建及本机打包通过 | 真实 Provider、其他硬件和部分故障分支未覆盖，见[验收边界](engineering/desktop-mvp-verification.md) | 代码及测试修复已同步 origin/main，远程 CI 通过；按人工步骤验收真实 Provider |
| 前次交付 | 记忆召回、后台 task、技能入口、Phase 19 的原有交付保留 | 各自验证范围沿用历史记录 | 下方前次任务记录及 PROJECT 索引 |
| 后续 v1.1 | 可信任务生命周期仍为独立规划，未整体交付 | D01 等待设计核实 | 按原计划推进，与本次桌面交付分开 |

---

## 本次任务：桌面 MVP

2026-11-06 复制回答修复：网页剪贴板权限拒绝已复现，改为受控原生剪贴板写入。桌面 10 项测试、构建及真实 Electron 复制一致性验证通过；未替换已安装应用，见[修复记录](engineering/desktop-mvp-verification.md#复制回答修复2026-11-06)。

2026-11-06 输入框 polish 与推理强度：模型/权限自定义菜单、强度滑块与会话持久化已完成，常驻权限说明已移入菜单；Java 全量及新增五项专项、Node 七项、真实 Electron 与成品功能验收通过。已更新既定本机应用和分享 ZIP，仍只保留两类交付产物。详情见[增量验收](engineering/desktop-mvp-verification.md#输入框打磨与推理强度验收2026-11-06)。

2026-11-06 交付产物归并：按用户要求仅保留 `desktop/release/bundled/mac-arm64/XhlCLI.app` 与 `desktop/release/XhlCLI-0.1.0-mac-arm64.zip`（附校验文件）。统一最新版包含技能管理、定时任务等已集成功能；旧技能/定时任务专用包及临时应用副本已删除。后续更新复用这两个入口，禁止按功能积累软件副本；历史验收文档中的旧产物路径不再有效。分发脚本自动清理临时目录及旧版 ZIP。

2026-11-06 技能管理增量：侧栏技能页已支持搜索、来源筛选、项目选择、个人技能文件夹入口与逐项开关；全局持久化，下一轮任务生效。技能专项 25 项、冻结源码全量 Java 655 项与 Node 7 项通过；真实 GUI、保存失败及重启恢复通过。独立分发包位于 `desktop/release/skills/XhlCLI-0.1.0-mac-arm64.zip`，包内运行环境与技能接口验收通过；本轮未提交或推送，见[增量验收](engineering/desktop-mvp-verification.md#技能管理增量验收2026-11-06)。

2026-11-06 常用斜杠指令增量：九类命令、子命令补全、技能快捷调用及真实 Plan/Team/MCP 路径已接通；旧版数据由新版续聊、正常退出验证通过。Java 650 项、Node 7 项、真实 Electron 核心流程及内置 Java 应用包启动通过，见[增量验收](engineering/desktop-mvp-verification.md#常用斜杠指令与升级续聊增量验收2026-11-06)。代码未提交或推送。

2026-11-06 模型选择器修复：只展示当前项目有效配置的模型，自定义名称按保存值显示；未配置 Ollama 不再默认可选。空配置与历史失效选择保留输入并提示配置或重选。新增 4 项回归先复现失败后通过；`./mvnw -q verify` 624 项全绿，Node 2 项与前端构建、macOS 打包通过。已更新并重启本机应用，agent-desktop 实测用户下拉菜单仅含占位提示和 `deepseek-flash`。

2026-11-06，Reflecting / 本次代码交付完成。用户已冻结 macOS 普通编程核心闭环并授权开发、桌面验证及推送；本次交付以[桌面需求](prd/desktop-codex-ui.md)为准。核心离线闭环 VERIFIED，完整 AC 的边缘故障、真实模型质量与其他平台为 PARTIAL；逐项证据和人工步骤见[验收记录](engineering/desktop-mvp-verification.md)。

| 任务 | 当前状态 | 结果入口 |
|---|---|---|
| D1 | VERIFIED | Java 桌面适配、历史、审批、流式、模型配置及附件，见验收矩阵 |
| D2 | VERIFIED | Side-History 差异与保守撤销，含用户编辑、索引及符号链接回归 |
| D3 | VERIFIED | Electron/React 主界面、设置、桥接构建与最终 `.app` 启动 |
| D4 | VERIFIED（表列范围） | GUI 核心流程、截图、启动说明及人工验收步骤已记录 |
| D5 | VERIFIED | 实现 f0daa4b、测试修复 ad74911 已推送；远程 SHA 一致，CI 42207480060 成功 |

## 前次任务记录

长期记忆召回第一版：Reflecting / 本次代码交付完成，离线功能 VERIFIED，真实模型质量未验证。TASK-M01～05 完成；`./mvnw verify` 604 项通过，真实 JAR 验收 4 轮恰好 4 次本地模型请求。30 题样例命中 28/30，无关条目 570 → 2，平均记忆 Token 386 → 62；保留同义漏召回限制。实现提交 `730810de464733f30a4179ef1d99629a3a431ed7` 已同步 origin/main，远程 SHA 一致；GitHub CI `42198339753` 的 Verify 与 JAR 冒烟成功。不打 Tag、不发版本。设计、人工步骤和证据见[验收](engineering/memory-recall-verification.md)。

2026-11-06 显式技能调用入口修复：仅在未知内置命令分支查询技能注册表，复用 `LoadSkillTool` 读取正文，再进入现有任务链路。已覆盖禁用/损坏拒绝、缺少任务提示、同名内置命令优先、大小写与多行输入、重复调用、项目覆盖与热重载。接入远程后台任务更新前，`./mvnw test -Dtest=SkillPromptCliTest,ChatLoopTest,ChatCommandParserTest,LoadSkillToolTest,SkillRegistryTest` 34 项通过；`./mvnw test` 559 项通过（0 失败、0 错误、0 跳过）。README、终端帮助及 TECH_DESIGN 已同步；未打包或发布。 用户授权以 `feat` 提交同步 `origin/main`，接入远程更新后不重复测试。

task：功能开发、独立审查与真实 JAR 离线验收完成；`./mvnw verify` 575 项通过。实现提交 `252d37df8356d848804b0d9adc929b1f4df534f5` 已推送 origin/main，远程 CI `42190335434` 成功；不打 Tag、不发布版本。原工作区的其他未提交修改保留，交付代码位于独立工作区。最新终端验收及同步状态见 [task 交付证据](engineering/task-background-lifecycle-verification.md)。

前次 Phase 19：Reflecting / 本次代码交付完成，功能 VERIFIED（离线范围）。TASK-19-01～05 已完成。需求 FROZEN，用户已授权同步 origin/main；不打 Tag 或发布新版本。实现提交 `2cbd7e0c13b13d7ab8cc5c861896c20b956030e8` 已推送，远程 SHA 核对一致。成果、失败边界、人工步骤与证据见 [本次验收](engineering/team-routing-and-replanning-verification.md)。

## 1. 后续 v1.1 独立规划基线

- **Current Release**: `v1.1`（目标版本 `v1.1.0`，可信任务生命周期）
- **Published Baseline**: `v1.0.1`（用户全局配置支持 API Key）
- **Current Stage / Workflow State**: `Planning / SPECIFIED`（范围基线已确定，设计与计划为提案，尚未进入 Building）
- **Operational Status**: `ACTIVE`（文档归并完成，下一步为技术能力核实与具体方案评审）
- **Verification Status / Shipping Authorization**: `UNVERIFIED / NOT_REQUESTED`（针对 v1.1 功能）
- **Current Task / Next Task（v1.1 独立规划）**: 文档归并与维护规则更新已完成；后续核对 `TASK-01`；独立 task 交付已覆盖部分 REQ-02～04，不替代完整 Release 计划
- **Last Stable Commit**: 以 `origin/main` 最新提交为准（v1.1 历史调研基线提交 `690a4e17`）
- **Last Stable Tag**: `v1.0.1`（历史基线 `v1.0.0` Commit: `2741d36`）
- **Working Tree**: 最近交付为 Agent 四维自动化评估流水线与工程护栏整理；记忆召回、后台任务、桌面端、混合压缩与 `/trace` 均已合入 `main`。完整 v1.1 仍未交付，Git 状态以当前远程引用核验。
- **Last Audited Date**: 2026-12-11（文档与护栏对齐；v1.1 研究基线为 2026-10-16）。
- **Document Map**: [`docs/PROJECT.md`](PROJECT.md)
- **Architecture Baseline**: [`docs/TECH_DESIGN.md`](TECH_DESIGN.md)
- **Changelog**: [`CHANGELOG.md`](../CHANGELOG.md)

---

## 2. 演进阶段交付矩阵 (Phase Delivery Matrix)

| 阶段 / Release | 交付范围 | 状态 | 核心物证 / 验证方式 |
|---|---|---|---|
| **Phase 00** (`v0.1.0`) | Java 21 工程基线、CLI 元信息与 CI 门禁 | `VERIFIED` | 自动化单测与 CI 基线 |
| **Phase 01** (`v0.2.0`) | 终端流式对话、安全配置、脱敏与 DeepSeek 适配 | `VERIFIED` | 演示 Demo GIF 与真实 5 轮会话 |
| **Phase 02** (`v0.2.0`) | 受控 ReAct 循环、Tool Call/Observation 与终止控制 | `VERIFIED` | MockWebServer 契约与单元测试 |
| **Phase 03** (`v0.2.0`) | 9 个本地开发工具（文件读写、补丁、命令执行、代码搜索、Diff） | `VERIFIED` | 工具套件单元与集成测试 |
| **Phase 04** (`v0.2.0`) | 路径越界保护 `WorkspacePathResolver`、CommandGuard、审计日志与 HITL 审批 | `VERIFIED` | 安全沙箱测试与人机审批模拟 |
| **Phase 05** (`v0.3.0`) | Token 预算、层级上下文组装、长期记忆与对话压缩 | `VERIFIED` | 记忆持久化与压缩金标测试 |
| **Phase 06** (`v0.4.0`) | Ripgrep/Java 双引擎精准检索、代码探索流水线与 `/search-text` | `VERIFIED` | Code Search Golden Set (8/8) |
| **Phase 07** (`v0.5.0`) | SQLite + AST 增量语义索引、混合加权检索、`/index`、`/search` | `VERIFIED` | Codebase RAG 评测物证 |
| **Phase 08** (`v0.6.0`) | DAG 拓扑分层调度、Kahn 算法批次、HITL 审阅交互与 `/plan` | `VERIFIED` | Plan & Execute 评测报告 |
| **Phase 09** (`v0.7.0`) | 有界受控并发调度 (Bounded Parallelism)、乱序保序归并、超时与取消传播 | `VERIFIED` | 并行执行基准 Benchmark |
| **Phase 10** (`v0.8.0`) | Multi-Agent 协作团队（1+2+1 体系、审查熔断、Worker 池与 `/team`） | `VERIFIED` | Multi-Agent 评测报告 |
| **Phase 11** (`v0.9.0`) | 多模型路由与能力声明（OpenAI/Anthropic/Ollama、ModelCapabilities、`/model`） | `VERIFIED` | 多模型路由评测报告 |
| **Phase 12** (`v0.10.0`) | MCP 协议集成、双通道传输、工具发现与调用、`/mcp` | `VERIFIED` | MCP 扩展评测报告 |
| **Phase 13** (`v0.11.0`) | SSRF 围栏、多搜索引擎抽象、受限正文抽取、CDP 浏览器控制台与 `/browser` | `VERIFIED` | Web & Browser 评测报告 |
| **Phase 14** (`v0.12.0`) | 8 层提示词装配、系统规则不可变、三层技能注册中心、`/skill` `/prompt` | `VERIFIED` | Skill & Prompt 评测报告 |
| **Phase 15** (`v0.13.0`) | JLine 4 动态状态栏、双模渲染、WCWidth 对齐、代码框与 Diff 着色、`/history` | `VERIFIED` | 终端产品化交互评测报告 |
| **Phase 16** (`v0.14.0`) | JGit 物理隔离快照还原、零宿主污染、自愈工具 `revert_turn`、`/snapshot` `/restore` | `VERIFIED` | 快照与版本恢复评测报告 |
| **Phase 17A** (`v0.15.0`) | SQLite 后台持久任务队列、崩溃自愈、Localhost Runtime API、SSE 游标流 | `VERIFIED` | Runtime & Task 评测报告 |
| **Phase 17B** (`v0.15.1`) | 图片多模态上下文预处理、Alpha Flatten、缩放压缩、剪贴板抓图与视觉防御护栏 | `VERIFIED` | Multimodal Golden Test 物证 |
| **Phase 18** (`v1.0.0`) | 现代化静态官网 (`website/`)、终端模拟器、指令速查表、Vercel 部署、`install.sh` | `VERIFIED` | 静态官网评测报告与发版 |
| **Patch 1.0.1** (`v1.0.1`) | 全局用户配置 `~/.xhlcli/config.json` 支持 API Key 与多 Provider 级联 | `VERIFIED` | 525 项测试全绿，jar 冒烟通过 |
| **Phase 19** | 自动 Team、失败重规划、结果上下文交接与输入历史修复 | `VERIFIED`（离线验收，已同步远程） | [需求](prd/phase-19-team-routing-and-replanning.md) → [验收](engineering/team-routing-and-replanning-verification.md) |
| **后台只读任务可靠性** | `/task` 独立只读隔离、文件锁防重、失联标失败与跨实例取消 | `VERIFIED`（离线验收，已同步远程） | [计划](plans/2026-11-06-task-background-lifecycle.md) → [验收](engineering/task-background-lifecycle-verification.md) |
| **记忆召回第一版** | 主对话按需记忆召回，降低无关条目注入与 Token 消耗 | `VERIFIED`（离线验收，已同步远程） | [需求](prd/memory-recall.md) → [验收](engineering/memory-recall-verification.md) |
| **桌面 MVP 与定时任务** | Electron/React 桌面端、私有 stdio 协议、技能管理、推理强度与每日定时任务 | `VERIFIED`（离线核心闭环，已同步远程） | [需求](prd/desktop-codex-ui.md) → [MVP 验收](engineering/desktop-mvp-verification.md)、[定时验收](engineering/desktop-schedules-verification.md) |
| **Headroom 工具正文压缩** | 默认关闭的本机无损工具正文压缩，保留原始历史与调用控制字段 | `VERIFIED`（本地与真实对照，已同步远程） | [需求](prd/headroom-context-optimization.md) → [验收](engineering/headroom-context-optimization-verification.md) |
| **桌面 Plan 与 Diff 批注** | Plan 划词批注/双栏精审、备注直接执行与 Diff 行内评论回发 | `VERIFIED`（含 Electron CDP 回归，已同步远程） | [需求](prd/desktop-plan-diff-annotations.md) → [验收](engineering/desktop-plan-diff-annotations-verification.md) |
| **多 Agent 最小化评估** | 分角色 Token/耗时计量与 6 题三组同模型对照评测框架 | `VERIFIED`（离线与真实对照，已同步远程） | [需求](prd/multi-agent-minimal-evaluation.md) → [验收](engineering/multi-agent-minimal-evaluation-verification.md) |
| **混合分层上下文压缩** | Token EMA 校准、零 LLM 语义折叠归档与分批滚动摘要回滚 | `VERIFIED`（PR #1 合入 `main`） | [需求](prd/hybrid-context-compaction.md) → [验收](engineering/hybrid-context-compaction-verification.md) |
| **Agent 执行轨迹与 `/trace`** | 双轨轨迹存储、CLI `/trace` 四级钻取与桌面端轨迹检查面板 | `VERIFIED`（离线回归，已同步远程） | [需求](prd/agent-trace-observability.md) → [验收](engineering/agent-trace-observability-verification.md) |
| **Agent 四维自动化评估流水线** | 8 题四维客观/效率/安全/决策矩阵、独立评审校准与证据留存 | `VERIFIED`（离线与单 Agent 抽测，已同步远程） | [需求](prd/agent-evaluation-pipeline.md) → [验收](engineering/agent-evaluation-pipeline-verification.md) |
| **Phase 20** Reflexion 跨任务异步反思 | Actor/Evaluator/Self-Reflection 异步闭环、项目级情景记忆缓冲区与 `/reflexion` 管理 | `VERIFIED`（全量单测 + 真实双进程 Fat JAR，已同步远程） | [需求](prd/phase-20-verification-repair.md) → [验收](engineering/phase-20-verification-repair-verification.md) |
| **Phase 21** `/learn` 主动学习 | 预览、选择、确认、按范围保存和召回 | `VERIFIED`（离线范围） | [需求](prd/phase-21-active-learning.md) → [验收](engineering/phase-21-active-learning-verification.md) |
| **v1.1**（目标 `v1.1.0`） | R01～R07 修复、能力声明校准 | `SPECIFIED`；设计 `PROPOSED`，计划 `DRAFT` | [需求](prd/v1.1-trusted-task-lifecycle.md) → [设计](specs/2026-10-16-v1.1-trusted-task-lifecycle-design.md) → [计划](plans/2026-10-16-v1.1-trusted-task-lifecycle.md) → [待执行验收](engineering/v1.1-trusted-task-lifecycle-verification.md) |

---

## 3. 历史交付与当前证据

task 的最新结果见 [task 证据](engineering/task-background-lifecycle-verification.md)。Phase 19 的打包与 CLI 验收单独记录于[本次证据](engineering/team-routing-and-replanning-verification.md)。下表为历史记录，不覆盖本次源码；v1.1 功能结果以[本批验收矩阵](engineering/v1.1-trusted-task-lifecycle-verification.md)为准。历史阶段 VERIFIED 表示当时验收，不覆盖后续发现的 R01～R07。

| 检查项 | 命令 / 流程 | 结果 | 耗时 / 细节 | 证据位置 |
|---|---|---|---|---|
| **2026-10-16 基线测试** | `./mvnw test` | `525 Tests, 0 Failures, 0 Errors, 0 Skipped` | 16.160s；适用于当时的基线提交 | [验证记录](engineering/research-2026-10-16/verification.md)与日志摘要 |
| **历史 Jar 打包与 Shade** | `./mvnw clean package -DskipTests` | `BUILD SUCCESS` | 生成 `target/xhlcli-1.0.1.jar` | `target/` |
| **历史 CLI 启动与元信息** | `java -jar target/xhlcli-1.0.1.jar --version` | `XhlCLI 1.0.1` | 冒烟通过 | 标准输出 |
| **历史一键安装器测试** | `bash install.sh` | 成功安装并输出快捷配置指导 | 本地验证通过 | `~/.xhlcli/bin/xhlcli` |

---

## 4. 后续 v1.1 行动指南（独立于本次交付）

1. 沿用用户已明确的第一批范围，不再启动需求访谈；入口为 [v1.1 目标](prd/v1.1-trusted-task-lifecycle.md)。
2. 执行 TASK-01 的目录操作能力验证与旧库迁移条件调查，评审设计 D01/D02；未闭合前保留提案，不迁移真实任务库或进入完整 Release Building。
3. 按 TASK-02～TASK-08 推进小闭环，逐项将 R01～R07 转成正式失败回归，补能力声明证据；其中 task 子集已有独立交付，其他部分未开始。
4. TASK-09 汇总适用证据，满足所有 AC 后再评估验证与发布状态。报告第二、三批仍不属于 v1.1，v1.1 尚未整体发布；本轮 task 已获提交、推送授权，不升级版本。后续继续使用原分类目录，以 PROJECT 为唯一文档地图、PROGRESS 为唯一当前进度。
