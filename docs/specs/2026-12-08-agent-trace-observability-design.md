# Agent 执行轨迹与 `/trace` 可观测性技术设计（Spec）

> 文档状态：`IMPLEMENTED`（已实现并通过离线自动化与独立代码审查验证，成立部分已同步至 `docs/TECH_DESIGN.md`）
> 日期：2026-12-08
> 对应需求：[agent-trace-observability.md](../prd/agent-trace-observability.md)

## 1. 总体方案与设计取舍

### 1.1 双轨本地存储（推荐方案 vs 单文件方案）
- **采用方案**：SQLite 索引库（`<traceDir>/index.db`）+ 单次运行 JSONL 正文文件（`<traceDir>/runs/<runId>.jsonl`）。
  - **优点**：`/trace list` 与 `/trace show` 仅查 SQLite，毫秒级返回且不受大输出拖慢；`/trace step <n>` 按行号/Span ID 懒加载正文；复用项目既有 `sqlite-jdbc` 与 `jackson-databind`，**零新增运行时依赖**。
  - **取舍**：需维护 SQLite 与 JSONL 文件的清理一致性（删除 Run 时同时删表记录与对应 `.jsonl` 文件）。
- **备选方案（未采用）**：每次 Run 存一个大 JSON 文件。随着单轮工具输出增至数百 KB，列表扫描需逐文件解析，性能随历史增长线性劣化。

### 1.2 异步单线程写盘与主循环隔离
- 借鉴既有 `SnapshotService` 的异步写盘 + `awaitIdle()` 模式：`TraceStore` 内部维护单线程守护执行器 `xhlcli-trace-writer` 与有界队列（容量 2048，满载时丢弃非关键载荷并递增丢弃计数而非阻塞调用线程）。
- 在读取轨迹（`/trace` 或桌面 RPC）以及应用 `close()` 前调用 `awaitFlush(Duration)` 排空待写任务，保证“刚跑完立刻 `/trace`”立即可见。
- 写盘发生 `IOException` / `SQLException` 时捕获记录告警，不向 Agent 主循环抛出未受检异常。

## 2. 核心模块划分

### 2.1 新建 `com.xhlcli.trace` 包
| 类名 | 职责 |
|---|---|
| `TraceRun` | 不可变 Run 元数据 record（`runId`, `sessionId`, `turnId`, `mode`, `model`, `workspace`, `goalSummary`, `status`, `startedAt`, `finishedAt`, `durationMs`, `inputTokens`, `outputTokens`, `tokensKnown`, `iterations`, `toolCallCount`, `errorSummary`） |
| `TraceSpan` | 不可变 Span 索引 record（`spanId`, `runId`, `parentSpanId`, `sequence`, `iteration`, `kind`, `name`, `status`, `startedAt`, `durationMs`, `ttftMs`, `inputTokens`, `outputTokens`, `tokensKnown`, `summary`, `payloadRef`） |
| `TracePayload` | JSONL 步级载荷 record（上下文摘要、显式推理 `reasoningContent`、模型说明文本、工具调用参数、策略/审批结果、工具输出摘要与有界原文、截断标志） |
| `TraceStepDetail` | 面向 CLI 与桌面端 L2 显微镜的聚合视图，按单步汇总 4 问字段（`context`, `decision`, `observations`, `nextReaction`） |
| `TraceContext` | 基于 `ThreadLocal` 的轻量上下文传播器（`runId`, `spanId`, `iteration`），供 `DefaultToolExecutor` 与 `AuditLog` 关联读取，同时支持显式捕获与跨线程传递 |
| `TraceRecorder` | 录制接口（提供 `NO_OP` 空实现，保证所有既有构造与测试零破坏），由 `DefaultTraceRecorder` 对接 `TraceStore` |
| `TraceStore` | 双轨 SQLite + JSONL 持久层，负责建表、异步写入、`awaitFlush`、查询列表/时间线/单步详情、按天/数量清理与安全脱敏 |
| `TraceFormatter` | CLI 文本渲染器，输出紧凑的 L0 列表、L1 时间线树、L2 四问显微镜（默认折叠，`--raw`/`--prompt` 展开） |
| `TraceExporter` | 二次脱敏导出器，生成 Markdown 或 JSON 复现报告并安全写入 `<workspace>/.evidence/trace-<runId>.(md|json)` |

### 2.2 数据表与文件路径约定
- 默认目录：`~/.xhlcli/traces`（支持 `-Dxhlcli.trace.dir`、环境变量 `XHLCLI_TRACE_DIR` 与桌面端注入 `home.resolve(".xhlcli/traces")`）。
- `index.db` 表结构：
  - `trace_runs`：主键 `run_id`，索引 `idx_trace_runs_workspace_time(workspace, started_at DESC)`、`idx_trace_runs_session_turn(session_id, turn_id)`。
  - `trace_spans`：主键 `span_id`，索引 `idx_trace_spans_run_seq(run_id, sequence ASC)`。
- `runs/<runId>.jsonl`：仅允许匹配 `^[A-Za-z0-9._-]{1,128}$` 的 `runId` 作为文件名，杜绝路径穿越；POSIX 环境下设为 `0600`。
- 脱敏规则：所有字符串在落盘前统一经过调用方传入的脱敏器（`SecretRedactor.redact`）以及 `PromptExporter.redactSensitive` 正则二次过滤；单个文本载荷上限 64KB（超长保留截断标记与 `originalChars`）；图片仅记录数量与元数据摘要。

## 3. 既有引擎接入点

1. **`AuditLog` 与 `DefaultToolExecutor`**：
   - `AuditLog.AuditEntry` 增加可选字段 `String runId, String spanId`（保留原 7 参重载构造及静态工厂兼容既有调用与测试）。
   - `DefaultToolExecutor.recordAudit` 自动读取 `TraceContext.current()` 填入 `runId` / `spanId`；并记录本次工具审批人（`none` / `policy` / `hitl`）供外层 `TraceRecorder` 使用。
