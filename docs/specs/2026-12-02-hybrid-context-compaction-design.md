# 混合分层上下文压缩机制技术方案

方案状态：`IMPLEMENTED`。对应需求：[混合分层上下文压缩需求](../prd/hybrid-context-compaction.md)（`FROZEN`）· [验收记录](../engineering/hybrid-context-compaction-verification.md)。

---

## 1. 架构总览与核心不变量

本次改造围绕四个核心不变量重构上下文管理流水线：

1. **Append-Only 优先（保 Prefix KV Cache）**：当校准后输入占用率 `< highWatermarkRatio`（默认 `0.80`）且未超出硬预算时，**禁止改写已有 `workingHistory` 中的历史消息**，保证连续迭代命中模型服务端前缀缓存。
2. **双水位滞回（80% $\to$ 50%）**：触达高水位 `0.80` 或硬预算紧张时才启动压缩，压缩目标为将占用压回低水位 `0.50`（或接近目标），避免每次压缩后徘徊在 79% 导致每轮重复触发。
3. **零 LLM 优先，LLM 摘要兜底**：L1 先执行零额外推理成本的确定性工具观察折叠（`ToolObservationFolder`）；仅当 L1 仍不足以压回低水位或硬预算内时，才触发 L2/L3 的 `ConversationHistoryCompactor` 生成结构化摘要。
4. **原子性与安全回滚**：不可拆散 `ASSISTANT(tool_calls)` 与对应全部 `TOOL` 消息；摘要不污染 `SYSTEM` 角色；摘要失败/取消/空白必须回滚并完整保留原历史；所有溢出落盘必须经过 `SecretRedactor` 脱敏并使用原子替换写入。

```text
  ToolResult 进入历史前 ──▶ capSingleObservation (超过 maxSingleToolChars 时脱敏落盘 + 截断占位)
                                │
                                ▼
  ReactAgent 每轮请求前 ──▶ 计算校准占用比 ratio = calibratedInput / effectiveLimit
                                │
             ┌──────────────────┴──────────────────┐
             │ ratio < 0.80 且不超硬预算             │ ratio >= 0.80 或超硬预算
             ▼                                     ▼
       保持原样 (Append-Only)               L1: ToolObservationFolder
                                            (保护最近 K 个完整迭代组;
                                             语义失效 > 高噪 > 精确工具; 目标 <= 50%)
                                                   │
                                    ┌──────────────┴──────────────┐
                                    │ 已达 <= 50% 且在硬预算内       │ 仍 > 50% 或超硬预算
                                    ▼                             ▼
                              结束压缩                    L2/L3: ConversationHistoryCompactor
                                                        (保留 Pinned Goal & 最近 K 组;
                                                         滚动合并旧摘要; Role.USER 承载;
                                                         失败回滚原历史)
                                │
                                ▼
       (可选) HeadroomContextOptimizer 请求副本无损优化 ──▶ 硬预算校验 ──▶ MemoryRecall 注入 ──▶ client.stream()
                                │
                                ▼
       收到响应 TokenUsage ──▶ TokenBudget.recordActualUsage(estimatedInput, actualUsage)
```

---

## 2. 模块设计与精确契约

### 2.1 `com.xhlcli.context.ContextCompactionPolicy`
不可变配置 `record`，提供参数校验与 `defaults()` 工厂方法：
- `double highWatermarkRatio`（默认 `0.80`，范围 `(0, 1]`）
- `double lowWatermarkRatio`（默认 `0.50`，范围 `(0, highWatermarkRatio]`）
- `int keepRecentGroups`（默认 `5`，`>= 1`）
- `int minFoldableChars`（默认 `600`，`>= 0`）
- `int maxSingleToolChars`（默认 `24_000`，`>= 1024`）

