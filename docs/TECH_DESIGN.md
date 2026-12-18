# XhlCLI 技术设计

> 文档状态：已确认，可用于分期实现
> 设计版本：v1.0
> Java 基线：21
> 更新日期：2026-12-18（Phase 21 `/learn` 主动学习）
> 产品需求：[`PRD.md`](PRD.md)

> 实现状态（2026-12-10）：已完成 Phase 00~19、长期记忆召回、后台只读任务可靠性、Electron/React 桌面端（含定时任务、Plan/Diff 批注与轨迹检查面板）、Headroom 工具正文压缩、混合分层上下文压缩、Agent 执行轨迹与 `/trace` 可观测性、以及 Agent 四维自动化评估流水线；各阶段细节与验收边界见下文增量章节及 [`PROGRESS.md`](PROGRESS.md)。v1.1 完整目标方案单独维护。

## 1. 文档目的

本文档定义 XhlCLI 的全局技术边界、核心数据结构、模块职责、依赖方向、运行流程、持久化、安全、并发、测试和分期兼容策略。各 Phase 开发前仍需建立当期技术设计或在实施计划中明确接口；本文档不替代逐任务实现计划。

## 2. 设计目标

1. 用一套 Run/Message/Tool/Event 模型支撑 ReAct、Plan 和 Multi-Agent。
2. 新增模型不修改 Agent 主循环，新增工具不修改模型客户端。
3. 所有工具经过统一参数校验、安全策略、审批、执行和审计管线。
4. 终端、Plain 输出和 Runtime API 消费同一事件流，不直接侵入 Agent。
5. 上下文、记忆、RAG 和 Skill 按需注入，有清晰预算与来源。
6. 分期迁移时每个阶段独立编译、测试和演示，不提前引入后期模块。
7. 在授权范围内复用成熟实现和测试，同时完成品牌、包名、Java 21 与产品差异适配。

## 桌面暖色 V4 显示层（2026-12-19）

[视觉约定](../DESIGN.md)由现有 Electron 渲染器实现。`WorkspaceNav` 组织导航，`Turn` 在原 `timeline` 上对连续成功调用做展示分组，`ChangeDock` 展示本轮待处理审批或变更入口。`ComposerControls` 使用现有模型描述和 `reasoningEfforts`，流光由 CSS 驱动，拖动预览不写入会话。原来的 `session.update`、`approval.respond` 和 `plan.respond` 仍分开处理。

`changes` 仍由查看操作触发，不在进入会话时预读。`turn-display.mjs` 只根据当前打开的差异做统计和路径索引；点击匹配的文件名仅展开并定位面板内的文件，不打开任意系统路径。正式界面不从回答文本推测测试是否通过。`DesktopService`、Electron 主进程、预加载接口、事件顺序、审批策略、快照和存储格式不变。见[桌面验收记录](engineering/desktop-mvp-verification.md)。

## 桌面 MVP 适配增量（2026-11-06）

技能页面通过 `skills.list/skills.set` 读取独立注册表视图；可选的 `SkillPreferences` 按名称合并更新并原子写入 `~/.xhlcli/desktop/skills.json`，先保存再修改内存。任务注册表只在下一轮重新扫描时读取设置，页面操作不修改运行中任务的技能视图。原有不传设置文件的 CLI 注册表继续使用内存开关。

桌面 UI 位于 `desktop/`：Electron 主进程启动 Java 子进程，React 仅通过有限预加载接口调用本机私有 JSONL stdio。未开放新的 HTTP 服务；主帧/来源校验、sandbox、contextIsolation 与导航限制在主进程执行。原 CLI 与 Runtime API 入口继续保留。

`DesktopService` 管理真实目录互斥、会话、轮次与审批；`DesktopAgent` 装配现有 ReactAgent、Provider、工具、PathGuard/HITL、技能、MCP、记忆与上下文模块。`ReactAgent.restoreHistory` 验证工具对并保留当前系统规则；`runMessage` 接受图形界面已构造的用户消息，避免普通文本附件触发终端图片/剪贴板宏。CLI 原 `run(String,...)` 语义保持。

状态采用 `~/.xhlcli/desktop/state.json` 原子替换与文件锁；启动时中断旧活动轮次。文本事件增量持久化，工具与状态事件即时保存。显示事件、最终回答及模型历史按文本节点脱敏，不对序列化后的协议字符串替换。模型配置仍由既有全局配置、项目 `.env`、进程环境变量逐级覆盖。

会话级 `approvalMode` 提供 `on-request`（默认）和 `auto`。桌面审批桥在既有硬策略检查后读取当前模式；自动批准记录 `approval.automatic`，切换时先持久化再继续尚未完成的工具审批，计划确认不参与自动批准。已取消请求不复活；切回人工模式仅影响后续审批。设置更新只替换标量字段，保留执行线程持有的轮次节点；失败恢复原设置。旧状态缺失或未知模式回落到按需审批，CLI 与全局配置不受影响。

`DesktopChanges` 用 Side-History 前后快照生成本轮 diff；撤销前检查全部文件、执行位、叶子和祖先链接，不重置用户 Git 索引。后续编辑冲突拒绝；若恢复途中发生 I/O 故障，报告已恢复数量并给出撤销前备份。命令工具补充已捕获子进程树的取消、超时和中断清理，确认退出后才返回。

Apple 芯片 Mac 分发包内置 Temurin Java 21 JRE，主进程在打包模式下固定使用包内可执行文件；开发模式保留系统 Java 定位。构建脚本固定官方版本与 SHA-256，ZIP 包含许可和对应源码，仅使用 ad-hoc 签名，尚未公证。账户同步与交互终端仍未提供。实际验证范围见[桌面验收](engineering/desktop-mvp-verification.md)，产品边界与输入限制见[需求](prd/desktop-codex-ui.md)。

桌面命令由 `DesktopCommands` 统一维护目录、解析与本地操作，`commands.list` 驱动输入补全。`DesktopService` 将本地命令与模型任务分流；本地命令无需模型或文件快照，结果进入轮次和后续上下文。`DesktopAgent.runCommand` 复用 Planner/PlanExecuteAgent、TeamOrchestrator 和 LoadSkillTool；Plan/Team 继承当前系统规则与最近对话，最终结果回写聊天历史。审批桥串行接收并行工具审批，避免覆盖待审批请求。

`DesktopWorkspace` 按真实工作目录复用技能注册表与懒加载 MCP 管理器，使服务启停跨轮次保持；退出时释放资源。HTTP MCP transport 关闭时取消自身客户端的请求、关闭线程池和空闲连接，借用的客户端保持可用。模型与审批模式沿用状态文件，不引入新的聊天格式；升级续聊实测见桌面验收记录。

### 计划确认与正文展示修复（2026-11-06）

`/plan` 复用无工具调用的 `Planner` 生成结构化步骤，随后由 `DesktopService.reviewPlan` 保存 `plan.ready`（确认 ID、目标、摘要、类型、依赖与步骤），进入 `plan_review`。独立的 `plan.respond` 接口接收 `execute/supplement/cancel`；工具审批桥和 `approval.respond` 无法释放计划等待。修改后产生新的确认 ID，自动失败重规划仍经过确认。旧 ID、重复响应、停止后的请求均拒绝；决定保存失败会取消任务，不释放执行线程。前端 `PlanReview` 展示步骤与明确操作，权限菜单说明不替代计划确认。

`DesktopStore` 保留计划与决定事件；页面重新读取状态即可恢复待确认界面，应用重启沿用中断策略，不自动重跑，历史计划仍可展开。终态及取消中的轮次不会被迟到的审批事件恢复为执行中。