2. **`ReactAgent`**：
   - 新增可选 `setTraceRecorder(TraceRecorder)`（默认 `TraceRecorder.NO_OP`）。
   - 每轮运行：记录 `Run` 启动与结束；每次迭代记录 `CONTEXT` Span（预算、校准系数、召回记忆、压缩状态、消息构成摘要）、`ITERATION` Span、`LLM` Span（首字 `TextDelta` 计算 `ttftMs`、总耗时、`TokenUsage`、`reasoningContent`、模型说明与请求的 `ToolCall`s）、并在 `TraceContext` 作用域内执行每个工具记录 `TOOL` Span（入参、状态、耗时、输出摘要、截断前后信息）。
   - 并发执行路径（`BoundedParallelExecutor`）将父 `runId` 与迭代 `spanId` 显式传入子任务线程，避免 `ThreadLocal` 在线程池中丢失。
3. **`PlanExecuteAgent` 与 `TeamOrchestrator`**：
   - 新增可选 `setTraceRecorder(TraceRecorder)`；在父 Run 下为每个计划步骤或 Team 角色（`Planner` / `Worker` / `Reviewer`）记录 `SUBAGENT` Span，并透传 `parentSpanId`。
4. **CLI 接入（`ChatBootstrap` / `ChatCommand` / `ChatCommandParser` / `ChatLoop` / `TerminalCompleter` / `PlainRunRenderer` / `InlineTerminalRenderer`）**：
   - 新增 `ChatCommand.TRACE`，解析 `/trace` 及其子命令；在 `ChatBootstrap` 装配 `TraceStore` 与 `TraceRecorder` 并于退出时关闭排空；在 `ChatLoop` 中当 Run 终态为 `FAILED` / `LIMIT_REACHED` 时输出一行 `/trace` 查看提示。

## 4. 桌面端 RPC 契约与 UI 设计

### 4.1 私有 JSONL stdio RPC 契约（`DesktopService` + `desktop/electron/main.cjs`）
`main.cjs` 白名单新增：`traces.list`、`traces.get`、`traces.step`、`traces.export`。

| 方法 | 请求参数 | 返回结构 |
|---|---|---|
| `traces.list` | `{ projectId?, sessionId?, failedOnly?: boolean, limit?: number }` | `{ runs: TraceRun[] }` |
| `traces.get` | `{ runId?, sessionId?, turnId? }` | `{ found: boolean, run?: TraceRun, spans?: TraceSpan[], steps?: StepSummary[] }` |
| `traces.step` | `{ runId: string, stepNumber: number, includeRaw?: boolean }` | `TraceStepDetail`（包含 `context`, `decision`, `observations`, `nextReaction`） |
| `traces.export` | `{ runId: string, sessionId?, format?: "md"\|"json" }` | `{ ok: true, path: string, bytes: number }` |

- `DesktopService` 在 `turn` 完成时将 `traceRunId` 持久化到 `state.json` 的 `turn` 节点中；历史未记录 `traceRunId` 的旧轮次查询返回 `{ found: false }`，前端优雅展示空态，不抛错。
- `DesktopCommands` 同步新增 `/trace` 本地命令，便于在桌面输入框直接查看最近轨迹摘要。

### 4.2 桌面端 UI 视觉与交互规范（遵循 `DESIGN.md`）
- **右侧可调宽检查面板（`desktop/src/trace-panel.jsx` + `trace-panel.css`）**：沿用 `DiffReviewPanel` 的右侧抽屉结构与 `标准 / 加宽 / 全屏` 切换、浅灰底/白卡片/细灰分隔线与 `#1767b3` 蓝色选中态；打开轨迹面板时自动收起 Diff 面板，反之亦然，避免双右侧栏挤压聊天区。
- **双入口**：
  1. 单轮消息底部操作栏新增「查看轨迹」按钮（异常终态高亮警示色），直达该轮 L1 时间线。
  2. 聊天顶栏新增「执行轨迹」按钮，打开当前工作区 L0 历史列表（支持「全部 / 仅失败」切换）。
- **单步四问显微镜（L2）**：点击任意步骤切换四段清晰卡片（上下文构成 / 模型思考与决策 / 工具执行与返回 / 下一步动作），长输出默认折叠并支持按需加载原始脱敏内容，提供导出 Markdown/JSON 按钮与导出结果提示。

## 5. 潜在边界条件与失败模式
1. **并发工具调用线程切换**：`BoundedParallelExecutor` 在工作线程中执行工具，若仅靠 `ThreadLocal` 而不显式捕获上下文，会导致 `AuditLog` 与 `TOOL` Span 丢失 `runId`/`spanId`。解决方案：在提交并发任务前显式捕获 `TraceContext.Snapshot` 并在子线程 `try-finally` 恢复清理。
2. **异步写盘与即时读取竞态**：Run 结束瞬间用户或测试立即查 `/trace`，若队列尚未写完可能查不到终态。解决方案：`TraceStore` 所有读操作入口先调用 `awaitFlush(Duration.ofSeconds(3))`。
3. **超大输出与磁盘膨胀**：单次 `grep` 或编译报错可能返回数百 KB。解决方案：Payload 文本字段严格截断至 64KB 并记录 `originalChars`，默认清理 14 天前或超出 200 条的历史轨迹。
4. **旧会话升级兼容**：旧版 `state.json` 中 `turn` 无 `traceRunId`、`audit-*.jsonl` 无 `runId`/`spanId`。解决方案：全部反序列化使用可选字段与 `ignoreUnknown = true`，UI 对 `found: false` 显示温和提示。
