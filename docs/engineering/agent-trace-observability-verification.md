# Agent 执行轨迹与 `/trace` 可观测性验收与使用说明

> 日期：2026-12-08 ～ 2026-12-09
> 对应文档：[PRD](../prd/agent-trace-observability.md) · [Spec](../specs/2026-12-08-agent-trace-observability-design.md) · [Plan](../plans/2026-12-08-agent-trace-observability.md)
> 验证状态：`VERIFIED`（离线自动化与本地构建范围）；macOS `XhlCLI.app` 搭配 `deepseek-flash` 的桌面端时间线主路径已由用户实机手动验收通过（截图归档于 [`docs/assets/desktop-trace-timeline.jpg`](../assets/desktop-trace-timeline.jpg)），其余 CLI 实模与多轮异常分支按第 4 节按需补测

## 1. 本次自动化验证清单（已实际执行）

| 检查项 | 命令 | 结果 | 覆盖范围 |
|---|---|---|---|
| Trace 专项测试 | `./mvnw test -Dtest=TraceStoreTest,TraceEngineIntegrationTest,TraceCliTest,DesktopTraceTest` | `25 Tests, 0 Failures, 0 Errors, 0 Skipped` | 双轨 SQLite+JSONL、异步写盘与 `awaitFlush`、嵌套 JSON/Base64 脱敏、超 100 条上下文保留最新轮、64KB 截断、只读降级、ReAct/Plan/Team 嵌套与超时覆盖、`AuditLog` 关联、CLI 全子命令、Desktop `traces.*` RPC 与旧轮次兼容 |
| Java 全量回归 | `./mvnw -q test` | `832 Tests, 0 Failures, 0 Errors, 1 Skipped`（仅既有 `HeadroomLiveTest` 因缺外部服务环境变量跳过） | 全仓库核心引擎、工具、安全、记忆、RAG、MCP、Team、桌面后端与 `CodeSearchGoldenSetTest` 8/8 |
| Fat JAR 打包 | `./mvnw -q package -DskipTests` | `BUILD SUCCESS` | 生成 `target/xhlcli-1.0.1.jar` |
| 桌面端测试与构建 | `cd desktop && npm test && npm run build` | `31 Tests, 0 Fail`；esbuild 产物构建成功 | `trace-utils.mjs` 格式化/拷贝/状态映射、`main.cjs` 白名单放行 `traces.*` 与既有 28 项桌面测试 |
| 独立代码审查 | `codex exec review -c model_reasoning_effort="high" --uncommitted` | 捕获 1 项 P1 + 3 项 P2，均已修复并补齐回归测试 | 见第 2 节 |

## 2. 独立代码审查发现与修复闭环

1. **[P1] 嵌套 JSON 工具消息先拼接角色前缀导致绕过结构化脱敏**：已改为在 `TraceExecution.formatMessageDigest` 中先通过 `TraceStore.redactStructured` 递归脱敏嵌套 JSON 凭据、转义凭据和 `imageBase64` 后再拼接角色前缀；新增 `TraceStoreTest.contextDigestsRedactEmbeddedToolSecretsAndKeepLatestMessagesOver100` 回归验证 JSONL 与 JSON 导出均无泄露。
2. **[P2] 工具完成先封存 `OK` 后被调度器 `TIMEOUT` 覆盖忽略**：为 `TraceExecution.Span` 增加 `forceOverride` 覆盖能力，使 `recordToolOutcome` 在调度器返回 `TIMEOUT/CANCELLED` 时覆盖提前写入的 `OK` Span；新增 `TraceEngineIntegrationTest.schedulerTimeoutOverridesPrematureToolSuccessAndSubagentNextReactionStaysIsolated`。
3. **[P2] 并行子 Agent 共享迭代号导致 `nextReaction` 跨组串连**：`TraceStore.getStepDetail` 改为仅沿相同 `parentSpanId` 查找下一步 `ITERATION` 的子 `LLM` Span，不再误取兄弟 `SUBAGENT` 的回答；同上回归用例已验证。
4. **[P2] 超 100 条消息截断仅保留最早历史丢失当前问题**：改为保留开头系统提示（最多 2 条）+ 明确省略标记 + 尾部最近消息，确保当前问题与最新工具结果始终可见；已在 `TraceStoreTest` 覆盖 105 条消息场景。

## 3. 未覆盖范围（诚实声明）

