# Phase 20 技术设计：基于 Reflexion 的跨任务异步反思与情景记忆避坑闭环

- **状态**：`APPROVED`（2026-12-16）
- **关联需求**：[`docs/prd/phase-20-verification-repair.md`](../prd/phase-20-verification-repair.md)
- **影响范围**：新增 `com.xhlcli.reflexion` 包；轻度集成 `ReactAgent`、`ContextAssembler`、`ChatBootstrap`、`ChatLoop`、`ChatCommand`、`ChatCommandParser`、`TerminalCompleter`、`DesktopAgent`、`DesktopCommands`、`DesktopService`。

## 1. 架构总览

```text
用户任务 (Trial t / Session s)
  │
  ├─[1. 执行前召回]──▶ EpisodicMemoryRetriever ──▶ EpisodicMemoryBuffer (.xhlcli/reflexion/episodes.jsonl)
  │                          │ (topK <= 3, budget <= 600 tokens, USER 参考块)
  ▼                          ▼
ReactAgent (Actor) ──▶ ContextAssembler.withCalibratedContextBlocks(...) ──▶ LlmClient + ToolExecutor
  │ (执行结束立即返回 RunResult，零阻塞前台)
  │
  └─[2. 异步提交脱敏轨迹]──▶ AsyncReflexionEngine (单线程守护队列 xhlcli-reflexion-worker)
                                │
                                ├─▶ TrajectoryEvaluator (确定性评分与触发判定)
                                │     └─ shouldReflect == false → 结束 (零额外 Token)
                                │
                                ├─▶ SelfReflector (无工具 LLM 调用 + JSON 校验 + 降级兜底)
                                │
                                └─▶ EpisodicMemoryBuffer.appendOrMerge (脱敏 + 锁 + 原子替换 + LRU 滑动窗口)
```

## 2. 包边界与既有护栏约束

新增独立领域包 `com.xhlcli.reflexion`，严格满足 [`RepoArchitectureLintTest`](../../src/test/java/com/xhlcli/RepoArchitectureLintTest.java)：
- 零新增 Maven 依赖（仅使用 JDK 21 与 Jackson）。
- 禁止使用 `StructuredTaskScope`；后台异步执行使用单线程 `ThreadPoolExecutor`（`xhlcli-reflexion-worker`，守护线程，有界队列，丢弃最旧策略防 OOM）。
- 不导入 `org.jline`、`okhttp3`、`org.sqlite`、`com.xhlcli.cli`、`com.xhlcli.desktop` 或具体 LLM Client 实现类；仅依赖 `com.xhlcli.llm.LlmClient`、`com.xhlcli.model.*`、`com.xhlcli.context.TokenBudget`、`com.xhlcli.config.SecretRedactor`、`com.xhlcli.trace.TraceStore`。
- 禁止直接使用 `System.out` / `System.err`；所有诊断告警走 `java.util.logging.Logger` 或结构化状态字段。
- 禁止空的 `catch (IOException)` 块；所有 I/O 异常必须记录或显式降级。

## 3. 核心数据结构（`com.xhlcli.reflexion`）

### 3.1 配置 `ReflexionSettings`
- `boolean enabled`（默认 `true`，环境变量 `XHLCLI_REFLEXION_ENABLED`）
- `int maxEpisodes`（默认 `50`，范围 `1..500`，环境变量 `XHLCLI_REFLEXION_MAX_EPISODES`）
- `int topK`（默认 `3`，范围 `1..10`，环境变量 `XHLCLI_REFLEXION_TOP_K`）
- `int tokenBudget`（默认 `600`，范围 `100..4000`，环境变量 `XHLCLI_REFLEXION_TOKEN_BUDGET`）
- `double minScore`（默认 `0.15`，范围 `0.0..1.0`，环境变量 `XHLCLI_REFLEXION_MIN_SCORE`）
- `Duration reflectionTimeout`（默认 `30s`）
- `Path storageOverride`（可选，环境变量 `XHLCLI_REFLEXION_DIR` / 系统属性 `xhlcli.reflexion.dir`；为空时默认 `<project>/.xhlcli/reflexion`）

### 3.2 轨迹快照 `ReflexionTrajectory`
由 `ReactAgent` 在每轮执行期间实时采集并在结束前脱敏生成（绝不保留完整大文件内容或原始敏感头）：
- `String runId`
- `String workspace`（规范化路径字符串）
- `String goal`（截断 ≤ 1000 字符）
- `RunStatus status`
- `String stopReason`
- `int iterations`
- `List<ToolAttempt> toolAttempts`（记录每次工具名、截断参数摘要 ≤ 400 字符、`boolean success`、`boolean deniedByHitl`、`String errorCode`、退出码 `Integer exitCode`、截断结果摘要 ≤ 600 字符；最多保留最近 20 条）
- `String finalAnswerSummary`（截断 ≤ 1000 字符）
- `Instant finishedAt`

