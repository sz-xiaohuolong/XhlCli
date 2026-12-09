# Agent 执行轨迹与 `/trace` 可观测性需求（PRD）

> 文档状态：`FROZEN`（用户于 2026-12-08 确认方向并授权沉淀文档、后端实现与桌面端 UI 交付）
> 适用范围：XhlCLI Java 核心引擎（ReAct / Plan / Team）、CLI `/trace` 命令族、Electron/React 桌面端轨迹检查面板
> 关联文档：[技术设计](../specs/2026-12-08-agent-trace-observability-design.md) · [实施计划](../plans/2026-12-08-agent-trace-observability.md)

## 1. 背景与要解决的用户问题

Agent 调试的核心困难在于过程黑盒：当一次任务耗时异常、工具调用走偏、修改引发测试失败或触及迭代上限时，用户和开发者很难回答四个基本问题：

1. **模型这一步看到了什么**：系统提示词、记忆召回、上下文压缩状态与上轮工具输出分别是怎样的？
2. **模型为什么选了这个工具**：模型是否输出了显式推理（`reasoning_content`），传入了哪些参数？
3. **工具实际返回了什么**：策略检查与 HITL 审批结果如何，执行耗时多少，原始输出和截断/折叠后喂给模型的内容有什么差异？
4. **模型看到结果后又怎么想的**：下一轮是基于报错做了有效修复，还是在重复无效动作？

目前 XhlCLI 已有 `RunEvent` 实时事件流、`AuditLog` 工具审计与 `TeamRunMetrics` 内存汇总，但缺乏跨组件关联 ID、持久化完整轨迹与友好的事后排障界面。本需求引入本地优先的执行轨迹（Trace）子系统，在不干扰正常对话的前提下静默记录执行过程，并通过 CLI `/trace` 与桌面端轨迹面板提供逐层钻取的排障体验。

## 2. 目标与非目标

### 目标
- **REQ-TR01（静默全链路采集与关联）**：在 ReAct、Plan 与 Team 执行期间自动采集结构化 Run 与 Span（Context、Iteration、LLM、Tool、SubAgent），将 `runId` / `spanId` 透传至 `AuditLog`，并在异常终态给出 `/trace` 查看提示。
- **REQ-TR02（本地双轨持久存储与安全脱敏）**：索引元信息落盘 SQLite、步级正文归档 JSONL；写入前强制经脱敏过滤，不保存原始图片 Base64；异步单线程写盘，写盘故障降级不阻断主循环，支持按保留策略自动或手动清理。
- **REQ-TR03（CLI 四级渐进钻取 `/trace`）**：提供 `/trace`（默认看最近一次时间线）、`/trace list [--failed] [--mode ...] [--limit N]`、`/trace show <runId>`、`/trace step <n> [runId] [--raw] [--prompt]`、`/trace export [runId] [--format md|json]` 与 `/trace clean [--days N]`，并支持 Tab 补全与帮助说明。
- **REQ-TR04（桌面端轨迹可视化检查器）**：复写/共享同一后端 `TraceStore` 与私有 RPC（`traces.list` / `traces.get` / `traces.step` / `traces.export`），在每轮消息与聊天顶栏提供入口，支持列表筛选、时间线瀑布、单步四问显微镜、原文切换及脱敏导出。
- **REQ-TR05（诚实边界）**：对于未返回显式推理内容（`reasoning_content`）的模型，明确标注“未返回显式思考，仅展示上下文、模型输出与工具参数”，禁止伪造推理过程；对于无法取得精确用量的调用如实标记 `tokensKnown=false`。

### 非目标
- 本期不接入外部云端监控服务（如远程 OTLP Collector、Datadog、Langfuse），但数据模型保留 `parentSpanId` 与 `kind` 字段以便未来无痛扩展 OTLP 导出。
- 本期不新增按模型单价表折算美元/人民币账单功能。
- 本期不修改 `v1.1` 可信任务生命周期与 `Phase 20` 失败反思修复的独立规划边界。

## 3. 验收标准（AC）

- **AC-01（采集完整性）**：执行一次包含多轮工具调用的 ReAct 任务后，`TraceStore` 可查到完整 `TraceRun` 与按序号排列的 `CONTEXT`、`ITERATION`、`LLM`（含 TTFT 与耗时）、`TOOL` Span，且 `AuditLog` 中对应工具审计记录携带相同 `runId` / `spanId`。
- **AC-02（Plan / Team 嵌套追踪）**：执行 `/plan` 或 `/team` 任务后，轨迹包含父级 Run 与步骤/角色级 `SUBAGENT` Span，并能归属子步骤的 LLM 与工具耗时。
- **AC-03（脱敏与容错）**：包含 API Key / Bearer Token 的上下文、工具参数与工具输出写入轨迹及导出报告前均被脱敏；图片附件仅记录元数据而非 Base64；人为制造写盘目录只读/不可写时，Agent 主对话仍正常完成。
- **AC-04（CLI `/trace` 全命令闭环）**：`/trace`、`/trace list --failed`、`/trace show <id>`、`/trace step <n>`（默认折叠与 `--raw` 展开）、`/trace export`（写入工作区 `.evidence/`）、`/trace clean` 均通过自动化测试验证；任务异常结束时终端提示 `/trace`。
- **AC-05（桌面端前后端闭环）**：桌面端完成一轮对话后，Turn 记录携带 `traceRunId`；用户可通过单轮「查看轨迹」或顶栏「执行轨迹」打开面板，完成列表筛选、时间线查看、单步四问检查、原始输出切换及导出；`desktop` 测试与构建全绿。
- **AC-06（零回归）**：既有 Java 全量测试与桌面端测试全部通过，原有未接入 Trace 的历史桌面会话打开时不报错并给出友好空态提示。