- 未对真实付费外部模型（如 DeepSeek / OpenAI / Anthropic 线上接口）执行多轮实测。
- 未在真实 macOS 图形桌面中启动 Electron 窗口执行鼠标点击与视觉肉眼核对（已通过 `npm run build`、Node 单测和 Java `DesktopTraceTest` 覆盖前后端契约与工具函数）。
- 未重新打包 macOS `.app` / `.zip` 分发包，也不升级版本号或打 Tag。

## 4. 人工验收步骤（可照单逐项执行）

### 4.1 终端 CLI `/trace` 验收
**启动条件**：已配置有效模型 Key（`.env` 或 `~/.xhlcli/config.json`），且已生成最新 JAR（`./mvnw -q package -DskipTests`）。

1. **启动 CLI 并执行一次带工具调用的任务**
   - 操作：在项目根目录运行 `java -jar target/xhlcli-1.0.1.jar`，输入：`帮我查看 pom.xml 里的 Java 版本和主要依赖`。
   - 预期：正常调用 `read_file` 并给出回答，对话过程不刷出多余调试日志。
2. **验证默认时间线（L1）**
   - 操作：在终端直接输入 `/trace`。
   - 预期：展示最近一次运行的 `runId`、模式（`REACT`）、状态（`COMPLETED`）、总耗时、Token、每步 `TTFT`、工具调用数与父子 Span 树。
3. **验证单步四问显微镜（L2）**
   - 操作：输入 `/trace step 1`，再输入 `/trace step 1 --raw --prompt`。
   - 预期：默认输出「1. 输入上下文 / 2. 模型输出与决策 / 3. 工具执行与返回 / 4. 下一步动作」且折叠长正文；对于不支持显式推理的模型明确提示「该模型未返回显式思考内容」；加上 `--raw --prompt` 后展开上下文消息摘要和完整工具返回。
4. **验证历史列表与筛选（L0）**
   - 操作：输入 `/trace list` 和 `/trace list --failed`。
   - 预期：`/trace list` 列出近期运行；`/trace list --failed` 仅列出 `FAILED` / `LIMIT_REACHED` 运行（若无则提示暂无）。
5. **验证脱敏导出（L3）**
   - 操作：输入 `/trace export --format md`（也可试 `--format json`）。
   - 预期：提示导出到 `.evidence/trace-<runId>.md`，打开文件确认内容完整且不包含真实 API Key。
6. **验证 Tab 补全与清理**
   - 操作：输入 `/trace ` 后按 `Tab`；再测试 `/trace clean --days 14`。
   - 预期：补全 `list / show / step / export / clean` 子命令；清理命令正常返回已清理数量。

### 4.2 桌面端 UI 轨迹检查面板验收
**启动条件**：已完成 `./mvnw -q package -DskipTests` 与 `cd desktop && npm run build`。

1. **启动桌面端**
   - 操作：在 `desktop/` 目录运行 `npm start`。
   - 预期：桌面窗口正常启动，聊天顶栏右侧（打开终端按钮旁）显示「执行轨迹」按钮。
2. **发起一轮对话并从单轮消息进入轨迹**
   - 操作：选择一个项目，发一条会触发读文件或列目录的消息，等待完成后点击该轮消息底部「查看轨迹」按钮。
   - 预期：右侧滑出轨迹面板（默认标准宽度，若 Diff 面板开着会自动切换互斥），显示本轮耗时、Token、迭代数、工具数与每步耗时条。
3. **验证四问显微镜与原文切换**
   - 操作：点击任意一个 Step 卡片进入单步详情，核对 1～4 四张卡片；点击工具区块的「加载完整原始返回」按钮；点击「上一步 / 下一步」和「复制」按钮。
   - 预期：四问信息清晰完整；原始返回按需加载；复制后剪贴板为结构化四问文本。
4. **验证项目/会话列表与导出**
   - 操作：点击「历史列表」，切换「全部 / 仅失败」与「整个项目 / 本聊天」（在「整个项目」下应也能看到刚才 CLI 跑出的轨迹）；回到时间线点「导出 MD」。
   - 预期：筛选即时生效，导出提示 `.evidence/trace-<runId>.md` 路径；切换「标准 / 加宽 / 全屏」及按 `Esc` 键关闭面板均正常。
5. **验证历史旧对话兼容**
   - 操作：点开一条本次改动前的旧聊天记录，点击旧轮次的「查看轨迹」。
   - 预期：不报错，友好提示该历史轮次暂无轨迹，并提供「查看当前项目历史轨迹」跳转按钮。
