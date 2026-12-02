# 混合分层上下文压缩机制需求（PRD）

需求状态：`FROZEN`。确认依据：用户于 2026-12-02 明确批准基于「双水位滞回 + 零 LLM 工具折叠 + 分层历史摘要」方案，一次性实施 P0、P1、P2 全部改造并交付至独立 PR 分支。

相关文档：[技术方案](../specs/2026-12-02-hybrid-context-compaction-design.md) · [实施计划](../plans/2026-12-02-hybrid-context-compaction.md) · [验收记录](../engineering/hybrid-context-compaction-verification.md)。

---

## 1. 背景与现状问题

静态源码核验表明，当前 `xhlcli` 上下文管理存在 6 项核心短板：

1. **主路径压缩被架空**：`ChatBootstrap` 与 `DesktopAgent` 同时装配了 `compactor` 与 `recallMemory`，但 `ReactAgent` 将两者实现为互斥分支，导致主路径开启记忆召回后永远不会触发 `ConversationHistoryCompactor`，超限时直接返回 `CONTEXT_BUDGET`；同时 `BackgroundTaskRunner` 未装配 `compactor`。
2. **缺少零 LLM 的工具结果延迟折叠层**：`HeadroomContextOptimizer` 仅压缩 `observation.summary` 且保护 `read_file`、`git_diff` 等工具，占上下文大头的 `ToolResult.data` 未受控；启用后每轮无条件改写旧消息副本，缺乏水位门控。
3. **轮次与消息条数混淆，且摘要污染 `SYSTEM`**：`ConversationHistoryCompactor.compact(history, keepCount)` 按单条 `ChatMessage` 计数（而非完整交互/迭代组），并行工具调用下容易误判无法切分；摘要消息使用 `ChatMessage.Role.SYSTEM`，下轮会被拼接进 `baseSys`。
4. **摘要失败静默覆盖历史，且 `/compact` 实为清空**：`generateSummary` 捕获异常后直接返回报错字符串覆盖早期历史；`ChatLoop` 中 `/compact` 实际调用 `agent.clearHistory()`。
5. **缺少 80% / 50% 双水位滞回**：仅在 100% 撞墙时触发压缩，无法兼顾 Prefix KV Cache 稳定性与平滑降压。
6. **预算口径分裂且缺少真实用量校准**：`TokenBudget.isWithinBudget` 使用固定预留常量（500/1000），与 `remainingInputTokens` 口径不一致，且未利用真实 API 返回的 `TokenUsage.inputTokens()` 动态校准纯字符估算。

---

## 2. 目标与范围

### 2.1 本期目标（P0 + P1 + P2）
- **P0 修复**：打通 `ReactAgent` 主路径压缩链路与 `BackgroundTaskRunner` 装配；修复 `/compact` 为真实分层压缩；摘要失败时安全回滚并完整保留原历史。
- **P1 核心收益**：统一 `TokenBudget` 估算口径并接入真实 `TokenUsage` EMA 动态校准；实现「80% 高水位触发 $\to$ ~50% 低水位停止」滞回门控，低于 80% 保持历史 Append-Only 以保护 Prefix KV Cache；实现零 LLM 成本的 `ToolObservationFolder`（语义失效优先 + 高噪输出优先 + 窗口外折叠 + 单条超大观察脱敏溢出落盘）。
- **P2 长程增强**：升级 `ConversationHistoryCompactor` 按完整迭代组原子切分，保留最近 $K$ 个完整迭代组（默认 5）；使用非 `SYSTEM` 角色（`Role.USER`）承载摘要，抽取并持续锚定 `Pinned Goal & Constraints`，支持多轮触发时的滚动合并（Rolling Merge）。

### 2.2 不做项（明确边界）
- 不新增任何外部 Maven/Gradle 运行时依赖。
- 不破坏现有 `HeadroomContextOptimizer`、`ReactAgentHeadroomTest`、`ConversationHistoryCompactorTest`、`TokenBudgetTest` 与 `MemoryContextBudgetTest` 既有契约。
- 不修改 `desktop/` 桌面端界面或 `pom.xml`。
- 严禁将真实 API Key、Bearer Token 或未脱敏凭据写入摘要、工具溢出文件或诊断报告。

---

## 3. 需求列表