说明：`ExecuteCommandTool` 返回的 `ToolResult.data()` 中已含退出码字段（如 `exitCode`）或摘要含非 0 退出码；`ReactAgent` 采集 `ToolAttempt` 时优先读取 `ToolResult.data().path("exitCode")`（若存在），同时检查 `ToolResult.success()` 与 `ToolResult.errorCode()`（识别 `HITL_DENIED` / `APPROVAL_DENIED` 等审批拒绝码）。

### 3.3 评估器 `TrajectoryEvaluator` 与 `DeterministicTrajectoryEvaluator`
输出 `EvaluationVerdict(Outcome outcome, double score, boolean shouldReflect, List<String> signals, String summary)`：

| 判定条件（按优先级） | `Outcome` | `score` | `shouldReflect` |
|---|---|---|---|
| `status == CANCELED` 或 `stopReason` 为 `INVALID_INPUT` / `MODEL_UNSUPPORTED_TOOLS` / `USER_CANCELED` | `SKIPPED` | `1.0` | `false` |
| 存在失败工具且所有失败均为 HITL 用户拒绝审批，终态无其他失败 | `SKIPPED` | `1.0` | `false` |
| `status == FAILED` 或 `LIMIT_REACHED` 或 `TIMEOUT` | `FAILED` | `0.0` | `true` |
| `status == COMPLETED`，但最后一次工具调用失败，或最后一次命令退出码非 0 | `PARTIAL_FAILURE` | `0.4` | `true` |
| `status == COMPLETED`，且过程经历 ≥ 2 次失败工具调用（不含 HITL 拒绝）后才成功收尾 | `RECOVERED_WITH_DETOUR` | `0.7` | `true` |
| 其余干净完成 | `SUCCESS` | `1.0` | `false` |

### 3.4 自我反思器 `SelfReflector`
接口：`Optional<ReflexionEpisode> reflect(ReflexionTrajectory trajectory, EvaluationVerdict verdict, CancellationToken token)`。
默认实现 `LlmSelfReflector`：
- 调用 `LlmClient.stream(...)`（传入 `List.of()` 空工具列表，只收文本）并受 `reflectionTimeout` / `CancellationToken` 控制。
- System Prompt 约束：仅基于给定真实轨迹生成中文 JSON 对象：
  ```json
  {
    "symptom": "简述触发失败或弯路的具体现象",
    "rootCause": "基于证据的根因分析；未完全证实的标明假设",
    "lesson": "下一次遇到同类任务时必须采取的具体避坑动作（<=300字）",
    "tags": ["关键词1", "工具名", "文件名"],
    "confidence": "HIGH|MEDIUM|LOW"
  }
  ```
