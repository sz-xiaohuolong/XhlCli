# 多 Agent 最小化评估技术方案（Spec）

状态：`IMPLEMENTED`（范围以 [PRD](../prd/multi-agent-minimal-evaluation.md) 为准；验收与真实对照数据见[验收报告](../engineering/multi-agent-minimal-evaluation-verification.md)）。

## 1. 设计原则

1. **只补观测，不改原有业务语义**：`SubAgent` 的工具权限隔离、`clearHistory()` 时机、`TeamOrchestrator` 的 DAG 调度与重规划规则保持不变；默认构造重载仍为 2 Worker。
2. **诚实计量，不伪造数据**：与 `ReactAgent` 对齐，仅当一次角色/整轮运行中所有真实 LLM 响应均返回 `TokenUsage.known() == true` 时才声明 `known = true`；若出现未回报用量的调用，保留调用次数和耗时，但将 `TokenUsage` 标为 `unknown`（在 OpenAI 兼容真实流式评测请求中注入 `stream_options.include_usage=true` 以确保服务端回报用量）。
3. **客观验证优先**：每道评测题均在独立临时目录执行，验证逻辑为确定性代码断言（解析产出 JSON/属性/文本或调用 `javac`+`java` 运行微型测试），杜绝模型自评。

## 2. 核心数据结构与接口契约

### 2.1 `com.xhlcli.team.TeamRunMetrics`（新增）
- `record RoleMetrics(int calls, TokenUsage usage, long durationMs)`：
  - `RoleMetrics.empty()`：`calls=0, usage=new TokenUsage(0, 0, true), durationMs=0`。
  - `RoleMetrics.combine(RoleMetrics other)`：累加 `calls` 与 `durationMs`；双方 `usage.known()` 均为 `true` 时累加输入/输出 Token，否则返回 `TokenUsage.unknown()`。
- `record TeamRunMetrics(...)`：
  - 字段：`String runId`, `RunStatus status`, `int workerPoolSize`, `long wallClockMs`, `RoleMetrics planner`, `RoleMetrics worker`, `RoleMetrics reviewer`, `int totalSteps`, `int completedSteps`, `int failedSteps`, `int skippedSteps`, `int retryCount`, `int replanCount`。
  - 衍生方法：`TokenUsage totalUsage()`（按 `planner.combine(worker).combine(reviewer)` 计算，若总 `calls == 0` 返回 `TokenUsage.unknown()`）、`int totalLlmCalls()`。

### 2.2 `com.xhlcli.team.SubAgent` 改造
- `execute(...)` 入口重置本轮计量字段；每次 `llmClient.stream(...)` 前后使用 `System.nanoTime()` 记录耗时，并累加 `response.usage()` 与调用次数（即使中途异常或取消，已发生调用的计量仍保留）。
- 新增线程安全方法 `public synchronized TeamRunMetrics.RoleMetrics lastExecutionMetrics()`。

### 2.3 `com.xhlcli.team.TeamOrchestrator` 改造
- 新增构造重载，增加 `int workerPoolSize` 参数（`Math.max(1, workerPoolSize)`）；原有 4 个构造重载委托默认值 `DEFAULT_WORKER_POOL_SIZE = 2`。
- `RunState` 内部新增线程安全的按角色累加器（同步合并 `planner`/`worker`/`reviewer` 的 `RoleMetrics`），在以下位置采集：
  1. 第一阶段初始规划 `planner.execute(...)` 之后；
  2. `runStep` 每次 `worker.execute(...)` 之后；
  3. `runStep` 每次 `reviewer.review(...)` 之后（自动覆盖串行 `reviewer` 与并发 `localReviewer`）；
  4. `attemptReplan` 每次 `planner.execute(...)` 之后。
- `executeRun` 起止记录 `System.nanoTime()` 得到 `wallClockMs`，构建 `TeamRunMetrics` 存入 `private volatile TeamRunMetrics lastRunMetrics`，提供 `public TeamRunMetrics lastRunMetrics()`。
- 所有 `RunResult` 返回处改用真实 `metrics.totalUsage()` 和 `metrics.totalLlmCalls()`（早退/空输入仍为 0 次调用、`TokenUsage.unknown()`）。
- `buildFinalDashboard` 尾部附加一行精简统计：`耗时`、`LLM 调用次数`、`总 Token` 及 `Planner / Worker / Reviewer` 分角色明细。

## 3. 最小化三组对照评测模块（`com.xhlcli.team.eval`）

| 类 | 职责 |
|---|---|
| `EvalTask` | 评测任务定义（`id`, `title`, `category`, `prompt`, `setup(Path workspace)`, `verify(Path workspace)`）。`Category` 枚举：`SIMPLE`、`SERIAL_DEPS`、`PARALLEL_BRANCHES`。 |
| `MinimalEvalSuite` | 6 道确定性本地工程任务：`T1_SIMPLE_FIX`、`T2_MULTI_FILE_SPEC`、`T3_PARALLEL_AUDIT`、`T4_PARALLEL_REFACTOR`、`T5_CODE_AND_TEST`、`T6_DIAMOND_SYNTHESIS`。 |
| `TeamEvalRunner` | 在独立临时工作区为每题依次运行 `REACT_SINGLE`、`TEAM_SERIAL_1W`、`TEAM_PARALLEL_2W`，使用统一受控本地工具集（非 Java 题注册 6 个文件/搜索工具；仅 `T5_CODE_AND_TEST` 追加注册受白名单限制的 `execute_command`，全程启用 `CommandGuard` 与目录级 `PathGuard`），汇总生成 `EvalReport`。 |
| `EvalReport` | 不可变报告模型，支持导出 `report.json` 与 `summary.md`。指标包括：完成率（客观通过数/总题数）、总/平均/单次成功 Token 成本、按角色 Token 拆分、总耗时/平均耗时、`TEAM_SERIAL_1W / TEAM_PARALLEL_2W` 全集与并行题子集加速比、以及 `runStatus==COMPLETED && !objectivePassed` 伪完成计数。 |
| `TeamEvalMain` | 命令行入口，支持 `--mode mock|real`、`--tasks <逗号分隔ID>`、`--output <目录>`、`--reasoning none|default`、`--project <路径>`。`real` 模式复用 `ChatConfigLoader` 与 `LlmProviderRegistry` 加载用户既有配置，对 OpenAI 兼容流式客户端自动注入 `stream_options.include_usage=true` 以确保拿到服务端精确 Token，且不落盘任何凭据。 |

### 3.1 包装脚本
- `scripts/team_minimal_eval.py`：封装 JAR 检查与 `java -cp target/xhlcli-1.0.1.jar com.xhlcli.team.eval.TeamEvalMain ...`，提供友好的中文参数说明与输出路径提示。

## 4. 风险与应对
- **真实模型不稳定或单题超时**：为每次运行设置独立 `CancellationToken` 与单题超时（默认 180 秒），失败/超时记录如实写入报告而不中断后续题目。
- **并发写冲突**：在 `T3`/`T4`/`T6` 中，独立分支目标文件分离，便于观测 2-Worker 并行收益；若模型规划失误导致写坏文件，客观断言会直接抓出失败。
- **凭据安全**：`report.json` 和 `summary.md` 只记录 `provider`、`model`、`reasoning`、指标与验证摘要，不写入任何 API Key、请求头或环境变量。