### 2.2 `com.xhlcli.context.ContextCompactionReport`
不可变 `record`，用于 `/context`、`/compact` 展示及测试断言：
- `Status` 枚举：`NOT_NEEDED`、`FOLDED_ONLY`、`COMPACTED`、`PARTIAL_FALLBACK`、`FAILED_PRESERVED`
- 字段：`Status status`, `int beforeTokens`, `int afterTokens`, `int foldedToolCount`, `int overflowedToolCount`, `int summarizedGroups`, `double usageRatioBefore`, `double usageRatioAfter`, `String detail`
- 静态方法 `String describe(ContextCompactionReport report)`：输出人类可读状态摘要。

### 2.3 `com.xhlcli.context.TokenBudget`
完全保留既有构造函数与 `getContextWindow()`、`getAvailableForConversation()`、`isWithinBudget(List<ChatMessage>)`、`remainingInputTokens(...)`、`estimateTokens(...)` 签名和原有测试语义（确保 `TokenBudgetTest` 与 `MemoryContextBudgetTest` 零改动通过）。新增统一预算与校准能力：
- `volatile double calibrationFactor = 1.0`（限制在 `[0.5, 2.5]` 区间，EMA 平滑系数 `alpha = 0.3`）。
- `void recordActualUsage(int estimatedInputTokens, TokenUsage actualUsage)`：仅当 `actualUsage != null && actualUsage.known() && actualUsage.inputTokens() > 0 && estimatedInputTokens > 0` 时更新。
- `double calibrationFactor()` / `void resetCalibration()`（`updateContextWindow(...)` 时也自动复位为 `1.0`）。
- `static int estimateToolSchemaTokens(List<ToolDefinition> tools)`
- `int effectiveInputLimit()`：`Math.max(1, contextWindow - reservedForResponse)`
- `int estimateRequestInputTokens(List<ChatMessage> messages, List<ToolDefinition> tools)`：按 `estimateTokens(messages) + estimateToolSchemaTokens(tools)` 计算未校准输入估算。
- `int estimateCalibratedRequestInputTokens(List<ChatMessage> messages, List<ToolDefinition> tools)`：按 `Math.ceil(raw * calibrationFactor)` 计算校准后输入估算。
- `double usageRatio(List<ChatMessage> messages, List<ToolDefinition> tools)`：`calibratedInput / (double) effectiveInputLimit()`
- `int tokenThresholdForRatio(double ratio)`：`Math.max(0, (int) Math.floor(effectiveInputLimit() * ratio))`

### 2.4 `com.xhlcli.context.ConversationTurnGrouper`
负责将非 `SYSTEM` 消息拆分为**不可割裂的原子消息组**：
- `record MessageGroup(int startIndex, int endIndexExclusive, List<ChatMessage> messages, boolean hasToolCalls, boolean compactionSummary)`
- 规则：
  1. 单个 `ASSISTANT(tool_calls)` 及其紧随的所有对应 `TOOL` 消息（按 `toolCallId` 匹配或连续 `TOOL` 块）归为同一 `MessageGroup`。
  2. 独立 `USER` 消息或无工具调用的 `ASSISTANT` 文本回复各自作为一个 `MessageGroup`；`isCompactionSummaryMessage(ChatMessage)` 识别由 `ConversationHistoryCompactor` 生成的摘要消息（含 `【上下文压缩摘要】` 或 `【之前会话的压缩摘要】` 标记）。
  3. 提供 `static Map<String, ToolCall> indexToolCalls(List<ChatMessage> messages)` 快速定位每个 `TOOL` 消息对应的工具名与参数 JSON。