| 编号 | 优先级 | 必需行为 |
|---|---|---|
| REQ-HCC01 | P0 | `ReactAgent` 必须统一有无 `recallMemory` 的上下文组装与压缩路径；当启用 `recallMemory` 且上下文触达水位或超限时，能够触发分层压缩而非直接报错退出；`BackgroundTaskRunner` 需补齐 `compactor` 装配。 |
| REQ-HCC02 | P0 | CLI `/compact` 必须对当前会话执行真实分层压缩并输出前后估算 Token、折叠条数与摘要状态（不允许清空历史）；`/context` 必须展示当前估算 Token、校准系数、占用百分比、80%/50% 双水位及最近一次压缩报告。 |
| REQ-HCC03 | P0 | `ConversationHistoryCompactor` 在摘要请求失败、超时、被取消或返回空白内容时，必须保留原历史不被覆盖；无论是旧签名 `compact(history, keepCount)` 还是新分层接口均遵守该约束。 |
| REQ-HCC04 | P1 | `TokenBudget` 统一以真实系统消息、真实工具 Schema 与响应预留计算有效输入上限与占用比，保留既有方法兼容；根据每轮响应返回的 `TokenUsage`（`known == true` 且 `inputTokens > 0`）执行平滑 EMA 校准，并在 `/model use` 切换模型或 `clearHistory()` 时重置校准状态。 |
| REQ-HCC05 | P1 | 实现零 LLM 的确定性工具折叠器 `ToolObservationFolder`：当上下文低于高水位（默认 80%）时保持历史原样 Append-Only；触达高水位时，保护最近 $K$ 个完整迭代组，按「已语义失效（被后续写/改覆盖的旧读盘、同文件旧读、已通过的旧失败命令、旧 `git_diff`）$\to$ 高噪输出 $\to$ 窗口外精确输出」折叠 `ToolResult.data`，保留 `summary` 与可逆回查句柄直至降至低水位（默认 50%）；入口单条超大工具输出超过上限时进行截断并将脱敏完整内容原子落盘至 `.xhlcli/cache/tool-overflow/`。 |
| REQ-HCC06 | P2 | `ConversationHistoryCompactor` 新增分层压缩能力：通过 `ConversationTurnGrouper` 按完整迭代组切分（不可拆散 `ASSISTANT(tool_calls)` 与对应全部 `TOOL` 结果）；抽取并独立保留 `Pinned Goal & Constraints`；通过 `Role.USER` 承载结构化摘要并支持多轮压缩时与前序摘要滚动合并；摘要结果可直接兼容 `ReactAgent.restoreHistory(...)`。 |
| REQ-HCC07 | 兼容 | 保持 `HeadroomContextOptimizer` 既有全部无损正文压缩与保护工具集契约；当开启 Headroom 且预算紧张时先在请求副本执行 Headroom 优化，若仍超预算或触达水位再按统一链路处理，确保 `ReactAgentHeadroomTest` 全部通过。 |

---

## 4. 验收标准

| 验收项 | 给定—操作—可观察结果 | 检查入口 |
|---|---|---|
| AC-HCC01 | 启用 `recallMemory` 且对话历史超过 80% 水位或预算上限；运行 `ReactAgent` | 触发分层压缩后成功完成模型请求，不误报 `CONTEXT_BUDGET`；`BackgroundTaskRunner` 具备 `compactor` |
| AC-HCC02 | 在长对话中执行 CLI `/compact` 与 `/context` | `/compact` 保留核心上下文与近期轮次且历史未清零；`/context` 显示占用比、校准系数与压缩统计 |
| AC-HCC03 | 模拟摘要模型抛异常、返回空文本或取消令牌；执行压缩 | 原历史消息列表逐条完好保留，返回 `FAILED_PRESERVED`（或旧接口返回原列表） |
| AC-HCC04 | 上下文占用率处于 50%–79% 区间执行多轮工具调用；以及注入真实 `TokenUsage` 偏差 | 低于 80% 时历史消息引用与内容字节级不变（不触发折叠/摘要）；真实用量偏高时估算值随 EMA 校准收敛，`/model use` 后复位为 1.0 |
| AC-HCC05 | 构造含连续读-改-再读、失败命令-成功命令、超大输出的跨轮对话至 >= 80% | 优先折叠语义失效的旧读盘/旧失败日志 `data` 压回 <= 50% 低水位，保留 `summary` 与溢出文件句柄；溢出文件不含已知密钥/Bearer 凭据 |
| AC-HCC06 | 并行工具调用（单轮 1 个 `ASSISTANT` + 4 个 `TOOL`）及多轮连续触发压缩 | 不拆散任何 `ASSISTANT`/`TOOL` 配对；摘要角色为 `USER`（非 `SYSTEM`）；`Pinned Goal & Constraints` 保留且旧摘要滚动合并；`restoreHistory` 校验通过 |
| AC-HCC07 | 运行全量 `./mvnw test` 与 `./mvnw package -DskipTests` | 既有全部测试（含 `ReactAgentHeadroomTest`、`ConversationHistoryCompactorTest`、`TokenBudgetTest`、`MemoryContextBudgetTest`）及新增测试 0 失败、0 错误，打包成功 |
