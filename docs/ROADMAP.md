# XhlCLI 路线图

路线图描述交付顺序，不代表计划能力已经实现。状态以源码、测试、CHANGELOG 和发布记录为准。

| 优先级 | 阶段 | 状态 | 交付目标 |
|---|---|---|---|
| P0 | [Phase 00](prd/phase-00-project-foundation.md) | 已交付（2026-08-25，v0.1.0） | Java 21 工程、CLI 元信息、测试与 CI 基线 |
| P0 | [Phase 01](prd/phase-01-terminal-chat.md) | 已交付（2026-08-26，v0.2.0） | 流式终端对话与首个模型 Provider (DeepSeek) |
| P0 | [Phase 02](prd/phase-02-react-agent.md) | 已交付（2026-08-27，v0.2.0） | 受控 ReAct 执行循环、结构化 Tool Call/Observation 与终止控制 |
| P0 | [Phase 03](prd/phase-03-local-tools.md) | 已交付（2026-08-29，v0.2.0） | 9 个本地开发工具（文件读写、补丁、命令执行、代码搜索、Git Diff 等） |
| P0 | [Phase 04](prd/phase-04-safety-and-approval.md) | 已交付（2026-08-30，v0.2.0） | 工作区路径越界防护、CommandGuard、审计日志与终端人工审批 (HITL) |
| P0 | [Phase 05](prd/phase-05-context-and-memory.md) | 已交付（2026-09-02，v0.3.0） | Token 预算管理、层级上下文组装、长期记忆持久化与对话自动压缩 |
| P0 | [Phase 06](prd/phase-06-code-search.md) | 已交付（2026-09-07，v0.4.0） | Ripgrep/Java 双引擎精准检索、代码探索流水线、无结果建议与 `/search-text` |
| P1 | [Phase 07](prd/phase-07-codebase-rag.md) | 已交付（2026-09-10，v0.5.0） | SQLite + AST 增量语义索引、混合加权检索、`/index`、`/search` |
| P1 | [Phase 08](prd/phase-08-plan-and-execute.md) | 已交付（2026-09-11，v0.6.0） | DAG 拓扑分层调度、Kahn 算法批次、HITL 审阅交互、重排熔断保护与 `/plan` |
| P1 | [Phase 09](prd/phase-09-parallel-execution.md) | 已交付（2026-09-14，v0.7.0） | 有界受控并发调度 (Bounded Parallelism)、乱序执行保序归并、超时隔离与取消传播 |
| P1 | [Phase 10](prd/phase-10-multi-agent.md) | 已交付（2026-09-16，v0.8.0） | Multi-Agent 协作（1+2+1 体系、最小交接包、审查熔断循环、Worker 池并发与 `/team`） |
| P1 | [Phase 11](prd/phase-11-multi-model.md) | 已交付（2026-09-18，v0.9.0） | 多模型路由与能力声明（OpenAI/Anthropic/Ollama、ModelCapabilities、注册中心与 `/model`） |
| P1 | [Phase 12](prd/phase-12-mcp.md) | 已交付（2026-09-21，v0.10.0） | MCP 协议集成、双通道传输、工具发现与调用、生命周期管理与 `/mcp` |
| P1 | [Phase 13](prd/phase-13-web-and-browser.md) | 已交付（2026-09-22，v0.11.0） | SSRF 围栏、多搜索引擎抽象、受限正文抽取、CDP 浏览器控制台与 `/browser` |
| P2 | [Phase 14](prd/phase-14-skills-and-prompts.md) | 已交付（2026-10-05，v0.12.0） | Skill 与 Prompt 分层（8 层确定性装配、不可变安全底线、三层覆盖、按需加载与 `/skill` `/prompt`） |
| P2 | [Phase 15](prd/phase-15-terminal-productization.md) | 已交付（2026-10-06，v0.13.0） | 终端产品化与交互治理（JLine 4 动态状态栏、双模渲染抽象、Markdown 代码框与表格对齐、Git Diff 着色、SafeHistory 与 Tab 补全、HITL 恢复与 `/history`） |
| P2 | [Phase 16](prd/phase-16-lsp-and-snapshots.md) | 已交付（2026-10-07，v0.14.0） | 隔离快照与版本恢复（JGit 纯 Java 隔离快照、零宿主 Git 污染、多轮版本精确还原、保护快照、自愈工具 `revert_turn` 与 `/snapshot` `/restore`） |
| P2 | [Phase 17](prd/phase-17-runtime-and-multimodal.md) | 已交付（2026-10-07，v0.15.1） | Runtime 与多模态（Phase 17A: SQLite 后台持久任务、租约恢复、本地环回 API 与 SSE 游标流；Phase 17B: 图片多模态上下文预处理、Alpha Flatten、缩放压缩、剪贴板抓图与视觉防御护栏） |
| P2 | [Phase 18](prd/phase-18-open-source-release.md) | 已交付（2026-10-07，v1.0.0） | 开源发行与发布工程（Impeccable 静态官网、交互式终端模拟器、指令速查表、Vercel 部署配置、跨平台 install.sh 脚本与 1.0.0 正式发版） |
| P2 | [v1.0.1 Patch](specs/2026-10-07-v1.0.1-user-config-api-key-design.md) | 已交付（2026-10-07，v1.0.1） | 全局用户配置 ~/.xhlcli/config.json 支持 API Key 与 Provider 凭据级联 |
| P1 | [Phase 19 自动 Team 与重规划](prd/phase-19-team-routing-and-replanning.md) | 已交付（2026-11-06，离线验收见[当前进度](PROGRESS.md)） | 普通输入自动选 Team、失败后调整剩余图、两次上限、成果与权限保留 |
| P1 | [后台只读任务可靠性](plans/2026-11-06-task-background-lifecycle.md) | 已交付（2026-11-06，未打 Tag） | 后台 `/task` 只读隔离、文件锁防重、失联标失败与跨实例取消 |
| P1 | [长期记忆召回](prd/memory-recall.md) | 已交付（2026-11-06，未打 Tag） | 主对话按需语义/词法记忆召回，降低无关条目注入与 Token 消耗 |
| P1 | [桌面端 MVP 与定时任务](prd/desktop-codex-ui.md) | 已交付（2026-11-06，未打 Tag） | Electron/React 桌面端、私有 stdio 协议、技能管理、推理强度与每日定时任务 |
| P2 | [Headroom 工具正文压缩](prd/headroom-context-optimization.md) | 已交付（2026-11-15，未打 Tag） | 可选本机无损工具输出压缩，保留原始历史与调用控制字段 |
| P1 | [桌面 Plan 与 Diff 批注](prd/desktop-plan-diff-annotations.md) | 已交付（2026-11-17，未打 Tag） | Plan 划词批注/双栏精审、备注直接执行与 Diff 行内评论回发 |
| P2 | [多 Agent 最小化评估](prd/multi-agent-minimal-evaluation.md) | 已交付（2026-11-30，未打 Tag） | 分角色 Token/耗时计量与 6 题三组同模型对照评测框架 |
| P1 | [混合分层上下文压缩](prd/hybrid-context-compaction.md) | 已交付（2026-12-02，PR #1 合入） | Token EMA 校准、零 LLM 语义折叠归档与分批滚动摘要回滚 |
| P1 | [Agent 执行轨迹与 `/trace`](prd/agent-trace-observability.md) | 已交付（2026-12-08，未打 Tag） | 本地双轨轨迹存储、CLI `/trace` 四级钻取与桌面端轨迹检查面板 |
| P2 | [Agent 四维自动化评估流水线](prd/agent-evaluation-pipeline.md) | 已交付（2026-12-10，未打 Tag） | 8 题四维客观/效率/安全/决策矩阵、独立评审校准与证据留存 |
| P1 | [Phase 20 Reflexion 跨任务异步反思](prd/phase-20-verification-repair.md) | 已交付（2026-12-16，未打 Tag） | Actor/Evaluator/Self-Reflection 三角色异步反思、项目级情景记忆避坑注入与 `/reflexion` 管理 |
| P1 | [Phase 21 `/learn` 主动学习](prd/phase-21-active-learning.md) | 已完成离线验收（2026-12-18） | 用户从对话中选择要记住的规则，按项目或全局保存 |
| P1 | [v1.1 可信任务生命周期](prd/v1.1-trusted-task-lifecycle.md)（目标 v1.1.0） | 规划中（2026-10-16，设计提案待评审，未实现） | 第一批可信任务生命周期：快照边界 R01、工作区与租约 R02/R03、取消与实际停止 R04/R05、可靠压缩 R06/R07、能力声明校准 |

v1.1 的[需求](prd/v1.1-trusted-task-lifecycle.md)、[拟议设计](specs/2026-10-16-v1.1-trusted-task-lifecycle-design.md)、[实施计划](plans/2026-10-16-v1.1-trusted-task-lifecycle.md)与[验收矩阵](engineering/v1.1-trusted-task-lifecycle-verification.md)为后续独立规划入口；Phase 19 不代表这些修复已完成。历史交付状态保留当时记录；Runtime 入口、实时 SSE、浏览器操作和工具化 Reviewer 的缺口见[审查报告](engineering/xhlcli-claude-qoder-review-2026-10-16.md)，本批只校准相关声明，不补齐这些产品能力。

## 状态定义

- 规划中：已有 PRD，尚未进入实现。
- 设计完成：本期边界与方案已明确，尚未交付代码。
- 发布验证中：实现已存在，正在完成阶段级验收。
- 已交付：代码、测试、文档和阶段验收均已完成。