### 2.5 `com.xhlcli.context.ToolObservationFolder`
零 LLM 的 L1 确定性工具折叠器与入口超大观察保护器：
1. **入口单条超大保护 `capSingleObservation(...)`**：
   - 当序列化后的 `observationJson` 长度超过 `policy.maxSingleToolChars()` 时，先用 `SecretRedactor.redact(raw, null)` 脱敏（兼容自定义脱敏函数），若配置了 `overflowDirectory`（默认 `<projectDir>/.xhlcli/cache/tool-overflow/`）则以同目录临时文件 + `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)` 写入完整脱敏观察；任何 `IOException` 均显式捕获并记录进占位提示（不静默吞掉、不中断工具返回）。
   - 生成紧凑替换观察 JSON：保留 `status`、`summary`、`elapsed_ms`、`truncated=true`、`original_chars`、`continue_hint`，并将 `data` 替换为包含 `overflow_truncated: true`、`original_chars`、`overflow_file`（如有）、`preview`（前 800 字符脱敏预览）的 JSON 对象。
2. **延迟折叠 `foldToTarget(...)`**：
   - 输入：含完整消息列表、工具定义快照、`TokenBudget`、`ContextCompactionPolicy`、目标 Token 上限（低水位）。
   - 保护范围：最近 `policy.keepRecentGroups()` 个完整 `MessageGroup` 内的所有 `TOOL` 消息一律不折叠（除非出现**紧急超硬预算**兜底，且即便紧急折叠仍保留最后一个工作组）。
   - **语义失效识别（仅基于已有历史序列确定性判定）**：
     - `stale_file_read`：某个旧 `read_file` / `read_file_outline` 针对路径 `P`，之后出现了针对同路径 `P` 的 `write_file` / `apply_patch` / `revert_turn`（且 `status == success`）或更新的同范围 `read_file`。
     - `resolved_command_failure`：某个旧 `execute_command` 返回 `error`/`failed`（或退出码非 0），之后出现了更晚的 `execute_command` 返回 `success`（且无新增更高优先未解决报错）。
     - `stale_diff`：更早的 `git_diff` / `git_status` 在后续文件修改或更新的 `git_diff` 之后失效。
   - **分级折叠顺序**：
     - Tier 1：窗口外已语义失效的 `TOOL` 观察（按时间从早到晚）。
     - Tier 2：窗口外高噪探索/命令工具（`execute_command`、`grep_search`、`grep_code`、`list_files`、`find_files`、`web_search`、`fetch_url`、`codebase_search`、`mcp__*` 等）。
     - Tier 3：窗口外其余可折叠工具（含窗口外 `read_file`、`git_diff` 等）。
   - **折叠操作**：解析 `observationJson`（复用 Jackson 严格读取）：
     - 若存在 `data` 且 `observationJson` 长度 `>= policy.minFoldableChars()` 且折叠后能净减少 Token，则保留 `status`、`summary`、`elapsed_ms`、`truncated`、`original_chars`、`continue_hint`，将 `data` 替换为：
       `{"folded":true,"reason":"<stale_reason_or_tier>","tool":"<name>","target":"<path_or_cmd_preview>","original_chars":N,"retrieve_hint":"如需精确原文请重新调用对应工具或查看溢出文件"}`
     - 若原 `TOOL` 正文不是标准观察 JSON 且长度为纯长文本（`>= minFoldableChars`），替换为 `[已折叠历史工具输出: tool=<name>, reason=<reason>, original_chars=N, preview=<前160字符>]`。
     - 每折叠一条即重新评估估算 Token，一旦达到目标低水位即停止，减少不必要改动。

### 2.6 `com.xhlcli.memory.ConversationHistoryCompactor`
1. **旧接口向后兼容**：
   - 保留 `compact(List<ChatMessage> history, int keepCount)`，修复 `generateSummary` 异常或返回空白时**直接返回原始 `history` 副本**（禁止把 `"摘要生成失败: ..."` 写入历史）；摘要消息前缀仍兼容 `"【之前会话的压缩摘要】\n"`，确保既有 `ConversationHistoryCompactorTest` 直接通过。
