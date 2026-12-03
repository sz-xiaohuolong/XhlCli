# 混合分层上下文压缩机制验收记录

验收状态：`VERIFIED`（离线单元与集成测试范围）。对应文档：[需求](../prd/hybrid-context-compaction.md)（`FROZEN`）· [技术方案](../specs/2026-12-02-hybrid-context-compaction-design.md)（`IMPLEMENTED`）· [实施计划](../plans/2026-12-02-hybrid-context-compaction.md)（`COMPLETED`）。

---

## 1. 交付范围与 Review 闭环

本次在独立分支 `feat/hybrid-context-compaction` 完成 P0、P1、P2 混合分层上下文压缩改造，并经独立 `codex exec review` 与 1 轮修复完成闭环：

1. **P0 主路径打通与回滚修复**：
   - `ReactAgent` 统一启用/未启用 `recallMemory` 下的上下文组装与压缩主路径，不再跳过 `compactor` 直接返回 `CONTEXT_BUDGET`。
   - `BackgroundTaskRunner` 补齐 `ConversationHistoryCompactor` 与溢出归档器装配。
   - `ChatLoop` 修复 `/compact` 真正执行 `ReactAgent.compactHistoryNow(...)`，不再调用 `clearHistory()`；`/context` 展示窗口、校准系数、占用比、双水位及最近一次压缩报告。
   - `ConversationHistoryCompactor` 在异常、取消、返回空白或流式未完成结束（`ChatResponse.complete() == false`）时保留原历史不被覆盖。
2. **P1 双水位滞回、动态校准与零 LLM 工具折叠**：
   - `TokenBudget` 保留既有口径兼容并新增 `effectiveInputLimit()`、`usageRatio(...)`、`remainingCalibratedInputTokens(...)`、`recordActualUsage(...)`（EMA 平滑系数 0.3，限制 `[0.5, 2.5]`）与 `/model use` / `clearHistory` 复位。
   - 低于高水位（默认 `80%`）且不超硬预算时保持 `workingHistory` Append-Only 原样发送，保护 Prefix KV Cache；触达 `80%` 后优先运行 `ToolObservationFolder` 按「语义失效（`stale_file_read`、`resolved_command_failure`、`stale_diff`）$\to$ 高噪工具 $\to$ 窗口外工具」折叠，压回 `50%` 低水位即停。
   - `ToolObservationFolder` 同时支持 `data`-heavy 与 `summary`-heavy（如 `ReadFileTool`、`ExecuteCommandTool`）观察折叠，并与 `HeadroomContextOptimizer` 保持兼容。
   - `ToolResultBudget` 在有损截断前通过 `OverflowArchiver` 对完整观察经 `SecretRedactor` 脱敏并原子落盘至 `.xhlcli/cache/tool-overflow/`，`ReactAgent` 入口保留兜底上限保护。
3. **P2 原子分组、非 System 摘要、固定目标与跨轮持久化**：
   - `ConversationTurnGrouper` 按完整 `ASSISTANT(tool_calls)` + 对应 `TOOL` 组及用户/文本组切分，不拆散工具调用对。
   - `ConversationHistoryCompactor.compactLayered(...)` 按摘要模型窗口分批滚动合并前序摘要，以 `Role.USER` 承载（兼容 `restoreHistory`），独立提取并锚定首轮意图与显式约束（忽略粘贴长日志与代码块）。
   - `ReactAgent` 在每轮开始剥离历史消息中的旧图片 Base64；`DesktopService` / `DesktopAgent` 按会话与模型持久化并恢复 `calibrationFactor`。

---

## 2. 自动化验证证据

以下检查均在最终代码修改完成后的隔离 worktree 中亲自运行并观测通过：

| 检查项 | 命令 | 实际结果 |
|---|---|---|
| **Java 全量单元与集成测试** | `./mvnw -q test` | 174 份报告，**807 项运行，0 失败，0 错误，1 跳过**（既有 `HeadroomLiveTest` 因未设置 `XHLCLI_HEADROOM_TEST_URL` 环境变量跳过；7 项 `ReactAgentHeadroomTest` 与全部新增/既有压缩、预算、工具、桌面及流解析测试均通过） |
| **Fat JAR 构建** | `./mvnw -q package -DskipTests` | `BUILD SUCCESS`，生成 `target/xhlcli-1.0.1.jar`（`30,031,037` 字节） |
| **独立代码审查与修复复验** | `codex exec review --uncommitted` + 1 轮 `codex exec resume` | 初审发现 3 项 P1（`ToolResultBudget` 先截断致归档失效、流中断误覆写、发送前未按校准预算校验）与 5 项 P2（短窗口分批、目标锚定含长日志、旧图未清理、桌面校准丢失、`summary` 正文不折叠），已全部修复并补充回归用例后重跑全量 `./mvnw -q test` 通过 |

---

## 3. 人工验收步骤（供本地/PR 合并后抽检）

1. 启动终端 CLI：`java -jar target/xhlcli-1.0.1.jar`
2. 查看初始上下文状态：输入 `/context`，确认输出包含 `上下文窗口`、`校准系数`、`占用 %`、`压缩触发水位 80%，目标水位 50%` 及压缩状态。
3. 触发超长工具输出：让 Agent 读取大文件或执行长输出命令超过 8,000 字符，检查项目目录下 `.xhlcli/cache/tool-overflow/` 生成了脱敏后的 `.json` 溢出文件，且工具返回提示中包含可回查路径。
4. 多轮会话后执行 `/compact`：确认不会清空历史，而是输出折叠条数/摘要组数及压缩前后 Token 对比，再执行 `/context` 可观察最新 `ContextCompactionReport` 且后续追问仍记得核心目标。

---

## 4. 未覆盖范围与已知边界

- 未在外部真实付费 LLM 上执行多轮长程对照基准实测（真实服务端 Prefix KV Cache 命中率、TTFT 降幅与账单节省幅度仍属基于机制的工程推断，待后续实测补齐）。
- 未配置运行外部 Headroom 进程以执行 `HeadroomLiveTest`（当前 1 项跳过）。
- 未改动 `desktop/` 前端源码，未启动真实 Electron GUI 做人工点按验收（桌面后端持久化与恢复由 `DesktopServiceTest` 覆盖）。