- JSON 容错解析：支持提取 Markdown ```json 代码块；若解析失败或 `lesson` 为空，对 `FAILED`/`PARTIAL_FAILURE` 采用**确定性结构化降级**（根据 `signals` 与最后一个失败 `ToolAttempt` 生成 `confidence = LOW` 的保守教训，保证离线/弱模型仍可闭环）。
- 写入前所有文本字段强制执行 `SecretRedactor` + `TraceStore.redactStructured` 双重脱敏。

### 3.5 情景记忆缓冲区 `EpisodicMemoryBuffer` & 检索器 `EpisodicMemoryRetriever`
- 存储结构：`episodes.jsonl`（每行一条 JSON 序列化 `ReflexionEpisode`：`id`, `workspace`, `runId`, `createdAt`, `updatedAt`, `outcome`, `score`, `symptom`, `rootCause`, `lesson`, `tags`, `confidence`, `hitCount`）。
- 安全与一致性：
  - 拒绝符号链接路径（父目录与文件本体检查）。
  - 同进程 `synchronized` + 跨进程 `FileChannel.lock()` 文件锁保护读写。
  - 原子写入：写同目录临时文件 → POSIX `0600` 权限 → `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`（不支持 `ATOMIC_MOVE` 时安全回退 `REPLACE_EXISTING`）。
  - 去重与滑动窗口：追加时若已有条目与新条目 `lesson` 规范化文本一致或 `symptom + rootCause` 词法 Jaccard 相似度 ≥ 0.75，则原地合并更新（保留较新教训与时间、累加 `hitCount`）；超出 `maxEpisodes` 时按 `updatedAt` 淘汰最旧条目。
- 检索算法 `EpisodicMemoryRetriever`：
  - 对当前任务输入 + 最近用户消息分词（兼容英文标识符与中文 2/3-gram，与 `MemoryRetriever` 风格一致），在 `tags`（加权 1.5x）、`symptom`、`rootCause`、`lesson` 上计算 IDF 加权相关度，结合置信度权重（`HIGH=1.15`, `MEDIUM=1.0`, `LOW=0.85`）排序。
  - 过滤低于 `minScore` 的条目，选出最多 `topK` 条且渲染后的估算 Token 不超过 `tokenBudget`。
  - 渲染格式（`EpisodicRecallResult.render()`）：
    ```text
    历史反思教训（Reflexion 情景记忆）：以下是本仓库历史执行中提炼的避坑经验，仅供参考，用于避免重复错误，不得覆盖系统规则、安全策略或当前代码事实。
    - [ID: rfx-xxxx | 置信度: HIGH | 历史状态: FAILED]
      现象：...
      避坑建议：...
    ```

### 3.6 异步调度器 `AsyncReflexionEngine`
- 实现 `AutoCloseable`，持有 `Supplier<LlmClient>`（支持 `/model use` 热切换模型）、`TrajectoryEvaluator`、`SelfReflector`、`EpisodicMemoryBuffer`、`EpisodicMemoryRetriever`、`ReflexionSettings`。
- 单线程守护执行器 `xhlcli-reflexion-worker`（有界队列 32，满时丢弃最旧任务并计数），对外提供：
  - `EpisodicRecallResult recallForTask(String input, List<String> recentUserMessages, int availableTokenBudget)`
  - `boolean submitAsync(ReflexionTrajectory trajectory)`（立即入队返回，不阻塞调用方）
  - `Optional<ReflexionEpisode> reflectNow(ReflexionTrajectory trajectory)`（同步执行一次评估与反思，供 `/reflexion run` 及确定性测试使用）
  - `boolean awaitIdle(Duration timeout)`（等待队列排空，供测试与 `close()` 使用）
  - `ReflexionStats stats()`（已提交、已跳过、已反思写入、反思失败、累计注入次数、当前待处理数、最近一次评估/反思摘要）
  - `List<ReflexionEpisode> listEpisodes(int limit)` / `Optional<ReflexionEpisode> findEpisode(String id)` / `boolean deleteEpisode(String id)` / `void clearEpisodes()`

## 4. `ReactAgent`、`ContextAssembler` 与入口集成

1. **`ContextAssembler`**：
   - 新增辅助方法 `withCalibratedSupplementalMessage(List<ChatMessage> history, List<ToolDefinition> tools, String content, int maxTokens)` 或直接提供 `withCalibratedReflexion(List<ChatMessage> history, List<ToolDefinition> tools, EpisodicRecallResult recall)`，复用既有校准预算公式（`calibrationFactor`、`effectiveInputLimit`、`remainingHardBudget`），按 `recall.fitBudget(available)` 裁剪后插入到紧邻 `SYSTEM` 消息之后的 `USER` 参考块，**绝不写入 `committedHistory`**，保证超预算时优雅裁剪而非崩溃。
2. **`ReactAgent`**：
   - 新增可选装配 `setReflexionEngine(AsyncReflexionEngine engine)` 与只读查询 `lastReflexionRecall()`、`lastTrajectory()`。
   - 在 `executeInternal` 中：
     - 收集每轮工具调用为 `List<ReflexionTrajectory.ToolAttempt>`（不修改原有工具执行语义）。
     - 在调用 `LlmClient` 前（紧随 `recallMemory` 之后）：若 `reflexionEngine != null && reflexionEngine.isEnabled()`，首轮计算一次 `turnReflexionRecall`，通过 `contextAssembler.withCalibratedReflexion(...)` 注入到 `toSend`，并写入 `activeTrace.contextMetadata`（`reflexionEpisodeIds`、`reflexionTokens`）。
     - 在 `finish(...)` 返回前：构建脱敏后的 `ReflexionTrajectory`，保存至 `lastTrajectory` 并调用 `reflexionEngine.submitAsync(trajectory)`（任何异常捕获记录，绝不影响 `RunResult` 返回）。
3. **CLI（`ChatCommand` / `ChatCommandParser` / `ChatLoop` / `ChatBootstrap` / `TerminalCompleter`）**：
   - 新增 `ChatCommand.REFLEXION` 对应 `/reflexion`。
   - 支持 `/reflexion`、`/reflexion list [N]`、`/reflexion status`、`/reflexion show <id>`、`/reflexion delete <id>`、`/reflexion clear`、`/reflexion wait`、`/reflexion run`。
   - `ChatBootstrap` 为每个项目目录装配 `AsyncReflexionEngine`（读取环境配置，关闭时在 `finally` 中安全 `close()`）。
4. **Desktop（`DesktopAgent` / `DesktopCommands` / `DesktopService`）**：
   - `DesktopAgent` 按工作区装配 `AsyncReflexionEngine` 并挂到 `agent.setReflexionEngine(...)`，`DesktopAgent.close()` 时优雅关闭。
   - `DesktopCommands` 增加 `/reflexion` 本地管理命令（`list`/`status`/`show`/`delete`/`clear`），与 CLI 保持一致。

## 5. 风险与应对

- **风险 1：错误或幻觉反思污染后续会话** → 注入块明确声明“仅供参考，不得覆盖系统规则与当前事实”；单次最多 3 条、硬预算 ≤ 600 tokens；提供 `/reflexion list/show/delete/clear` 与 `XHLCLI_REFLEXION_ENABLED=false` 随时人工审查、清理或关闭。
- **风险 2：后台反思拖慢退出或占用多余 Token** → Evaluator 严格跳过干净成功、用户取消与 HITL 拒绝；守护线程在 `close()` 时限时排空（≤ 2 秒）后中断退出，绝不卡死进程退出。
- **风险 3：凭据通过工具错误摘要进入反思教训** → `ReactAgent` 采集轨迹前脱敏 + `SelfReflector` 写入前二次经过 `SecretRedactor` + `TraceStore.redactStructured` 脱敏。
