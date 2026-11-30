# 多 Agent 最小化评估体系需求（PRD）

需求状态：`FROZEN`。确认依据：用户于 2026-11-30 明确要求围绕“任务完成率、Token 消耗、耗时”先落地最小化评估方式，完成三组同模型对照、代码审查与文档同步。

相关文档：[技术方案](../specs/2026-11-30-multi-agent-minimal-evaluation-design.md) · [实施计划](../plans/2026-11-30-multi-agent-minimal-evaluation.md) · [验收与对照报告](../engineering/multi-agent-minimal-evaluation-verification.md)。

## 1. 背景与问题

当前 `xhlcli` 已实现 `TeamOrchestrator`（`1+2+1`：Planner + 2 Worker 池 + Reviewer）与 Phase 19 自动路由/重规划，但存在两处评估缺口：
1. **缺少运行期计量**：`SubAgent` 未累加每次流式调用的 `TokenUsage` 和耗时，`TeamOrchestrator` 返回的 `RunResult` 固定写死 `TokenUsage.unknown()`，无法按角色（Planner / Worker / Reviewer）或整轮统计真实 Token 与耗时。
2. **缺少客观同模型对照基线**：现有 `multi-agent-evaluation.md` 与 `team-routing-and-replanning-verification.md` 均为离线假服务功能验证，缺少针对同一模型在「单 Agent (`ReactAgent`)」「串行 Team (`Worker=1`)」「并行 Team (`Worker=2`)」三组下的客观任务完成率、Token 消耗与耗时对比。

## 2. 目标与范围

### 2.1 本期目标
1. 打通 `SubAgent` 与 `TeamOrchestrator` 的真实 Token 用量与耗时汇总，支持按角色拆解并在 `RunResult` 与最终看板可见。
2. 支持配置 `TeamOrchestrator` 的 Worker 池容量（默认仍为 2，允许设为 1 用于串行对照）。
3. 提供一套最小化、可复跑、基于客观程序断言（不靠模型自评）的 6 题分层评测集与 CLI 运行脚本，支持离线 `mock` 冒烟与真实模型 `real` 三组同模型对照。

### 2.2 本期不做项（明确边界）
- 不新增外部 Maven 依赖、不接入数据库看板或 Web 评测平台。
- 不在本期引入 Reviewer 漏检/误杀的复杂人工标注平台（仅记录客观通过率、重试次数、重规划次数与步骤状态，供人工直接对照 `RunStatus` 与客观断言差异）。
- 不修改单 Agent 或多 Agent 的核心提示词策略以迎合基准题。
- 不提交任何真实 API Key 或敏感凭据。

## 3. 需求列表

| 编号 | 必需行为 |
|---|---|
| REQ-MAE01 | `SubAgent` 累加单次 `execute` 内全部 LLM 调用的调用次数、墙钟耗时与 `TokenUsage`；任一次响应 `usage.known()==false` 时，汇总结果如实标记 `known=false`，不伪造 0 Token。 |
| REQ-MAE02 | `TeamOrchestrator` 支持配置 `workerPoolSize`（默认 2，最小 1），在单次运行中线程安全地汇总 `wallClockMs` 及 `planner`/`worker`/`reviewer` 三类角色的调用次数、耗时与 Token；`RunResult` 返回真实汇总 `TokenUsage` 与总调用次数，并暴露 `lastRunMetrics()`；最终看板附精简统计摘要。 |
| REQ-MAE03 | 内置 6 道覆盖简单单点、串行依赖、独立多分支并行与菱形 DAG 的最小工程评测题，每题在独立临时工作区初始化并使用确定性代码断言（文件存在、精确 JSON/内容、微型 Java 编译运行）判定客观通过与否。 |
| REQ-MAE04 | 评测运行器对同一模型、同一受控工具集执行三组对照：`REACT_SINGLE`、`TEAM_SERIAL_1W`、`TEAM_PARALLEL_2W`，产出脱敏的 `report.json` 与 `summary.md`，包含各组任务完成率、Token 总计/均值/单次成功成本、按角色 Token 拆账、总耗时/平均耗时及并行加速比。 |
| REQ-MAE05 | 提供支持 `--mode mock`（零费用离线确定性复现）与 `--mode real`（复用本机既有模型配置）的统一脚本入口，完整覆盖单测并完成一次三组同模型实测对照记录。 |

## 4. 验收标准

| 验收项 | 给定—操作—可观察结果 | 检查入口 |
|---|---|---|
| AC-MAE01 | Mock 客户端返回已知/未知 `TokenUsage`；执行 `SubAgent` 与 `TeamOrchestrator`（含重试、并发与重规划） | 单元测试校验总 Token、分角色 Token、`known=false` 诚实传播与耗时非负 |
| AC-MAE02 | 构造 `workerPoolSize=1` 与 `workerPoolSize=2` 的 `TeamOrchestrator` 运行独立多步任务 | 单元测试校验池容量生效、并发受限于 1 或 2、旧构造重载兼容 |
| AC-MAE03 | 执行 `--mode mock` 运行 6 题 × 3 组对照 | 离线退出码 0，生成合法 `report.json` 与 `summary.md`，三组结果字段完整、不含凭据 |
| AC-MAE04 | 执行 `--mode real` 使用本机已配置的同一真实模型跑三组对照 | 生成真实对照报告（含客观通过率、真实 Token、耗时与加速比），如实记录成功与失败项 |
| AC-MAE05 | 全量 `./mvnw test` 与独立代码审查 | 既有及新增测试全部通过，无阻塞缺陷，文档与代码同步 |