2. **新分层接口 `compactLayered(...)`**：
   - 输入：`List<ChatMessage> messages`（含系统消息与会话消息）、`int keepRecentGroups`、`String pinnedGoal`、`CancellationToken cancellationToken`。
   - 返回：`CompactionOutcome(List<ChatMessage> compactedNonSystemMessages, boolean compacted, int summarizedGroupCount, String detail)`。
   - 行为：
     - 用 `ConversationTurnGrouper` 将非 System 消息切分为原子 `MessageGroup` 列表；若组数 `<= keepRecentGroups + 1` 或待压缩组为空，返回未修改原列表（`compacted = false`）。
     - 若待压缩前缀中已包含前序摘要消息（滚动合并），将其摘要正文连同后续被压出的消息组一并送入结构化摘要 Prompt，生成**唯一一份**更新后的结构化摘要（含：`核心目标与约束`、`已完成事项与修改文件`、`关键决策与技术约定`、`验证状态与失败原因`、`当前未完成事项与下一步`）。
     - 若传入了 `pinnedGoal`（首轮目标 + 后续显式约束），在结构化摘要的 `核心目标与约束` 小节中强制锚定；并用 `SecretRedactor.redact(..., null)` 脱敏后再落入摘要。
     - **输出角色**：使用 `ChatMessage.user("【上下文压缩摘要】\n" + redactedSummary)` 而非 `Role.SYSTEM`，避免混入 System Prompt 破坏静态前缀或越权，同时完全兼容 `ReactAgent.restoreHistory(...)`（`restoreHistory` 跳过 `SYSTEM` 且无 `toolCalls` 校验问题）。
     - **安全回滚**：若 `llmClient.stream(...)` 抛出任何异常、发生取消或返回空白文本，返回 `compacted = false` 与完整未修改的原始消息列表。

### 2.7 `com.xhlcli.agent.ReactAgent`
1. **统一上下文路径（消除 313–344 互斥断层）**：
   - 在每轮工具结果追加进 `workingHistory` 前，对单条超限观察执行 `ToolObservationFolder.capSingleObservation(...)`。
   - 新增成员：`ContextCompactionPolicy compactionPolicy = ContextCompactionPolicy.defaults()`、`volatile ContextCompactionReport lastCompactionReport`、`String pinnedGoal`（仅由首次用户输入与显式约束句更新，在 `clearHistory()` 时重置）。
   - 在模型请求前统一执行以下顺序（当 `contextAssembler != null` 时）：
     1. 确定当前消息副本与系统规则、工具快照；
     2. 计算当前校准后占用比与有效上限；若启用了 `contextOptimizer`（如 Headroom），当存在历史观察且处于优化场景时先对其请求副本做无损正文优化；
     3. **双水位门控判定**：若校准占用比 `>= policy.highWatermarkRatio()` 或 `remainingInputTokens < 0`：
        - 第一阶段 L1：调用 `ToolObservationFolder.foldToTarget(...)` 对 `workingHistory` 的窗口外工具输出做确定性折叠，目标压至 `policy.lowWatermarkRatio()`（同时不超过可用输入上限）；
        - 第二阶段 L2/L3：若 L1 后仍高于低水位或仍超出硬预算且 `compactor != null`，调用 `compactor.compactLayered(...)` 将窗口外历史迭代组压缩并滚动合并，写回 `workingHistory`（失败则保持 L1 结果或原 `workingHistory`，记为 `PARTIAL_FALLBACK` 或 `FAILED_PRESERVED`）；
     4. 若开启了 `contextOptimizer` 且刚发生历史折叠/压缩，对最新副本再执行一次无损优化并更新 `lastContextOptimization`；
     5. 硬预算检查：`remainingInputTokens(toSend, requestTools) < 0` 则返回 `CONTEXT_BUDGET`；
     6. 若 `recallMemory != null`，调用 `contextAssembler.withRecall(toSend, requestTools, turnRecall)` 注入受控记忆（`withRecall` 在已有预算空间内自适应裁剪记忆条目，不会超出硬预算）；
     7. 若未启用 `recallMemory` 且存在 `memorySupplier`，继续保持原有注入活跃记忆行为。
   - **真实用量反馈**：收到 `response.usage()` 后调用 `contextAssembler.getBudget().recordActualUsage(lastEstimatedRawInput, response.usage())`。
