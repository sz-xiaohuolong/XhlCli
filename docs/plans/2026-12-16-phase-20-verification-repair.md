# Phase 20 实施计划：Reflexion 跨任务异步反思与情景记忆闭环

- **关联需求**：[`docs/prd/phase-20-verification-repair.md`](../prd/phase-20-verification-repair.md)
- **技术设计**：[`docs/specs/2026-12-16-phase-20-verification-repair-design.md`](../specs/2026-12-16-phase-20-verification-repair-design.md)

## 任务拆分

### TASK-20-01：核心模型、配置与情景记忆缓冲区（`com.xhlcli.reflexion`）
- 创建 `ReflexionSettings`、`ReflexionTrajectory`、`EvaluationVerdict`、`ReflexionEpisode`、`EpisodicRecallResult`、`ReflexionStats`。
- 实现 `EpisodicMemoryBuffer`（项目级 JSONL 持久化、防符号链接、文件锁、原子替换、`0600` 权限、双重脱敏、相似教训合并去重、滑动窗口淘汰）。
- 实现 `EpisodicMemoryRetriever`（词法 + 标签 IDF 匹配、置信度加权、Token 预算裁剪与参考块渲染）。

### TASK-20-02：评估器、反思器与异步调度引擎
- 实现 `TrajectoryEvaluator` 与 `DeterministicTrajectoryEvaluator`（覆盖 `FAILED` / `PARTIAL_FAILURE` / `RECOVERED_WITH_DETOUR` / `SUCCESS` / `SKIPPED`）。
- 实现 `SelfReflector` 与 `LlmSelfReflector`（无工具流式调用、JSON 提取校验、确定性结构化降级兜底、写前脱敏）。
- 实现 `AsyncReflexionEngine`（单线程守护队列、有界队列防 OOM、`submitAsync`、`reflectNow`、`recallForTask`、`awaitIdle`、`stats`、管理操作与 `close()`）。

### TASK-20-03：`ContextAssembler` 与 `ReactAgent` 无侵入集成
- 在 `ContextAssembler` 中新增 `withCalibratedReflexion(...)`，严格遵守校准后硬预算。
- 在 `ReactAgent` 中增加 `setReflexionEngine(...)`、`lastReflexionRecall()`、`lastTrajectory()`，采集工具尝试摘要，请求前按预算注入避坑教训（不写入 `committedHistory`，记录至 Trace `CONTEXT` 元数据），轮次结束后异步提交轨迹。

### TASK-20-04：CLI 与桌面端管理入口装配
- 扩展 `ChatCommand`、`ChatCommandParser`、`ChatLoop`、`ChatBootstrap`、`TerminalCompleter`，支持 `/reflexion [list|status|show|delete|clear|wait|run]`。
- 在 `DesktopAgent`、`DesktopCommands`、`DesktopService` 接入项目级 `AsyncReflexionEngine` 与 `/reflexion` 本地命令。

### TASK-20-05：单元与端到端集成测试
- `EpisodicMemoryBufferTest`：原子写入、跨重启加载、脱敏防泄漏、滑动窗口淘汰、重复教训合并、符号链接拒绝。
- `DeterministicTrajectoryEvaluatorTest`：覆盖所有终态与过程踩坑/取消/HITL 拒绝分类。
- `SelfReflectorAndEngineTest`：Mock `LlmClient` 验证 JSON 解析、非法输出降级、异步不阻塞、`awaitIdle`、关闭排空与故障容错。
- `ReactAgentReflexionTest`：验证第 1 轮失败→异步生成教训→同会话 Next Trial 与全新 `ReactAgent`（Next Session）确实将教训注入到发送给模型的请求中、未污染 `committedHistory`、干净成功与取消不触发反思、预算不足优雅裁剪。
- `ReflexionCliAndDesktopTest`：验证 `/reflexion` 命令族解析、Tab 补全、输出格式化与桌面端本地命令路径。

## 验收与护栏要求

1. `./mvnw test` 全量通过（含 `RepoArchitectureLintTest`、`SubAgentTest` 及所有新增测试）。
2. `cd desktop && npm test && npm run build` 全部通过。
3. 通过 Code Review 与项目验证技能实跑离线端到端闭环，留存证据到 `.evidence/phase-20-reflexion/` 与 `docs/engineering/phase-20-verification-repair-verification.md`。
