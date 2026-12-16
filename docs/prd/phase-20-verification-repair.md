# Phase 20：基于 Reflexion 的跨任务异步反思与情景记忆避坑闭环

需求状态：`FROZEN`（2026-12-16 重构为 Reflexion 三角色跨任务异步闭环方案）。

## 1. 背景与目标

原 Phase 20 草案仅聚焦同轮指定测试的同步修复复验，不沉淀跨任务经验。当单 Agent（`ReactAgent`）在不同轮次（Next Trial）或不同会话（Next Session）反复遇到同类项目陷阱（如构建命令参数错误、路径约定、特定测试环境约束、工具误用）时，仍会重复踩坑。

本期参考 **Reflexion（Shinn et al., NeurIPS 2023）** 架构，为 `ReactAgent` 建立本地优先的**三角色异步反思闭环**：

1. **Actor（执行者）**：由现有 `ReactAgent` 承担，正常执行 ReAct 轨迹；在发起模型请求前，从情景记忆缓冲区按需召回高相关历史教训注入上下文；在单轮结束后，将脱敏轨迹异步提交给后台反思引擎，不阻塞前台交互。
2. **Evaluator（评估器）**：对整条已完成轨迹做确定性评估，结合终态、停止原因与工具调用错误序列给出结构化结果（`SUCCESS` / `RECOVERED_WITH_DETOUR` / `PARTIAL_FAILURE` / `FAILED` / `SKIPPED`）与分数（`0.0 ~ 1.0`），并判定是否需要触发反思。
3. **Self-Reflection（反思器）**：仅在 Evaluator 判定需要反思时，于后台线程发起一次**无工具调用**的模型反思请求（带结构化降级兜底），提炼「失败现象、根因分析、避坑教训、检索标签」，脱敏后写入项目级**情景记忆缓冲区（Episodic Memory Buffer）**。

## 2. 功能需求

| 需求编号 | 能力 | 行为要求 |
|---|---|---|
| REQ-RFX-01 | 轨迹捕获与异步调度 | `ReactAgent` 每轮结束采集轻量脱敏轨迹快照并提交后台单线程守护队列；前台立即返回，反思异常绝不阻断或污染主会话。 |
| REQ-RFX-02 | 确定性轨迹评估（Evaluator） | 区分终态失败（`FAILED`/`LIMIT_REACHED`/`TIMEOUT`）、过程踩坑未恢复（工具报错/非 0 退出码）、踩坑后修复、干净成功与显式跳过（用户取消 `CANCELED`、输入无效、HITL 拒绝权限）。干净成功与跳过项不消耗反思 Token。 |
| REQ-RFX-03 | 结构化自我反思（Self-Reflection） | 后台发起无工具 LLM 调用生成 JSON 教训（`symptom`、`rootCause`、`lesson`、`tags`、`confidence`）；模型输出非 JSON 或调用失败时采用确定性降级记录或安全放弃，不抛出未捕获异常。 |
| REQ-RFX-04 | 情景记忆缓冲区（Episodic Memory Buffer） | 按项目工作区隔离持久化至 `<project>/.xhlcli/reflexion/episodes.jsonl`（可配置覆写路径）；采用锁、原子替换、防符号链接、`0600` 权限与 `SecretRedactor` 脱敏；支持滑动窗口容量上限（默认 50 条）与同根因去重更新。 |
| REQ-RFX-05 | Next Trial / Next Session 避坑注入 | `ReactAgent` 请求模型前按词法+标签相关度召回最多 `topK`（默认 3）条教训，在 `TokenBudget` 校准硬预算内以 `USER` 角色参考块注入（明确声明不覆盖系统与项目规则），不污染 `committedHistory`，并写入 Trace `CONTEXT` 元数据。 |
| REQ-RFX-06 | 可观测与管理入口（CLI + 桌面端） | 提供 `/reflexion [list\|status\|show\|delete\|clear\|wait]` 命令族（含 Tab 补全）及环境变量开关（默认开启，可关闭）；桌面端复用同一项目级引擎与 `/reflexion` 本地管理命令。 |

## 3. 验收标准

| 编号 | 给定条件 | 执行操作 | 预期结果 |
|---|---|---|---|
| AC-RFX-01 | Actor 执行某任务失败或工具连续报错 | 轮次结束 | 前台立即返回 `RunResult`；Evaluator 判低分并触发异步 Self-Reflection，后台将脱敏教训持久化写入 `episodes.jsonl`。 |
| AC-RFX-02 | Actor 执行干净成功或被用户取消 / 权限拒绝 | 轮次结束 | Evaluator 判定 `shouldReflect = false`，不发起反思 LLM 调用，不写入噪声教训。 |
| AC-RFX-03 | 缓冲区已有与当前任务相关的历史教训 | 同会话 Next Trial 或重启新会话执行同类任务 | 请求发往 `LlmClient` 的消息列表中包含该教训参考块（非 `SYSTEM` 角色），且 `committedHistory` 不含该参考块，总 Token 不超过 `TokenBudget` 硬预算。 |
| AC-RFX-04 | 轨迹或模型输出包含 API Key / Bearer Token / 私钥 | 触发反思并写入缓冲区 | 磁盘 `episodes.jsonl` 与 `/reflexion show` 输出中全部敏感凭据均已脱敏，无明文泄漏。 |
| AC-RFX-05 | 缓冲区写入超过容量上限或出现重复教训 | 持续追加反思条目 | 滑动窗口淘汰旧条目且不超上限；相同/高度重复教训合并去重，不无限膨胀。 |
| AC-RFX-06 | CLI 与真实 JAR 离线闭环 | 运行 `/reflexion list` / `status` / `show` / `clear` 及模拟两轮会话（第 1 轮失败→异步反思→第 2 轮新进程注入教训避坑） | 跨进程重启后第 2 轮确实接收到第 1 轮写入的避坑教训并成功完成任务，命令输出与落盘文件一致。 |

## 4. 非目标

- 不引入额外第三方依赖（仅复用 Java 21 标准库与既有 Jackson）。
- 不做全局跨项目自动共享教训（首版严格按项目工作区隔离，防止不同仓库规则串台）。
- 不将反思自评替代真实测试/命令退出码作为“任务已通过”的依据。
- 不在本期改造 Team 或 Plan 子系统的内部编排循环（保持与现有 `ReactAgent` 主循环无缝协同）。