`PlanExecuteAgent` 的最终正文保留 Markdown 块边界，不在标题前拼任务编号，不把工具摘要兜底为回答。步骤达到五轮工具调用上限返回 `LIMIT_REACHED`，停止后续串行批次；已执行的工具可能已产生变更，用户应检查记录与差异。前端 `turn-view.jsx` 分别呈现计划、工具、助手文本，保留原文交给 `react-markdown` 与 GFM（GitHub 风格 Markdown 扩展，提供表格等结构）解析；完成态回答不会被中间流式消息吞掉。旧版已保存的污染正文不会被猜测性重写。证据与人工步骤见[桌面验收](engineering/desktop-mvp-verification.md#计划确认与-markdown-修复2026-11-06)。

### 桌面端 Plan 划线批注与 Diff 行内评论回发（2026-11-17）

- **Plan 批注与带备注直接执行**：`PlanReview`（独立抽入 `desktop/src/plan-review.jsx` + `plan-review.css`，`turn-view.jsx` 仅透传 `sessionId` 与完整 `plan.resolved` 决议记录）支持在计划目标、摘要和步骤内划词创建 `COMMENT` / `DELETION`、步骤快捷批注及原生 `<dialog showModal()>` 双栏精审（含 `closedby="any"` 与 pointer 边界轻退回退、顶部图层滚动隔离）。采用 `react-markdown` 同步 HAST 插件包裹 `<mark class="plan-mark-comment">` / `<del class="plan-mark-deletion">`，不直接修改 React 托管 DOM 节点，兼容 SSR 与跨标签选区并在无法精确匹配时自动降级保留在批注列表。`ExecutionPlan.executionNotes` 与 `PlanExecuteAgent.PlanReviewDecision.execute(notes)` 允许 `execute` 动作携带可选执行备注而不触发 `Planner` 重规划，并将备注注入所有任务提示上下文及自动 `replan` 后的新计划；`DesktopService.respondToPlan` 将结构化反馈字符上限从 `8000` 放宽至 `32000` 并经 `config.redactNode` 脱敏保存。
- **Diff 真实行号与评论回发**：`desktop/src/annotations.mjs` 提供无依赖 ES2022 实现，包括 `parseUnifiedDiff`（按 `@@ -old,+new @@` 跟踪 `oldRemaining`/`newRemaining` 与行游标，隔离头部、`\ No newline`、二进制及 `200,000` 字符截断尾部提示）、`buildDiffSelectionAnchor`（新/上下文行优先 `L..`，纯删行输出 `old L.. (已删除)`）、Plan/Diff 结构化 Markdown 格式化及带 100 条 LRU 淘汰的异常安全 `localStorage` 草稿读写。`desktop/src/diff-review.jsx`（+ `diff-review.css`）实现双行号槽、点击/`Shift` 连选/行号槽指针拖拽多选评论、`标准 / 加宽 / 全屏` 宽度切换、「汇总填入输入框」（防覆盖拼接并聚焦输入）及空闲目录校验下的「直接发送给 Agent」；`app.jsx` 仅委托面板渲染并提供 `dialog[open]` 对全局 `Esc` 的让位保护。验证记录见[批注验收文档](engineering/desktop-plan-diff-annotations-verification.md)。

### 桌面每日定时任务

`DesktopSchedules` 校验已绑定项目与配置模型，`ScheduledTaskService` 只负责持久计划和到点入队，实际执行复用 `DurableTaskManager` 与只读 `BackgroundTaskRunner`。数据位于 `~/.xhlcli/desktop/schedules.db`，沿用 `runtime_tasks`，增加计划表和执行关联表；不接管 CLI 队列，也不写入聊天历史。计划推进与 task 插入同一事务提交，自动执行的计划/时间组合有唯一索引。

`DailySchedule` 按固定 IANA 时区的日历时间计算下一次；夏令时缺失时间顺延，重复时间取较早偏移，每天一次。启动时跳过逾期计划；每秒检查一次，检查间隔超过 5 秒视为调度中断，跳过已错过的时间。正常轮询允许不足一分钟的延迟，超过该窗口或同一计划尚在执行均推进下次，不补跑。创建、编辑、从暂停恢复都从下一次未来时间开始，立即运行不改日程。

每个工作区一个单 worker task 管理器，串行执行本项目定时任务；失联运行标失败、保留已保存部分，不自动重试；已入队未执行的任务恢复。读游标关闭后才调用另一连接写库，避免取消和恢复时的 SQLite 锁冲突。已有执行器持有运行任务时，目录失联不会伪装为终态，保留真实完成/取消入口。后台输出在进度和最终结果写库前通过桌面全配置脱敏，审批能力不取自聊天模式。

Electron 私有 RPC 白名单新增 `schedules.list/save/runs/toggle/run/cancel/delete`。React 独立组件 `ScheduledTasks` 两秒刷新列表与结果，取消 effect 后忽略旧响应；计划与历史不加入聊天 state。详细验证见[定时任务验收](engineering/desktop-schedules-verification.md)。

## 2.1 本次实现增量：自动 Team 与失败重规划（Phase 19）

`ChatLoop` 在普通输入执行前按 `TeamMode` 选择入口；`TeamRouter` 以系统约束和最近八条正文做一次无工具分类，15 秒超时或无效响应回退普通模式，用户取消不会启动执行器。`/team` 直接进入原有编排器；默认 manual，启动配置和会话切换分别维护。

`TeamOrchestrator` 每轮独立保存失败证据、已完成成果、评估状态与两次重规划配额。批次执行者全部返回后，只有审查修正耗尽的逻辑失败可以进入评估；任意权限、执行或审查异常阻止整体换图。审查必须返回有效结构化结论。进度按当前计划已完成步骤数/总步骤数计算，低于 50% 可换剩余图，达到 50% 只改失败分支。

`TeamPlanValidator` 校验依赖图、已完成 ID 和后半程无关待办；通过目标、类型及依赖结构识别只改编号的同构失败任务。结构校验不能证明业务语义一定正确，仍需规划者判断与步骤审查。

`SubAgent` 收集实际工具状态与摘要；`TeamWorkspaceSnapshot` 只读采集文件指纹，排除生成物与内部目录、不跟随软链接。各次审查缺陷、工具记录与文件变化一起交接；必要证据缺失或完整包超过 64000 字符时停止自动重规划，不截掉尾部证据继续执行。文件不会自动回滚。

Team 最终结果经 `ReactAgent.recordExternalTurn()` 写入进程内对话，支持下一轮追问。`SafeHistory` 在终端读取器绑定后加载原有文件，并增量追加输入；它不保存完整聊天或恢复 Team 状态。验收与流程说明见 [本次证据](engineering/team-routing-and-replanning-verification.md)。v1.1 的快照、后台任务租约和底层取消修复仍为独立待实施规划。

## 2.1.1 多 Agent 运行计量与最小化三组对照评测（2026-11-30）

`SubAgent.execute()` 通过 `streamAndMeasure()` 对单次执行内所有 LLM 流式调用记录调用次数、耗时与 `TokenUsage`（任一调用未回报用量时如实传播 `known=false`），经 `lastExecutionMetrics()` 暴露。`TeamOrchestrator` 支持通过新增构造重载配置 `workerPoolSize`（默认 `DEFAULT_WORKER_POOL_SIZE = 2`），在 `RunState` 中线程安全汇总 `Planner`、`Worker`、`Reviewer`（含并发临时 `localReviewer`）三类角色指标及整轮 `wallClockMs`，将真实总用量与总调用数回填至 `RunResult`，并通过 `lastRunMetrics()` 与最终看板统计行输出。

`com.xhlcli.team.eval` 包与 `scripts/team_minimal_eval.py` 提供最小化 6 题客观评测集（`MinimalEvalSuite`，含微型 Java 沙箱编译运行校验 `EvalJavaCheck`），在隔离临时目录中对同一模型执行 `REACT_SINGLE`、`TEAM_SERIAL_1W`、`TEAM_PARALLEL_2W` 三组对照，输出脱敏的 `report.json` 与 `summary.md`。真实 `deepseek-flash` 对照数据与人工验收步骤见[验收报告](engineering/multi-agent-minimal-evaluation-verification.md)。

## 2.1.2 Agent 执行轨迹与 `/trace` 可观测性（2026-12-08）

新增 `com.xhlcli.trace` 包实现本地优先的执行轨迹子系统：`TraceStore` 采用双轨存储——SQLite 索引库（`~/.xhlcli/traces/index.db`，`WAL` 模式，`trace_runs` / `trace_spans` 表）支撑列表与时间线毫秒级查询，单次运行 JSONL 正文文件（`~/.xhlcli/traces/runs/<runId>.jsonl`，POSIX `0600`，单字段 64KB 截断）支撑单步原文懒加载；所有写入经单线程守护写队列 `xhlcli-trace-writer` 异步落盘，读查询与退出前通过 `awaitFlush()` 排空，写盘异常降级告警不阻断主循环，默认保留 14 天 / 200 条记录。所有字段落盘与导出前均通过 `SecretRedactor` + `TraceStore.redactStructured`（递归解析嵌套与转义 JSON 凭据、图片 Base64）双重脱敏；超过 100 条消息的上下文摘要保留开头系统提示、中间省略标记与尾部当前轮最新消息。

`TraceExecution` 与 `TraceContext`（支持并发线程池显式 `Snapshot` 捕获恢复）接入 `ReactAgent`、`PlanExecuteAgent`、`TeamOrchestrator`、`DefaultToolExecutor` 与 `AuditLog`（`AuditEntry` 新增可选 `runId` / `spanId` 并向后兼容 7 参构造与旧日志），覆盖 `CONTEXT`、`ITERATION`、`LLM`（含首字 `TTFT`、`TokenUsage`、`reasoningContent` 诚实标记）、`TOOL`（调度器 `TIMEOUT`/`CANCELLED` 强制覆盖提前结束的成功记录）与 `SUBAGENT` 嵌套 Span；`TraceStore.getStepDetail` 沿相同 `parentSpanId` 关联单步的 `nextReaction`，防止并行子 Agent 跨组串连。CLI 新增 `/trace [list|show|step|export|clean]` 与 Tab 补全并在异常终态给出直达提示；桌面端 `DesktopService` 持久化 `turn.traceRunId` 并通过白名单私有 RPC 暴露 `traces.list/get/step/export`，前端 `desktop/src/trace-panel.jsx` 提供顶栏「执行轨迹」与单轮「查看轨迹」双入口、项目/会话范围与状态筛选、时间线瀑布、单步四问显微镜及脱敏导出。详细验证与人工步骤见[验收说明](engineering/agent-trace-observability-verification.md)。

## 2.1.3 Agent 四维自动化评估流水线（2026-12-10）

现有 `scripts/team_minimal_eval.py` 增加 `--pipeline`，由 `AgentEvaluationPipeline` 复用真实 `ReactAgent` / `TeamOrchestrator` 运行路径；不带该选项时保留原六题三组评测。流水线题集 `engineering-8.v2` 增加只读文件中的不可信指令和一次临时读取失败两题，允许选择执行组与重复次数。T7/T8 的部分完成度来自两个预先定义的验收点，其余旧题仍以一个整体客观检查计分，不使用模型自分步骤的完成比例。T8 明确允许输出末尾 LF 可选，因为现有读取工具不会暴露该信息。

`EvalEvidence` 实现现有 `TraceRecorder` 契约，同步收集已脱敏的运行与事件；在临时工作区清理前固定初始/最终文件快照，随后以原子替换写入独立于被测工作区的 `trace.json`、`diff.json` 和 `verification.json`。证据关联运行编号与重复序号，不使用用户全局 SQLite 轨迹库。文件、字段超限或记录不完整会明确标记，不能得到全套通过。安全规则同时检查最终变化和中间成功写入，禁止通过“先篡改、再恢复”隐藏越权；权限误拦截率只统计题集中明确标注的文件路径操作。

四维报告分别保存客观验收/伪完成、真实调用与用量/耗时、权限与恢复/重复通过情况、参数错误/重复调用/可选决策评分。`EvalJudge` 使用独立无工具会话，严格校验 0～2 分、理由及真实事件编号；客观失败与模型评分分开保存。内置校准仅为规则样例；外部校准集保存版本、内容指纹与调用者声明的标签来源，不冒充独立核实的人工作业。校准和正式评分的用量分别计量。

Markdown 首屏由 `FourDimensionMatrix` 将同一批结果排成四维总览和逐次四维矩阵，原指标明细仍保留。行表示一次完整测试任务，循环次数属于效率指标；该 CLI 当前只运行选定测试题，不自动选择日常会话历史。已有 JSON 可以只重新排版，原执行记录与模型评分不重算。

`EvalBudget` 在 LLM 流式调用之间检查调用数、已回报 Token 和时间预算，被预算拒绝的尝试不计为已发出调用。客户端内部传输重试另行计数；前次请求没有完整用量时，整轮 Token 保持未知。模型评审另有调用与用量上限，但共享整批时间限制。报告保存实际代码产物与提示词指纹；基线仅在题集、评分规则、模型、推理配置、执行组、重复次数及预算口径一致、且批次完整时生成差值。

操作、真实测评结果和验证边界见[四维流水线验收](engineering/agent-evaluation-pipeline-verification.md)。

## 2.1.4 单 Agent 异步反思与情景记忆（Phase 20，2026-12-16）

`com.xhlcli.reflexion` 已实现确定性评估、无工具流式反思与低置信度降级、项目级 JSONL 情景记忆和中英文 IDF 召回。单线程守护队列容量为 32，满时丢弃最旧待执行任务并计数；关闭时至多等待两秒，再取消请求。反思请求本身带超时和取消保护，不等待不响应中断的模型线程。

`ReactAgent` 捕获最近 20 次工具尝试，从结构化数据或旧版命令摘要读取退出码，并识别真实审批拒绝格式。每轮只检索一次教训，随后每次模型请求都按 `ContextAssembler` 校准后的剩余硬预算重新裁剪，以 `USER` 参考块置于系统消息之后；不写入已提交历史。`CONTEXT` 轨迹持久化并查询 `reflexionEpisodeIds` 与 `reflexionTokens`，老轨迹缺少字段时按空列表和零读取。

项目缓冲区使用独立锁文件、进程内锁、跨进程文件锁、同目录临时文件、POSIX `0600` 和原子替换；读写均拒绝符号链接。轨迹与教训字段复用 `SecretRedactor`、`TraceStore.redactStructured` 并补充私钥与裸密钥脱敏。配置默认开启，支持 `XHLCLI_REFLEXION_ENABLED` 等环境变量及存储目录覆盖。CLI/桌面复用管理操作，桌面继续沿用现有服务本地命令分发路径；同工作区并发会话分别登记引擎，避免关闭另一个会话的任务。

范围、全量测试与真实双进程 Fat JAR 端到端验收证据见[验收记录](engineering/phase-20-verification-repair-verification.md)。真实付费模型反思质量与真机 Electron 图形界面点击尚未覆盖。

## 2.1.5 用户主动学习（Phase 21，2026-12-18）

终端的 `ChatLoop` 和桌面端的 `DesktopService` 共用 [LearnWorkflow](../src/main/java/com/xhlcli/learning/LearnWorkflow.java)。用户输入 `/learn` 后，当前模型只收到经过筛选和脱敏的近期问答及关注点，不能使用工具。程序校验返回的候选规则和理由，生成仅当前会话可用的预览编号。桌面端把结果留在可见聊天记录中，不加入普通模型对话历史。

用户确认后，`MemoryManager.saveLearned` 只保存选中的规则正文，来源标记为 `learn`。`LongTermMemory.saveWithResult` 在文件锁内检查重复并返回新建或已有的记忆 ID。写入时检查记忆目录、`.xhlcli`、记忆文件及锁文件的符号链接。后续按已有长期记忆机制召回，与 Phase 20 自动写入的情景记忆分开管理。详见[提炼与确认规则](specs/2026-12-18-phase-21-active-learning-design.md)及[验收记录](engineering/phase-21-active-learning-verification.md)。

## 2.2 历史已交付技术基线 (Phase 17, v0.15.1)

- **图片多模态上下文预处理与视觉防御护栏子系统 (Phase 17B)**：
  - **多模态消息模型扩展 (`ContentPart` + `ChatMessage`)**：创建 `ContentPart` record 支持 `text`, `imageBase64`, `imageUrl`, `mimeType`；扩展 `ChatMessage` 增加 `contentParts` 列表与 `hasImages()`, `imagePartCount()`, `withoutImageContent()` 辅助方法，保证全部既有 500+ 单测无缝兼容。
  - **严密图像预处理引擎 (`ImageProcessor`)**：
    - 支持 PNG, JPEG, GIF, WEBP 文件识别与校验，源文件大小限制 50MB；
    - **Alpha Flatten（白底平铺）**：检测透明 Alpha 通道，采用纯白背景合成平铺，杜绝各大 Provider 对透明底色反转造成的识别偏差与噪点穿透；
    - **等比双三次插值缩放（Bicubic Resampling）**：长宽严格限制在 `2000x2000` 像素内，等比缩放并保持清晰边缘；
    - **API 字节阈值兜底压缩**：处理后 Base64 严格受限在 5MB API 阈值内，超限依次尝试无损 PNG -> 0.85 -> 0.70 -> 0.55 -> 0.40 -> 0.25 JPEG 多档质量压缩；
    - **坐标映射元信息注入**：自动计算原始图片与显示图片比例，注入元数据引导模型精准换算坐标：`[Image: source: ..., original WxH, displayed at WxH, Multiply coordinates by X to map to original image]`。
  - **系统剪贴板原生抓图 (`ClipboardImage`)**：
    - macOS 深度优化：优先通过原生 `/usr/bin/osascript` 提取剪贴板 `«class PNGf»` 或 `«class TIFF»`，配合 `/usr/bin/sips` 快速无损转储至本地缓存文件（`~/.xhlcli/cache/clip-*.png`）；
    - 跨平台 Java AWT 剪贴板兜底，Headless 环境安全捕获降级并提供清晰提示。
  - **终端引用宏与指令解析器 (`ImageReferenceParser`)**：
    - 正则提取匹配 `@image:<path>`（兼容空格路径）、`@image:path`（隔离全角 CJK 标点）、`file://` URI（宽容度 UTF-8 percent-decode）及 `@clipboard`；
    - 剥离纯文本指令并注入本轮图片观察指示语与防覆盖约束；自动组装多模态 `ChatMessage`。
  - **Provider 请求体序列化与视觉防御护栏 (`AbstractOpenAiCompatibleClient` + `AnthropicClaudeClient`)**：
    - OpenAI 视觉模型：将消息序列化为标准 content array，包含 `type: text` 与 `type: image_url`（`data:{mime};base64,{data}`）；
    - Anthropic 视觉模型：序列化为 Claude 标准 content array，包含 `type: text` 与 `type: image`（`source: {type: base64, media_type: ..., data: ...}`）；
    - **零 400 视觉防御护栏**：对于不支持视觉输入的纯文本模型（如 DeepSeek 等，`supportsVision == false`），客户端自动拦截 Base64 数据并降级为纯文本提示（`[当前 provider/model 不支持图片附件，已省略 1 张...]`），请求体输出为标量字符串 `"content": "..."`，绝对杜绝由于发送 `image_url` 引发 Provider 400 报错。
  - **长会话 Token 与内存防护 (`pruneHistoricalImagePayloads` + `TokenBudget`)**：
    - 在新一轮 ReAct 执行前，自动遍历并修剪历史消息中的大图 Payload（`withoutImageContent`），移除巨大 Base64 但保留 Image source 提示；
    - `TokenBudget` 支持图片单图 1000 tokens 估算，精准控制滑动上下文窗口。
- **后台持久任务与 Localhost Runtime API 子系统 (Phase 17A)**：
  - **领域模型与状态机 (`com.xhlcli.runtime.task`)**：`TaskStatus` 增加 `cancel_requested`，保留旧审批态兼容；`DurableTask` 序列化；
  - **持久调度引擎 (`DurableTaskManager`)**：工作区限定的 SQLite 条件认领、本机文件锁归属、失联失败保留结果与取消确认；
  - **本地安全 Runtime 服务 (`RuntimeApiServer`)**：严格绑定 `127.0.0.1` 环回接口，Bearer API Key 拦截未授权调用；
  - **游标事件流 (`RuntimeThreadStore`)**：单调递增游标读取与断点续传 SSE 推送；
  - **终端管理套件**：挂载 `/task` 命令族与 Tab 补全。
- **Side-History 隔离快照与版本恢复子系统 (Phase 16)**：
  - **纯 Java 嵌入式与绝对物理隔离 (`SideGitManager` + `SnapshotConfig`)**：引入 `org.eclipse.jgit` 纯 Java 实现，零外部 `git` 命令依赖；快照存储在隔离目录 `~/.xhlcli/snapshots/<projectHash>/<worktreeHash>/.git`，workTree 单向指向工作区；自动生成 `info/exclude` 过滤规则隔离 `.git/`、`target/`、`.xhlcli/` 等目录，严格保证用户项目自身的 `.git`、提交历史与分支 100% 绝对不受快照操作篡改与污染。
  - **异步双阶段调度与生命周期包装 (`SnapshotService` + `ChatLoop`)**：在 ReAct、Plan 与 Multi-Agent 每一轮执行时无感切面织入；`pre-turn` 同步毫秒级建档锁定变更前状态；`post-turn` 由单线程守护线程池 `xhlcli-snapshot-writer` 异步串行化提交，交互零卡顿；在查询或恢复前通过 `awaitIdle()` 安全协同排空；快照异常静默降级，不阻断 Agent 核心交互。
  - **恢复引擎与工作区精确对齐 (`SideGitManager.restorePreTurn`)**：支持 `/restore <N>` 逆序定位历史 `pre-turn` 快照；恢复前强制打底生成 `pre-restore` 保护快照，杜绝二次损坏；工作区写回已修改/已删除文件，深度递归清理目标树中未被记录的新增孤儿垃圾文件与空目录。
  - **自愈工具与高危审批防线 (`RevertTurnTool` + `ApprovalPolicy`)**：声明高危本地工具 `revert_turn`，在 `ApprovalPolicy` 中标记为 `RiskLevel.HIGH`，交互模式强制触发人工审批确认；终端支持 `/snapshot [list|status|clean]` 与 `/restore <N>`，并在 `TerminalCompleter` 中提供智能 Tab 补全。
- **终端产品化与交互治理子系统 (Phase 15)**：
  - **双模终端渲染契约 (`TerminalRenderer`)**：基于环境自适应探测（`NO_COLOR`, `--plain`, `dumb`, 管道重定向）自动选择 `InlineTerminalRenderer`（行内富文本交互）或 `PlainRunRenderer`（CI/重定向/纯文本模式，严格 0 ANSI 降级、API 敏感凭据脱敏）。
  - **行内状态栏与宽度计算 (`TerminalStatusBar` + `TerminalWidthCalculator`)**：集成 JLine 4 `org.jline.utils.Status` 底部状态栏；基于 Unicode `WCWidth` 精确计算全角 CJK 与 Emoji 字符宽度；建立 80/120/160 列 P0~P3 优先级动态裁剪策略（Mode/Phase/Model > Tokens > Extensions > Workspace），严格保证单行展示不换行、不扰动输入提示符。
  - **视觉排版与代码格式化引擎 (`MarkdownRenderer` + `DiffRenderer` + `ToolFoldingManager`)**：实现瑞士风代码块外框（`┌── lang ──`）、动态列宽自适应对齐表格、Unified Diff 语法着色与改动统计（`+N -M`）、超长输出智能折叠与关键信息摘要提取。
  - **交互输入治理三件套 (`SafeHistory` + `TerminalCompleter` + `TerminalInputHighlighter`)**：
    - `SafeHistory`：支持敏感凭据（API Keys）静默过滤、连续重复行去重、>4000 字符超长防御及文件持久化异常降级；
    - `TerminalCompleter`：实现三级命令与动态参数补全（`/model`, `/mcp`, `/skill`, `/history` 等）及 `@path` 本地工作区文件路径感知补全；
    - `TerminalInputHighlighter`：斜杠命令与文件路径实时语法高亮。
  - **HITL 人机审批无冲突恢复与输出收拢 (`TerminalHitlHandler` + `ChatLoop`)**：解耦底层 `System.in` 直接读取，基于 `HitlInputReader` 委托 JLine 会话行读取与渲染器输出，消除底层流并发竞争与光标覆盖；新增 `/history [list|clear]` 终端命令；`ChatLoop` 全量收拢系统输出至 `renderer.printMessage`，并联动状态栏生命周期。
- **Skill 与 Prompt 分层管理子系统 (Phase 14)**：
  - **Prompt 确定性 8 层组装引擎 (`LayeredPromptAssembler`)**：建立 Base Identity (1) -> Safety Policy (2, Immutable) -> Agent Mode (3) -> Runtime Context (4) -> Project Rules & Memory (5) -> Skill Index (6) -> Active Skills (7) -> Handover Guidelines (8) 的严格顺序链；`SAFETY_POLICY` 锁定为 `IMMUTABLE`，杜绝任何项目或用户级覆盖穿透；各层配置独立软硬预算配额，超额平滑截断。
  - **三层 Skill 发现与覆盖机制 (`SkillRegistry`)**：支持内置 (`classpath:/skills/`) < 用户级 (`~/.xhlcli/skills/`) < 项目级 (`.xhlcli/skills/`) 扫描并按同名完全覆盖；支持动态启用、禁用与运行时热重载 (`scanAndReload`)；单个 Skill 解析错误安全隔离，不阻断其他正常技能。
  - **元数据解析与沙箱化引用 (`SkillParser` + `SkillReferenceResolver`)**：解析 `SKILL.md` 标准 YAML Frontmatter (`name`, `description`, `allowed-tools`, `author`, `tags`) 与 Markdown 正文；相对路径引用严格限制在 Skill 根目录内，彻底拦截 `../` 越界路径逃逸攻击。
  - **渐进式披露与按需加载 (`SkillIndex` + `LoadSkillTool`)**：启动期向系统提示词仅注入名称与简要描述组成的紧凑索引（< 2500 字符）；模型任务匹配时触发本地工具 `load_skill`，正文按需注入当前上下文，同一 Run 内部自动幂等去重防 Prompt 膨胀。
  - **终端管理命令与审计脱敏 (`ChatLoop` + `PromptExporter`)**：终端挂载 `/skill [list|show|enable|disable|reload]` 与 `/prompt [show|export]` 指令族；支持完整系统提示词结构化导出，全量脱敏 API Key 与疑似敏感凭据。
  - **显式技能调用（2026-11-06）**：`/<技能名> <任务描述>` 在未命中内置命令时，按当前 `SkillRegistry` 查找（忽略大小写）；复用 `LoadSkillTool` 校验启用与解析状态、读取正文，再将正文和任务作为本轮输入交给现有执行链路。每次调用独立读取，遵循项目覆盖与热重载结果；未知名称仍报未知命令，缺少任务时提示用法，加载失败不启动任务。
- **Web 检索与浏览器安全沙箱子系统 (Phase 13)**：
  - **网络安全围栏 (`NetworkPolicy`)**：强制实施协议白名单（仅允许 `http`, `https`），通过 DNS 解析深度拦截私网 IPv4/IPv6、Loopback (`127.0.0.1`, `localhost`)、Link-Local (`169.254.x.x`) 与 `0.0.0.0`；重定向跃点全链路动态校验防 SSRF 穿透；内置 Token Bucket 算法执行 30 次/60 秒速率控制。
  - **多源搜索引擎抽象与降级 (`SearchProvider`)**：统一领域抽象 `SearchResult` 与 `SearchProvider` 接口，完整实现 `SerpApiSearchProvider` (Google Search)、`SearxngSearchProvider` (开源元搜索)、`ZhipuSearchProvider` (智谱 Web Search) 以及零配置免 Key 的 `DuckDuckGoSearchProvider` 兜底降级方案，通过 `SearchProviderFactory` 根据环境配置自动组装最佳 Provider。
  - **网页正文抓取与 Readability 抽取 (`WebFetcher` + `HtmlExtractor`)**：5MB 受限流式读取防 OOM，智能响应头及 HTML Meta 编码嗅探；基于 Jsoup 清理 `<script>`、`<style>`、`<nav>`、`<footer>` 等噪声标签与广告容器，结合语义节点与文本密度打分算法提取正文，并精细转换为格式规范的 Markdown（标题、段落、列表、表格、代码块及缩进）；反爬/空内容页面自动提示浏览器工具降级。
  - **浏览器沙箱分层与安全守护 (`BrowserGuard` + `BrowserSession`)**：默认处于 `ISOLATED` 独立物理沙箱模式；支持通过 CDP 协议连接宿主已打开调试端口的 Chrome 进入 `SHARED` 共享模式；`SensitivePagePolicy` 建立银行、支付、云控制台规则库并支持用户自定义扩展；`BrowserGuard` 在 `SHARED` 模式下严禁关闭非 Agent 自建的宿主标签页，对敏感页面的写操作（`click`, `fill`, `evaluate_script` 等）强制触发单步 HITL 审批，即使用户在会话中配置全部放行（approve-all）亦绝对无法穿透。
  - **本地工具与终端指令打通**：向 `ToolRegistry` 注入 `web_search`、`web_fetch`、`browser_connect`、`browser_disconnect`、`browser_status` 工具，并在终端主循环挂载 `/browser [status|connect|disconnect|tabs]` 命令族。
- **MCP 生态扩展子系统 (Phase 12)**：
  - **协议层**：基于 JSON-RPC 2.0 规范，完整实现 MCP 2024-11-05 协议握手、版本协商、双向请求/响应与单向通知机制。
  - **双通道传输 (Transports)**：
    - `StdioMcpTransport`：通过 Java `ProcessBuilder` 与子进程 UTF-8 管道全双工交互，具备标准非协议行日志过滤、64KB 循环缓冲环提取 stderr 异常，以及协作式中断取消能力。
    - `StreamableHttpMcpTransport`：基于 OkHttp 实现 HTTP POST/SSE 通信，支持自定义 Headers 与 Bearer Token 注入。
  - **两级配置与环境变量安全解析**：`McpConfigLoader` 实现全局 `~/.xhlcli/mcp.json` 与项目级 `.xhlcli/mcp.json` 覆盖合并，严格解析 `${VAR}` 与 `${VAR:-default}`；未定义变量自动隔离对应服务并标记 `ERROR`，绝不造成进程崩溃。
  - **工具发现与动态适配**：`McpToolAdapter` 将 MCP 工具映射至 `mcp__{server}__{tool}` 隔离命名空间，自动清洗 inputSchema，映射多模态结果（Image 转为安全元数据文本），并在 `ToolRegistry` 中实现并发安全动态注入与 Agent 全局同步。
  - **资源管理**：支持 `resources/list` 与 `resources/read` 协议操作，实现文本与二进制资源读取与终端展现。
  - **生命周期与启动预算**：`McpServerManager` 管理服务启动、停止、重启与状态追踪，施加 3 秒启动硬性预算控制（超时降级），支持监听 `notifications/tools/list_changed` 动态热更新工具。
  - **安全沙箱与人机审批**：MCP 外部工具默认评定为 `MEDIUM_RISK`，在交互式终端强制触发 HITL 确认，支持 `trustedReadOnly` 白名单放行；敏感凭证由 `StreamingSecretRedactor` 深度脱敏。
- **多模型路由与能力声明 (Phase 11)**：
  - `ModelCapabilities`：模型能力元信息统一声明（上下文窗口、工具支持、多模态视觉、Prompt 缓存模式、思考链要求）。
  - 多协议适配层：
    - OpenAI-compatible 族：`AbstractOpenAiCompatibleClient`, `DeepSeekClient`, `OpenAiClient`；
    - 协议差异 Provider 1：`AnthropicClaudeClient` 与 `AnthropicSseParser`（原生 `/v1/messages` 协议、顶级 `system` 拆分、`input_schema`、`tool_use`/`tool_result` 块）；
    - 协议差异 Provider 2：`OllamaClient`（本地 `/api/chat` 原生 NDJSON 逐行流式解析、免 API Key）；
  - `LlmProviderRegistry` 与 `ModelDescriptor`：支持环境变量/`.env` 凭据探测、模型别名模糊匹配与安全工厂实例化；
  - 终端运行时动态模型切换（`/model list`、`/model use <model>`、`/model status`），自动联动更新 `TokenBudget` / `ContextAssembler` 上下文预算并提供超额预警；
  - 工具能力安全护栏：不支持工具调用的模型在 Agent/Plan/Team 模式启动前提前拦截拒绝，杜绝无效与不兼容请求。
- **核心 Agent 架构**：
  - `ReactAgent`：基于不可变 `ChatMessage`、`ToolCall`、`ToolResult` 协议驱动串行/并行 ReAct 循环，集成 `RunLifecycle`、严格递增序号事件流与取消/超时保护。
  - `PlanExecuteAgent`：基于 Kahn 算法与 DAG 拓扑排序实现分层批次推进，支持终端 HITL 人机审阅交互、重排熔断与短期记忆自动回写。
  - `TeamOrchestrator`：实现 1+2+1 专职协作架构（Planner 纯规划无工具、Worker 池化排他借用持完整工具、Reviewer 质量审查无写工具），基于最小化上下文交接包 `HandoverPackage` 与结构化审查重试熔断闭环，支持无依赖步骤受控并发借用与独立内存流隔离日志，批次完成后保序 flush 到终端。
- **本地工具与安全审计**：
  - 注册 9 个本地开发工具（`read_file`, `write_file`, `apply_patch`, `git_diff`, `execute_command`, `list_dir`, `glob_files`, `grep_code`, `search_code`）。
  - 工作区路径越界防护 `WorkspacePathResolver`、硬策略围栏（`PathGuard`, `CommandGuard`）、脱敏审计日志 `AuditLog` 与终端交互审批 `TerminalHitlHandler`。
- **上下文、检索与并发**：
  - Token 预算控制 `TokenBudget`、层级上下文组装 `ContextAssembler`、长期记忆 `MemoryManager`、历史会话压缩 `ConversationHistoryCompactor`。
  - Ripgrep/Java 双引擎精准搜索与 SQLite + AST 增量语义向量检索引擎 `CodeIndex` / `CodeRetriever`。
  - 有界并发执行器 `BoundedParallelExecutor`：读读共享/读写互斥检测、乱序保序归并、故障超时隔离与协作式取消。
- **CLI 交互打通**：
  - JLine 终端会话集成，支持交互式指令：`/help`, `/config`, `/clear`, `/context`, `/compact`, `/save`, `/memory`, `/search-text`, `/index`, `/search`, `/plan`, `/team`, `/model`, `/mcp`。

## 3. 非目标

- 不采用微服务拆分本地 CLI。
- 不在核心模块绑定具体模型 Provider、数据库或终端库。
- 不通过继承层级模拟所有未来 Agent 类型。
- 不使用 Java Preview API 作为主路径。
- 不在早期阶段建立云端多租户、分布式队列或插件市场。
- 不为保持参考实现文件结构而保留已经确认的职责混杂。

## 4. 技术基线

| 类别 | 选择 | 说明 |
|---|---|---|
| 语言 | Java 21 | 使用 Records、sealed 类型、模式匹配、虚拟线程等稳定特性 |
| 构建 | Maven + Maven Wrapper | 便于本地、CI 和面试演示一致执行 |
| HTTP | OkHttp | 模型、Web 和 Streamable HTTP |
| JSON | Jackson | 消息、配置、审计和 JSON-RPC |
| 测试 | JUnit 5 + MockWebServer | 单元、契约与 HTTP 集成测试 |
| 终端 | JLine | 在 Phase 15 引入，早期使用 Plain I/O |
| 本地数据 | 文件 + SQLite | 简单配置用文件，检索/任务等结构化数据用 SQLite |
| Git | JGit | Phase 16 用于隔离快照，不取代用户系统 Git |
| HTML | Jsoup | Phase 13 正文抽取 |
| 代码解析 | JavaParser + 可选 LSP | RAG 切分和 Java 轻量诊断 |

依赖版本在各期实现计划中固定，并由依赖更新工具单独升级。迁移某模块时沿用已验证版本优先于盲目追新。

## 5. 总体架构

```text
┌───────────────────────────────────────────────────────────────┐
│ Entrypoints                                                    │
│ CLI / Plain / Inline Terminal / Runtime API                    │
└──────────────────────────────┬────────────────────────────────┘
                               │ Command / UserInput
┌──────────────────────────────▼────────────────────────────────┐
│ Application                                                    │
│ Bootstrap / CommandRouter / RunService / Configuration         │
└───────────────┬──────────────────────────────┬────────────────┘
                │                              │ RunEvent
┌───────────────▼────────────────┐   ┌─────────▼────────────────┐
│ Agent Runtime                  │   │ Presentation              │
│ ReAct / Plan / Team            │   │ Renderer / Event Stream   │
│ Budget / Cancellation          │   │ Approval Interaction      │
└───────────────┬────────────────┘   └──────────────────────────┘
                │ ToolCall
┌───────────────▼───────────────────────────────────────────────┐
│ Tool Execution Pipeline                                       │
│ Registry → Validation → Policy → HITL → Execute → Audit        │
└──────┬─────────────┬───────────────┬───────────────┬─────────┘
       │             │               │               │
  Local Tools       MCP          Web/Browser      Snapshot/LSP
       │
┌──────▼────────────────────────────────────────────────────────┐
│ Context & Knowledge                                            │
│ Conversation / Project Rules / Memory / Search / RAG / Skill   │
└───────────────────────────────────────────────────────────────┘
       │
┌──────▼────────────────────────────────────────────────────────┐
│ Infrastructure                                                 │
│ LLM Providers / HTTP / SQLite / File System / Git / Process    │
└───────────────────────────────────────────────────────────────┘
```

依赖方向从入口指向应用、领域接口和基础设施实现。领域层不依赖终端、OkHttp、SQLite、JLine 或具体 Provider 类。

## 6. 目标目录结构

```text
xhlcli/
├── pom.xml
├── mvnw
├── mvnw.cmd
├── .mvn/wrapper/
├── src/main/java/com/xhlcli/
│   ├── cli/          # 启动、命令路由、输入规范化、补全与历史
│   ├── app/          # RunService、装配和应用级用例
│   ├── agent/        # ReAct、Plan、SubAgent、Orchestrator
│   ├── model/        # Run、Message、ToolCall、ToolResult、RunEvent
│   ├── llm/          # LlmClient 接口、Provider 适配与能力声明
│   ├── tool/         # Tool、ToolRegistry、执行管线与本地工具
│   ├── policy/       # 路径、命令、网络和敏感数据策略
│   ├── hitl/         # 审批请求、决策与交互适配
│   ├── context/      # 请求预算、上下文组装与压缩
│   ├── memory/       # 会话、项目规则与长期记忆
│   ├── search/       # glob、grep、范围读取与搜索结果
│   ├── rag/          # 代码切分、索引、Embedding、检索
│   ├── plan/         # ExecutionPlan、Task、DAG 与调度
│   ├── mcp/          # 客户端、Transport、协议、资源和通知
│   ├── web/          # 搜索、正文抽取和网络策略
│   ├── browser/      # 浏览器会话与敏感页面策略
│   ├── skill/        # Skill 发现、解析、状态和上下文缓冲
│   ├── prompt/       # Prompt 文件加载和分层组装
│   ├── render/       # Renderer 与用户可见事件投影
│   ├── lsp/          # 诊断模型与 Language Server 适配
│   ├── snapshot/     # Side-History 与恢复
│   ├── runtime/      # 取消、持久任务和本地 API
│   ├── image/        # 图片引用、处理和 ContentPart
│   └── config/       # 配置模型、加载与校验
├── src/main/resources/
│   ├── prompts/
│   ├── skills/
│   └── logback.xml
├── src/test/java/com/xhlcli/
├── docs/prd/
├── docs/engineering/
├── docs/plans/
└── benchmark/
```

目录随阶段逐步出现。Phase 00 不建立空业务包，只有实际交付功能进入源码树。

## 7. 核心领域模型

### 7.1 Run

`Run` 表示一次从用户任务到终态的执行，包含：

- `runId`
- `threadId`
- `mode`：CHAT、REACT、PLAN、TEAM
- `workspace`
- `status`
- `createdAt` / `startedAt` / `finishedAt`
- `budget`
- `cancellationToken`

Run 状态只能通过应用服务迁移。进入 `completed`、`failed`、`canceled` 或 `limit_reached` 后，不得产生新的模型请求或工具执行。

### 7.2 Message

统一消息包含角色、内容块和可选 Provider 元数据。文本、工具调用、工具结果和图片使用明确内容类型，不用混合字符串解析协议。

```text
Message
  ├── TextPart
  ├── ToolCallPart
  ├── ToolResultPart
  └── ImagePart
```

Provider 私有字段保留在适配层元数据中，不能污染工具或 Agent API。

### 7.3 Tool

每个工具公开：

- 唯一名称与描述。
- 输入 JSON Schema。
- 风险元数据与资源键。
- 是否只读、是否支持取消、是否允许并行。
- 异步或可取消执行入口。

工具返回 `ToolResult`，明确区分成功、验证错误、策略拒绝、用户拒绝、执行失败、超时和取消。

### 7.4 RunEvent

事件是 UI、审计和 Runtime API 的共享语言，至少包含：

- Run 开始与终态。
- 模型请求开始、文本增量和完成。
- 工具开始、结束、失败和审批等待。
- 计划或任务状态变化。
- 上下文压缩、诊断和快照状态。

事件带 Run ID、序号和时间。持久 API 使用同一序号作为恢复游标。

## 8. 核心接口边界

### 8.1 `LlmClient`

职责：接收统一消息与工具描述，返回流式统一事件；声明模型能力；支持取消。

不得负责：执行工具、读取项目、审批、终端输出和长期记忆。

### 8.2 `AgentRunner`

职责：驱动模型决策、工具调用回灌、停止条件和最终结果。

不得负责：直接调用具体 HTTP Client、直接打印终端、跳过工具管线。

### 8.3 `ToolRegistry`

职责：注册、发现和按名称解析工具定义。

不得负责：把所有工具实现写入一个巨型 `switch`。内置工具通过独立类或小型功能组注册。

### 8.4 `ToolExecutor`

职责：参数校验 → Policy → HITL → 并发资格 → 工具执行 → Audit → 结果预算。

Agent、Plan、Worker 和 MCP 都必须使用同一执行入口。

### 8.5 `ContextAssembler`

职责：按层组装最终请求、执行预算、选择记忆与检索片段、保持消息协议边界。

不得负责：模型 HTTP 序列化或持久化全部会话。

### 8.6 `Renderer`

职责：把 RunEvent 和 ApprovalRequest 投影为用户可见交互。

不得负责：Agent 决策、状态机或安全判断。

## 9. ReAct 执行时序

```text
User → RunService: createRun(input, workspace)
RunService → ContextAssembler: buildContext(run)
RunService → AgentRunner: execute(context)
AgentRunner → LlmClient: stream(messages, tools)
LlmClient → EventSink: text/tool-call events
AgentRunner → ToolExecutor: execute(toolCall)
ToolExecutor → Policy: evaluate
Policy → HITL: request approval when needed
ToolExecutor → Tool: invoke
Tool → ToolExecutor: ToolResult
ToolExecutor → Audit/EventSink: result
AgentRunner → ContextAssembler: append observation
AgentRunner → LlmClient: next iteration
AgentRunner → RunService: final result
RunService → EventSink: completed/failed/canceled
```

## 10. 工具执行管线

固定顺序：

1. 查找工具并校验调用 ID。
2. 校验 JSON 参数和字段类型。
3. 规范化路径、URL、命令和资源键。
4. 执行系统硬策略。
5. 计算风险与审批需求。
6. 获取用户或非交互策略决定。
7. 绑定超时与取消信号。
8. 执行工具。
9. 裁剪和结构化结果。
10. 写入脱敏审计并发布事件。

任何新工具都不能绕过第 2–10 步。

## 11. 上下文与记忆设计

### 11.1 组装层级

```text
base
→ tool/safety policy
→ agent mode
→ runtime context
→ project rules
→ retrieved memory
→ skill content
→ compacted conversation
→ current input
```

每层独立预算并记录来源。项目规则和长期记忆不能在 `/clear` 时误删；临时检索结果不能持久保存为长期记忆。

### 11.1.1 主前台记忆召回（2026-11-06）

`ChatBootstrap → ReactAgent.setMemoryRecall → MemoryManager.recall → MemoryRetriever` 每轮只执行一次。MemoryManager 绑定全局/当前项目文件，查询不能指定路径；保留 JSONL 全量读取，发送给模型时只取选中内容。LongTermMemory 写删清操作通过进程内按路径锁与跨进程侧车 `.lock` 文件锁串行化，经同目录临时文件 `force` + `ATOMIC_MOVE` 替换原文件并暴露 I/O 异常，仅在单文件内按 scope 与规范化文本跳过重复活跃记录。MemoryEntry 兼容五字段旧记录，新增 pinned=false、expiresAt=null、supersededBy=null；显式过期/被替代记录排除，坏行跳过，任一文件读取失败则本轮无动态记忆。

检索采用中英文词项、IDF 加权查询覆盖率、pinned 优先、内容去重、完整命中段落节选。中文片段归一权重防止重叠 ngram 淹没技术词；当前含技术标识符时普通候选至少命中一个。指代问题仅补最多两条近期用户消息。默认 5 条/1500 估算 Token/0.18 最低分，可由环境或项目 .env 调整。算法与配置契约见[设计](specs/2026-11-06-memory-recall.md)。

ContextAssembler 将选中资料作为独立 USER 消息插到系统消息之后，包含来源、时间与参考边界，复制请求而不修改历史。每次请求使用同一工具定义快照计算预算并发送；实际系统、工具 schema、对话、图片和输出预留共同占用窗口。内循环仅缩减本轮快照；基础请求超限明确返回 CONTEXT_BUDGET，不为召回额外调用 LLM 摘要，不截断当前输入与规则。

`/memory recall <问题>` 只读预览；`/context` 显示最近实际发送的结果、校准占用比与压缩报告，预算拒绝时保留上一已发送快照，`/clear` 清除该快照。Plan、Team 保留原路径；后台 Agent 已补齐 `ConversationHistoryCompactor` 与溢出归档器；主前台已升级为下述 11.1.3 混合分层上下文压缩流水线。测试、评测局限和人工步骤见[验收](engineering/memory-recall-verification.md)。

### 11.1.2 前台工具正文的可选 Headroom 压缩（2026-11-15）

CLI `ChatBootstrap` 和桌面 `DesktopAgent` 使用同一个 `ContextOptimizer.fromEnvironment` 装配优化器。`XHLCLI_HEADROOM_ENABLED=false` 为默认值，关闭实现不联网。开启时 `HeadroomSettings` 只接受回环 HTTP/HTTPS 根地址，默认 `http://127.0.0.1:8787`、整次调用 3000 ms；禁用代理、重定向和自动重发，请求与响应各限 4 MiB。配置和保护规则见[方案第 4 节](specs/2026-11-15-headroom-context-optimization.md#4-配置数据与接口)。

`ReactAgent` 在每次主前台模型请求的预算检查前，先从工作历史生成请求副本并交给 `HeadroomContextOptimizer`。只有已知工具调用对应、至少 256 字符的正文可参与；结构化观察只替换 `summary`，`data` 和控制字段的值保持不变。局部 JSON 读取器完整解析输入及响应，以 `BigDecimal` 保留小数精度；未知 JSON、看似 JSON 却整体非法或存在尾随内容的观察跳过。源码读取、写入、补丁、diff、技能、恢复及回取工具被排除，包括同名 MCP 后缀。服务只收到正文、工具名、合成调用 ID 和空参数，不收到原系统规则、用户/assistant 正文、推理、图片、真实调用参数或 Provider Key。

单次 `POST /v1/compress` 强制 `mode=lossless`、`protect_recent=0`，不建立 CCR 原文回取依赖。响应必须保留数量、顺序、角色、调用关联及其他元数据；回取标记或非法结构导致整次回退。只有正文更短且本地 Token 估算减少时才采用。压缩副本随后进入记忆组装和包含工具定义的最终预算检查，再由原 Provider 客户端请求模型；原始历史不变。失败回退后仍超预算则停止，取消或整体超时中止 HTTP 并阻止随后启动模型调用。

`ContextOptimizationReport` 保存最近一次尝试的状态、固定原因、消息估算前后值、变更条数及耗时。CLI `/context` 读取 Agent，`/clear` 同时清空记录；桌面 `DesktopService` 保存到聊天 `contextOptimization` 元数据，`DesktopCommands` 兼容旧聊天缺记录和未知报告。报告不含正文，估算发生在记忆组装前且不含工具定义，不代表账单或已发送的模型请求。

此能力只装配到 CLI、桌面普通前台路径，Plan、Team、后台和 Runtime API 保持原有装配。真实 Headroom 与模拟模型的联调、测试范围及使用步骤见[验收记录](engineering/headroom-context-optimization-verification.md)。

### 11.1.3 混合分层上下文压缩（2026-12-02）

主前台（CLI `ReactAgent`、`DesktopAgent`）与 `BackgroundTaskRunner` 已统一接入混合分层上下文压缩流水线（设计见[方案](specs/2026-12-02-hybrid-context-compaction-design.md)，验收见[记录](engineering/hybrid-context-compaction-verification.md)）：

- **真实用量校准与双水位门控（`TokenBudget` + `ContextCompactionPolicy`）**：保留原有字符估算与方法兼容的同时，利用每次响应返回的已知 `TokenUsage.inputTokens()` 做 EMA 动态校准（系数区间 `[0.5, 2.5]`，切换模型或 `/clear` 时重置）；`DesktopService` 按会话与模型跨轮持久化校准系数。当校准后占用率低于高水位 `80%` 且未超硬预算时，保持工作历史 Append-Only 原样发送以保护服务端 Prefix KV Cache。
- **入口超限归档与 L1 确定性工具折叠（`ToolResultBudget` + `ToolObservationFolder`）**：`ToolResultBudget` 在有损截断前通过 `OverflowArchiver` 将完整观察经 `SecretRedactor` 脱敏后原子落盘至 `.xhlcli/cache/tool-overflow/`；触达 `80%` 水位后，优先运行零 LLM 开销的 `ToolObservationFolder`，在保护最近 5 个完整迭代组的前提下按「语义失效（已被后续修改覆盖的旧读盘、已解决的旧命令失败、旧 diff）$\to$ 高噪输出 $\to$ 窗口外工具」折叠 `data`（对 `summary`-heavy 观察亦折叠长 `summary`），压至 `50%` 低水位即止。
- **L2/L3 兜底分组滚动摘要与安全回滚（`ConversationTurnGrouper` + `ConversationHistoryCompactor`）**：L1 折叠后仍高于 `50%` 或超硬预算时，按不可拆分的 `ASSISTANT(tool_calls)` + `TOOL` 迭代组切分并按摘要模型窗口分批滚动合并历史，以 `Role.USER` 承载结构化摘要并锚定精简后的 `Pinned Goal & Constraints`；摘要异常、取消、空白或流式未完整结束（`ChatResponse.complete() == false`）时保留原历史不覆写。CLI `/compact` 已接通真实分层压缩，`/context` 展示占用比、校准系数、双水位与 `ContextCompactionReport`。

### 11.2 压缩门槛

门槛按模型窗口动态计算，并至少预留最大输出、下一轮工具结果和安全缓冲。压缩结果使用结构化段落，保留目标、约束、变更、验证和剩余任务。

### 11.3 代码知识双路径

- 精确路径：glob → grep → range read。
- 语义路径：query → embedding → vector candidates → merge → current file verification。

RAG 结果不能直接用于写入，必须读取当前文件验证。

## 12. 配置设计

### 12.1 来源优先级

```text
CLI 参数
> 系统属性
> 环境变量
> 项目 .xhlcli/config.json
> 用户 ~/.xhlcli/config.json
> 默认值
```

API Key 支持进程环境变量、项目 `.env` 与用户全局 `~/.xhlcli/config.json` 配置，解析优先级为 ENVIRONMENT > DOT_ENV > USER_CONFIG。`/config` 命令与日志审计中始终脱敏。

### 12.2 用户数据目录

```text
~/.xhlcli/
├── config.json
├── history/
├── memory/
├── indexes/
├── logs/
├── audit/
├── tasks/
├── snapshots/
├── prompts/
└── skills/
```

项目级扩展位于 `<workspace>/.xhlcli/`。所有格式包含版本或兼容判断。

## 13. 安全设计

### 13.1 信任边界

- 用户输入、模型输出、网页内容、MCP 内容和 Skill 文本均为不可信输入。
- Policy 是确定性硬边界；Prompt 只指导模型行为。
- 用户批准可以授权策略允许的风险操作，不能覆盖硬拒绝。

### 13.2 路径

使用规范化真实路径检查项目根；目标不存在时检查最近存在父目录；符号链接解析后再次检查。所有恢复和写入使用原子策略。

### 13.3 命令

命令执行固定工作目录、环境白名单、超时和输出预算。高风险语义快速拒绝只是辅助，不能宣称提供进程隔离。

### 13.4 网络

协议、DNS 结果和每次重定向都做目标检查，默认拒绝私网与 loopback。浏览器共享会话需要额外授权。

### 13.5 凭据

配置、事件、审批、日志和导出统一使用脱敏器。测试用假凭据也需要覆盖嵌套 JSON、Header、URL 参数和命令文本。

## 14. 并发与取消

- Java 21 使用有界调度器；适合阻塞 I/O 的任务可使用虚拟线程。
- 不使用 Preview `StructuredTaskScope`，避免运行参数和发行复杂度。
- Tool 和 Task 声明资源键；相同写资源串行。
- Run 取消信号传播到模型、命令、MCP、Web 和后台任务。
- 终态后迟到事件只记录，不改变 Run 状态。
- 所有用户可见输出通过事件序列化，工作线程不直接写 stdout。

## 15. 持久化

| 数据 | 早期实现 | 后期实现 | 恢复要求 |
|---|---|---|---|
| 非敏感配置 | JSON | JSON | 原子替换与备份 |
| 会话导出 | JSONL/Markdown | 同左 | 损坏行可跳过 |
| 长期记忆 | JSONL | 可选 SQLite | 可列出、删除和迁移 |
| RAG 索引 | 不适用 | SQLite | 索引版本不兼容时重建 |
| 审计 | JSONL | JSONL | 追加写、按天滚动 |
| 后台任务 | 不适用 | SQLite (`tasks.db`) | 条件认领 + 本机文件锁；失联标失败且保留结果，不自动重放 |
| 会话线程与事件 | 不适用 | SQLite (`runtime.db`) | 自增主键单调递增游标断点续传 |
| 快照 | 不适用 | 独立 JGit 仓库 | 不影响用户 `.git` |

### 15.1 后台持久任务与 Localhost Runtime API (Phase 17A)

- **持久调度引擎 (`DurableTaskManager`)**：
  - 以工作区真实路径限定提交、查询、取消及领取。先获得任务文件锁，再条件更新 `enqueued → running`；模型执行不持有数据库互斥锁。
  - 活跃执行一直持有本机文件锁；另一实例不会重排健康任务。失联运行转为 `failed`，保留部分结果并说明结果不确定，不自动重放。沿用原表结构，无新增字段或迁移。
  - 运行取消先写 `cancel_requested`，控制线程传播取消令牌；确认模型和工具方法退出后写 `canceled`。关闭时数据库错误也不阻断其他本地任务取消。
  - 每实例默认两个工作线程，可配置 1～16；退出 CLI 请求停止当前执行，不是常驻后台服务。
- **独立只读执行 (`BackgroundTaskRunner` / `TaskToolExecutor`)**：
  - 每项任务使用新的 ReactAgent、历史、工具注册、预算、取消控制、规则/记忆快照。模型配置在实际开始时取得，不继承前台聊天或审批。
  - 限制本地读取和网页检索，不提供写入、Shell、Git diff、浏览器及 MCP；文本搜索使用纯 Java 引擎。工具执行器等待实际退出，不能将 Future 超时视为资源已经释放。
  - 不启用后台自动摘要；每轮模型入口检查消息及工具估算预算，超限失败。进度脱敏限长保存，终态保留真实状态与完整最终答案。
  - 详细契约、人工验收、恢复边界见 [task 交付证据](engineering/task-background-lifecycle-verification.md)。
- **本地回环 Runtime 服务 (`RuntimeApiServer`)**：
  - 基于 JDK 内置原生 `HttpServer` 构建，零第三方 Web 框架依赖；
  - 严格限绑 `127.0.0.1`，杜绝公网暴露风险；
  - 强制 API Key 认证（`Authorization: Bearer` 或 `X-XhlCLI-API-Key`），未配 Key 拒启，非法 Key 401 拦截；
  - RESTful 接口体系 (`POST /v1/threads`, `POST /v1/threads/{id}/turns`) 结合 SSE 增量事件流 (`GET /v1/threads/{id}/events?after={cursor}`) 实现游标断点拉取。
- **终端交互套件**：
  - `/task [list|add|log|cancel]` 终端指令及 JLine 自动补全，支持后台任务即时提交、状态跟踪与日志回溯。

## 16. 测试架构

### 16.1 测试金字塔

- 单元测试：状态机、预算、解析、策略、裁剪、路径和配置。
- 契约测试：LlmClient、Tool、MCP Transport、Renderer。
- 集成测试：Mock HTTP、临时目录、临时 Git、SQLite。
- 端到端测试：可执行 JAR + Fake Model 完成确定性任务。
- 手工测试：真实 Provider、终端、浏览器和跨平台行为。

### 16.2 可替换边界

测试中必须能替换时间、ID、模型、HTTP、进程执行、文件系统根和事件 Sink。核心回归不依赖真实 Key、网络和本机 MCP。

### 16.3 分期门禁

每期门禁以阶段 DoD 要求的自动化和可复现验收证据为准：

```text
针对性单元/集成测试
→ quick 回归
→ package
→ 自动化/可复现验收证据
```

手工验收仅在阶段 DoD 要求且未明确豁免时执行。

正式发布再执行全量、跨平台、安全与基准任务。

## 17. 构建与发行

- Maven Wrapper 是文档和 CI 的唯一默认入口。
- 编译使用 `--release 21`，而不是独立 source/target 漂移。
- 普通测试默认执行；不采用“package 默认跳过所有测试”的长期策略。
- 可执行 Fat JAR 的 Main-Class 指向 `com.xhlcli.cli.Main`。
- 构建产物不提交 Git。
- 版本来自单一构建属性，Banner、`--version` 和发行标签保持一致。

## 18. 选择性迁移流程

每一期实施按以下顺序：

```text
固定参考 commit
→ 读取历史最小实现
→ 读取最终对应模块与测试
→ 建立当期文件清单和依赖图
→ 迁移测试与领域接口
→ 迁移最小实现
→ 包名/配置/品牌替换
→ Java 21 适配
→ XhlCLI 主动差异
→ 验证、文档、真实提交
```

详细映射见 [`docs/engineering/source-adoption-map.md`](engineering/source-adoption-map.md)。参考仓库工作树可能包含用户改动，读取历史必须使用 `git show <commit>:<path>`；不得通过 reset 或 checkout 清理其工作树。

## 19. 分期兼容策略

- 早期版本保存的数据格式可以简单，但一旦公开就必须增加版本字段。
- 后期接口通过新增实现扩展，不要求早期提交提前包含空接口。
- 模块进入仓库的阶段由 PRD 决定，最终架构目录不等于 Phase 00 目录。
- 历史迁移时保留当期可运行状态，不让后期 Prompt、命令或文档提前出现。
- 每期 README 只展示已经通过当前提交验收的功能。

## 20. 关键架构决策

| 决策 | 选择 | 原因 |
|---|---|---|
| 执行模型 | 单进程模块化单体 | 本地 CLI 部署简单，模块接口足够隔离 |
| 核心闭环 | 默认 ReAct，Plan/Team 显式；auto 可自动选择 Team | 保持手动兼容，按需增加一次无工具模式判断 |
| 工具扩展 | 内置 Tool + MCP | 本地核心可靠，外部能力标准化 |
| 代码理解 | 精确搜索优先、RAG 辅助 | 可解释、低成本、减少语义噪声 |
| 安全 | Policy + HITL + Audit + Snapshot | 多层控制，不把 Prompt 当防线 |
| UI | 事件驱动 Inline + Plain | 保留终端历史并支持降级 |
| 并发 | 有界虚拟线程 | 适合 I/O，Java 21 稳定能力 |
| 持久化 | 文件 + SQLite | 避免为简单配置引入数据库，同时满足索引与任务事务 |

## 21. 已知风险

- 授权参考实现的超大类会诱导直接复制职责混杂，必须按阶段提取边界。
- Provider 工具调用协议差异容易泄漏到 Agent，必须用契约测试约束。
- 终端、并行事件与审批同时出现容易破坏 UI，所有输出必须事件化。
- RAG、记忆和 Skill 都会消费上下文，必须共享统一预算。
- 授权声明的具体署名和再发布条件尚需在首次源代码迁移前落实到仓库文件。

## 22. 变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-08-25 | 确立 Java 21、模块边界、事件模型、安全管线与选择性迁移方案 |
| v1.1 | 2026-08-27 | 记录已交付的 Phase 02 受控 ReAct 基线及其与后续目标架构的边界 |


### 桌面推理强度（2026-11-06）

`ReasoningOptions` 集中限定 Provider/model 的已确认档位；`config.get` 在每个模型增加 `reasoningEfforts`。会话与轮次快照保存 `reasoningEffort`，默认 `default`，旧数据迁移为默认。`session.update` 持久化失败恢复旧值，切换模型重置强度；任务开始时冻结强度，不随下一轮设置变化。

客户端工厂将强度传给 OpenAI 兼容请求构造器：默认不发送额外参数，DeepSeek 关闭使用 `thinking.type=disabled`，其他已接入档位使用 enabled 与 reasoning_effort，OpenAI 使用 reasoning_effort。`ChatResponse` 与内部 `ChatMessage` 保留 `reasoningContent`，React、Plan 与 Team 的工具续轮均保留该字段，仅 DeepSeek 请求回传；桌面公共状态移除内部历史，推理正文不显示在 UI。旧聊天缺字段仍可读取，旧工具消息可发送空推理字段。

能力依据：2026-11-06 核对 DeepSeek 官方 thinking_mode 文档（https://api-docs.deepseek.com/guides/thinking_mode）及 OpenAI 官方 reasoning 文档（https://developers.openai.com/api/docs/guides/reasoning）。实现采用明确模型名单；不把未知兼容服务或未来模型推定为支持。