2. **新增公开方法**：
   - `public synchronized ContextCompactionReport compactHistoryNow(CancellationToken cancellationToken)`：供 `/compact` 显式调用，强制对 `committedHistory` 立即执行「L1 折叠 $\to$ 若未显著释放或超目标水位再执行 L2/L3 摘要」并将结果原子提交至 `committedHistory`（失败时保留原 `committedHistory` 不丢失）。
   - `public void setCompactionPolicy(ContextCompactionPolicy policy)` / `public ContextCompactionPolicy compactionPolicy()`
   - `public ContextCompactionReport lastCompactionReport()`
3. **Headroom 兼容性保护与 Review 闭环补强**：
   - `ReactAgentHeadroomTest` 中：未注入 `compactor`，工具正文放在 `summary` 字段且 `workingHistory` 仅 1 个工具组（小于 `keepRecentGroups=5`）。在此设计下：第 1 次请求前若仅 1 个工具组受保护窗口保护且 `contextOptimizer` 已开启，先执行 Headroom 对 `summary` 的无损优化后恰好落入预算，历史保持原文、全部 7 项 Headroom 契约测试完整保留原有语义。
   - **Review 闭环补充实现事实**：
     - 保留 `ToolResultBudget` / `DefaultToolExecutor` 原构造兼容性，新增 `OverflowArchiver` 回调在 8,000 字符有损截断前将完整观察经 `SecretRedactor` 脱敏并原子落盘至 `.xhlcli/cache/tool-overflow/`（修复 `ReadFileTool` / `ExecuteCommandTool` 大正文先被截断的问题）。
     - `ChatResponse` 新增 `boolean complete`（旧构造默认 `true`），`AnthropicSseParser`、`OllamaClient`、`OpenAiSseParser` 透传流结束标记；`ConversationHistoryCompactor` 拒绝使用未完整结束的流响应覆盖原历史。
     - `TokenBudget` 新增 `remainingCalibratedInputTokens(...)` / `remainingHardBudget(...)`，`ContextAssembler` 新增 `withCalibratedRecall(...)`，确保发送前硬检查与记忆召回裁剪使用同一校准余量。
     - `ConversationHistoryCompactor.compactLayered(...)` 按摘要模型 `maxContextWindow()` 对完整 `MessageGroup` 分批滚动摘要。
     - `ReactAgent` 对 `pinnedGoal` 过滤 fenced 代码块与堆栈/日志行并限制长度，并在每轮开始对 `workingHistory` 清理历史图片 Base64；`DesktopService` 按会话与模型持久化并恢复 `calibrationFactor`。
     - `ToolObservationFolder` 优先折叠 `data`，当 `data` 为空且 `summary` 为大正文时同步将 `summary` 折叠为简短可逆摘要。

### 2.8 `com.xhlcli.cli.ChatLoop` 与 `com.xhlcli.runtime.task.BackgroundTaskRunner`
- `ChatLoop.compactHistory()`：不再调用 `agent.clearHistory()`；改为检查 `agent instanceof ReactAgent react`，调用 `react.compactHistoryNow(new CancellationToken())` 并打印前后 Token、折叠数与摘要组数。
- `ChatLoop.printContext()`：输出 `Context Window`、校准系数 `calibrationFactor`、当前历史/总请求估算 Token 及占用百分比、触发水位 `80%` / 目标水位 `50%`、最近一次 `ContextCompactionReport` 摘要，以及既有的 Headroom 与记忆召回状态。
- `ChatLoop` `/model use` 分支：更新 `TokenBudget` 窗口后同步检查并保持校准状态复位。
- `BackgroundTaskRunner`：补齐 `agent.setCompactor(new ConversationHistoryCompactor(client))`。
