# 混合分层上下文压缩机制实施计划

计划状态：`COMPLETED`。对应需求：[PRD](../prd/hybrid-context-compaction.md) · [技术方案](../specs/2026-12-02-hybrid-context-compaction-design.md) · [验收记录](../engineering/hybrid-context-compaction-verification.md)。

---

## 任务分解

| 任务编号 | 覆盖范围 | 涉及文件 | 验收标准 |
|---|---|---|---|
| **TASK-HCC01** | 策略、报告与 `TokenBudget` 统一口径及 EMA 校准 | `ContextCompactionPolicy.java`、`ContextCompactionReport.java`、`TokenBudget.java` | 保留旧单测语义；新增 EMA 校准、模型切换复位、`effectiveInputLimit`、`usageRatio` 单元测试 |
| **TASK-HCC02** | 原子迭代组切分与零 LLM 工具观察折叠器 | `ConversationTurnGrouper.java`、`ToolObservationFolder.java` | 不拆散 `ASSISTANT(tool_calls)` + `TOOL` 组；语义失效（旧读盘/已修报错/旧 diff）优先折叠；超大观察脱敏原子落盘；IO 异常显式处理 |
| **TASK-HCC03** | 分层历史压缩器与失败回滚保护 | `ConversationHistoryCompactor.java` | 旧接口异常保留原历史；新接口按迭代组切分、`Role.USER` 摘要、`Pinned Goal & Constraints` 保留与滚动合并、`restoreHistory` 兼容 |
| **TASK-HCC04** | `ReactAgent` 主路径统一、双水位滞回与显式 `/compact` 支持 | `ReactAgent.java` | `<80%` 不改写历史（保前缀）；`>=80%` 先 L1 压至 `<=50%` 再按需 L2/L3；打通 `recallMemory` 路径；接入 `recordActualUsage`；`ReactAgentHeadroomTest` 兼容 |
| **TASK-HCC05** | CLI `/compact`、`/context` 与 `BackgroundTaskRunner` 补齐 | `ChatLoop.java`、`BackgroundTaskRunner.java` | `/compact` 执行真压缩不清空历史；`/context` 显示水位与报告；后台任务装配 `compactor` |
| **TASK-HCC06** | 全量测试、打包、独立 Review 与文档收口 | 全部新增与既有测试、`docs/` | `./mvnw test` 全绿；`./mvnw package -DskipTests` 成功；`codex exec review` 无阻断缺陷；验收文档同步 |

---

## 验证命令清单

```bash
./mvnw test -Dtest=TokenBudgetTest,MemoryContextBudgetTest,ConversationTurnGrouperTest,ToolObservationFolderTest,ConversationHistoryCompactorTest,ReactAgentCompactionTest,ReactAgentHeadroomTest,ChatLoopCompactionTest
./mvnw test
./mvnw package -DskipTests
```
