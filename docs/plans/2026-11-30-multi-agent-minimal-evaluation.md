# 多 Agent 最小化评估实施计划（Plan）

状态：`COMPLETED`。对应需求：[PRD](../prd/multi-agent-minimal-evaluation.md)；对应设计：[Spec](../specs/2026-11-30-multi-agent-minimal-evaluation-design.md)；实测结论：[验收报告](../engineering/multi-agent-minimal-evaluation-verification.md)。

## 任务拆分

| 任务编号 | 交付内容 | 涉及路径 | 完成标准 |
|---|---|---|---|
| TASK-MAE01 | 新增 `TeamRunMetrics`，改造 `SubAgent` 与 `TeamOrchestrator` 支持按角色累加 Token/耗时与可配置 `workerPoolSize` | `src/main/java/com/xhlcli/team/TeamRunMetrics.java`、`SubAgent.java`、`TeamOrchestrator.java` | 单测覆盖串行、并发、重试、重规划及 `usage.known()==false` 场景；既有测试全绿 |
| TASK-MAE02 | 实现最小化 6 题评测集、三组对照运行器、报告导出与 `TeamEvalMain` / `scripts/team_minimal_eval.py` | `src/main/java/com/xhlcli/team/eval/*.java`、`scripts/team_minimal_eval.py` | `--mode mock` 离线跑通 6 题 × 3 组，生成完整 `report.json` 和 `summary.md`；单元测试覆盖客观断言与报告汇总逻辑 |
| TASK-MAE03 | 打包并执行真实同模型三组对照实测（`--mode real`） | `target/xhlcli-1.0.1.jar`、临时输出目录、验收报告 | 产出真实三组同模型实测数据（完成率、Token、耗时、加速比），无凭据泄漏 |
| TASK-MAE04 | 独立 Code Review + 全量 `./mvnw test` 验证 | 全部变更文件 | 无阻塞性 bug、契约不一致或遗漏测试；全量单测 0 失败 |
| TASK-MAE05 | 沉淀实测验收文档、更新 `TECH_DESIGN.md` 与 `PROGRESS.md` 并同步远程 `origin/main` | `docs/engineering/multi-agent-minimal-evaluation-verification.md`、`docs/TECH_DESIGN.md`、`docs/PROGRESS.md` | 文档含人工验收步骤、业务流程与核心设计；提交并推送至 `origin/main` 核对远程 SHA |
