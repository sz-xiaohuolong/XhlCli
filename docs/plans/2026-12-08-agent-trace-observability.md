# Agent 执行轨迹与 `/trace` 实施计划（Plan）

> 文档状态：`COMPLETED`
> 日期：2026-12-08
> 对应文档：[PRD](../prd/agent-trace-observability.md) · [Spec](../specs/2026-12-08-agent-trace-observability-design.md)
> 角色分工：Java 后端与测试委托 Codex CLI（`/codex-delegate`）；桌面端 UI（`desktop/`）、代码审查、全量验证与文档同步由 Antigravity（Gemini）负责。

## 任务拆解

| 编号 | 任务 | 负责方 | 修改范围 | 完成标准 |
|---|---|---|---|---|
| **TASK-TR01** | 沉淀 PRD、Spec 与 Plan | Gemini | `docs/prd/`、`docs/specs/`、`docs/plans/` | 需求、RPC 契约与边界条件齐备 |
| **TASK-TR02** | 实现 `com.xhlcli.trace` 核心模型、双轨 `TraceStore`、脱敏导出与格式化 | Codex | `src/main/java/com/xhlcli/trace/**`、`src/test/java/com/xhlcli/trace/**` | 异步写盘、flush、脱敏、截断、路径校验与保留清理单测全过 |
| **TASK-TR03** | 接入 `AuditLog`、`DefaultToolExecutor`、`ReactAgent`、`PlanExecuteAgent`、`TeamOrchestrator` | Codex | `policy/`、`tool/`、`agent/`、`team/` 及对应测试 | 串行/并发工具、Plan/Team 嵌套与异常降级均有回归测试 |
| **TASK-TR04** | 接入 CLI `/trace` 命令族与桌面后端 RPC（`traces.*`） | Codex | `cli/`、`render/`、`desktop/`（Java 侧）及测试 | `/trace` 全子命令、Tab 补全、`traces.list/get/step/export` 与旧会话兼容测试全过 |
| **TASK-TR05** | 实现桌面端轨迹检查面板与双入口 UI | Gemini | `desktop/electron/main.cjs`、`desktop/src/trace-*`、`desktop/src/app.jsx`、`desktop/src/turn-view.jsx`、`desktop/test/trace.test.cjs` | `cd desktop && npm test && npm run build` 全过，符合 `DESIGN.md` |
| **TASK-TR06** | 全量验证、独立 Code Review 与文档同步 | Gemini + Codex Review | 全量 Java 测试、JAR 打包、桌面测试构建、`codex exec review`、`docs/PROJECT.md`、`docs/PROGRESS.md`、`docs/TECH_DESIGN.md`、`docs/engineering/` | 零阻塞缺陷，验收文档含明确人工步骤与验证边界 |

## 验证命令清单
- Java 专项测试：`./mvnw -q test -Dtest=TraceStoreTest,TraceCliTest,DesktopTraceTest,AuditLogTest,ReactAgentTest,PlanExecuteAgentTest,TeamOrchestratorTest`
- Java 全量测试：`./mvnw -q test`
- JAR 打包：`./mvnw -q package -DskipTests`
- 桌面端测试与构建：`cd desktop && npm test && npm run build`
- 独立代码审查：`codex exec review --uncommitted`
