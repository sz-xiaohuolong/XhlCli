<p align="center">
  <img src="docs/assets/xhlcli-hero-banner.png" alt="XhlCLI 本地优先 AI 编程助手" width="100%" />
</p>

<p align="center">
  <a href="pom.xml"><img src="https://img.shields.io/badge/Java-21-1767b3?style=flat-square" alt="Java 21" /></a>
  <a href="desktop/package.json"><img src="https://img.shields.io/badge/Desktop-Electron%2045%20%2B%20React%2019-256a3b?style=flat-square" alt="Electron 45 + React 19" /></a>
  <a href="docs/TECH_DESIGN.md"><img src="https://img.shields.io/badge/Protocol-MCP%202024--11--05-5a4fcf?style=flat-square" alt="MCP 2024-11-05" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-4b5563?style=flat-square" alt="MIT License" /></a>
</p>

<p align="center">
  <a href="#快速开始">快速开始</a> ·
  <a href="#界面与实测展示">界面与实测展示</a> ·
  <a href="#核心能力">核心能力</a> ·
  <a href="#trace-全链路可观测性">/trace 可观测性</a> ·
  <a href="#技术架构">技术架构</a> ·
  <a href="#斜杠指令速查">斜杠指令</a> ·
  <a href="#使用文档">文档索引</a> ·
  <a href="https://github.com/sz-xiaohuolong/XhlCli/issues">问题反馈</a>
</p>

---

**XhlCLI** 是一个运行在本机的 AI 编程助手，同时提供 **macOS 桌面端** 与 **CLI 终端入口**。你可以用自然语言描述工程任务，让它在工作区安全围栏内阅读代码、定位问题、修改文件、执行测试，并通过 **Side-Git 隔离快照** 核对差异与一键撤销，或通过 **`/trace` 轨迹系统** 回溯每一步模型输入、工具调用与耗时。

桌面端与 CLI 共用同一套 Java 21 执行引擎，支持 **DeepSeek、OpenAI、Anthropic 与本地 Ollama**。项目会话、长期记忆、隔离快照与执行轨迹均保存在本机；使用远程模型时，仅向你配置的模型服务发送请求。

---

## 界面与实测展示

### 1. macOS 桌面端：项目会话、工具审批与本轮文件差异

![XhlCLI macOS 桌面端：项目会话、工具执行记录与本轮文件差异](docs/assets/desktop-readme.png)

*真实桌面应用截图：左侧按项目组织会话，中间展示流式回复、可折叠工具参数与结果，右侧支持本轮 Diff 审阅、行内批注与冲突保护撤销。*

### 2. `/trace` 轨迹时间线：耗时拆解、Token 统计与单步四问排查

![XhlCLI 桌面端 /trace 轨迹时间线实测截图](docs/assets/desktop-trace-timeline.jpg)

*真实人工验收截图（macOS `XhlCLI.app` + `deepseek-flash`）：完整记录单次 3 轮迭代 / 4 次工具调用（总耗时 9.36s），展示每步首字延迟（TTFT）、Token 用量、`CONTEXT / LLM / TOOL` 层级 Span、宽屏切换及一键导出脱敏 Markdown / JSON 报告。*

<details>
<summary>查看更多真实界面截图（Plan 计划确认与批注）</summary>

![XhlCLI 桌面端 Plan 计划确认与划词批注](docs/assets/desktop-plan-review.png)

*`/plan` 生成结构化执行步骤后暂停等待人工确认，支持划词批注、红线删除、带备注直接执行或触发重规划；工具自动审批不会绕过计划确认。*

</details>

---

## 快速开始

### 方式一：macOS 桌面端

开发运行需要 **Java 21** 与 **Node.js 22+**（仓库内置 Maven Wrapper `./mvnw`）：

```bash
git clone https://github.com/sz-xiaohuolong/XhlCli.git
cd XhlCli
./mvnw -q package -DskipTests
cd desktop
npm ci
npm start
```

首次启动后：
1. 点击添加本地代码项目目录。
2. 打开 **设置 → 模型与连接**，选择模型提供方并填入模型名、服务地址与 API Key（Ollama 填入本地地址即可），保存并点击测试连接。
3. 新建聊天描述任务；输入框支持 `Enter` 发送、`Shift + Enter` 换行、拖拽/粘贴文件与图片，以及输入 `/` 触发指令补全。

> **免环境运行包（Apple Silicon）**：如需直接分发或双击打开，在仓库根目录构建 JAR 后于 `desktop/` 执行 `npm run package`（原地生成 `desktop/release/bundled/mac-arm64/XhlCLI.app`）或 `npm run distribute`（生成内置 Temurin Java 21 JRE 的 `XhlCLI-0.1.0-mac-arm64.zip`）。当前桌面包仅在 macOS Apple Silicon 上完成实机验收，使用 ad-hoc 签名，无 Developer ID 公证与自动更新；Windows、Intel Mac 及旧版 macOS 尚未实机验收。详见 [桌面运行与分发说明](desktop/README.md)。

### 方式二：CLI 终端

构建可执行 Fat JAR 后，在任意目标项目目录下运行（启动所在目录即当前工作区）：

```bash
./mvnw -q package -DskipTests
export DEEPSEEK_API_KEY="你的 API Key"
java -jar target/xhlcli-1.0.1.jar
```

进入交互终端后：
- 输入 `/help` 查看当前入口支持的全部指令。
- 输入 `/model list` 与 `/model use <模型>` 在运行时动态切换已配置模型（支持 OpenAI、Anthropic、DeepSeek、Ollama）。
- 传入 `--plain` 或在 CI/管道环境中自动切换无 ANSI 转义的纯文本输出模式。

<details>
<summary>配置方式与优先级说明（环境变量 / .env / 全局 config.json）</summary>

CLI 与桌面端共享全局配置文件 `~/.xhlcli/config.json`，同时也支持项目根目录 `.env`：

```json
{
  "providers": {
    "deepseek": {
      "apiKey": "你的 API Key",
      "model": "deepseek-v4-flash",
      "baseUrl": "https://api.deepseek.com"
    }
  }
}
```

- **配置优先级**：进程环境变量 > 项目 `.env` > `~/.xhlcli/config.json` > 默认值（CLI 非敏感启动参数优先）。
- **凭据安全**：API Key 不通过命令行参数传入，输出、审计日志、Prompt 导出与 Trace 轨迹均经过脱敏处理；建议限制 `~/.xhlcli/config.json` 仅本人可读写。
- 对话中输入 `/config` 可核对当前生效的非敏感配置及其来源；运行 `java -jar target/xhlcli-1.0.1.jar --help` 查看全部启动参数。

</details>

---

## 核心能力

| 场景 | 当前源码提供的能力 |
|---|---|
| **代码探索与编辑** | `read_file`、`write_file`、`apply_patch`、`git_diff`、`execute_command`（含子进程树清理）、`glob_files`、`grep_code`（Ripgrep / Java 双引擎）与基于 JavaParser AST + SQLite 的代码库混合检索（`/index`、`/search`） |
| **多模型与多模态** | 统一 `LlmClient` 适配 OpenAI / DeepSeek、Anthropic 原生 `/v1/messages` 与本地 Ollama NDJSON；支持推理强度调节；图片自动做 Alpha 白底平铺与缩放压缩，非视觉模型自动降级占位避免 400 报错 |
| **受控权限与回滚** | 工作区路径越界拦截（`PathGuard`）、危险命令拦截（`CommandGuard`）、SSRF 网络围栏与敏感网页强制审批；Side-Git 将每轮快照隔离存于 `~/.xhlcli/snapshots/`，零污染原仓库 `.git`，冲突检测后可安全撤销 |
| **规划与多 Agent 协作** | `/plan` 先生成有向无环图（DAG）计划并经人工确认/批注再执行；`/team` 采用 `Planner(无工具) + Worker 池(持工具) + Reviewer(无工具)` 1+2+1 协作，支持无依赖步骤并发执行与按 50% 进度阈值区分的失败重规划 |
| **混合上下文与长期记忆** | `TokenBudget` 基于真实 `TokenUsage` 自动做 EMA 校准；优先零 LLM 折叠旧工具观察与大输出归档，再分批滚动摘要；支持项目/全局长期记忆保存与按需召回（`/save`、`/memory`）及可选本机 Headroom 压缩 |
| **MCP 与技能生态** | 完整实现 MCP `2024-11-05`（Stdio 与 Streamable HTTP 传输、工具命名空间隔离、资源读取与热更新）；三层 `SKILL.md`（内置 < 用户 < 项目覆盖）按需加载与 8 层不可变安全系统提示词组装 |
| **全链路 `/trace` 可观测性** | 后台静默记录 ReAct / Plan / Team 全量 Span 与上下文摘要，关联 `AuditLog`；支持终端 `/trace` 四级渐进钻取与桌面端轨迹时间线 / 四问显微镜 / 脱敏导出 |
| **后台任务与定时调度** | CLI `/task` 独立只读分析队列（SQLite 持久状态、崩溃标记与断点查日志）；桌面端侧栏支持按 IANA 时区配置每日定时只读任务 |

---

## `/trace` 全链路可观测性

Agent 调试的核心难点在于过程黑盒。XhlCLI 内置本地优先的 `com.xhlcli.trace` 轨迹子系统，将**热路径静默采集**与**冷路径逐层排障**解耦：

![XhlCLI /trace 执行轨迹双轨采集与四级渐进钻取流程](docs/assets/xhlcli-trace-workflow.png)

- **双轨存储与并发安全**：轻量元数据写入 `~/.xhlcli/traces/index.db`（开启 SQLite `WAL` 模式与 `5s` `busy_timeout`，读写互不阻塞），步级脱敏正文写入 `0600` 权限的 `runs/<runId>.jsonl`（单字段 64KB 截断，默认保留 14 天 / 200 条）；进程内单线程异步写队列 `xhlcli-trace-writer` 写盘失败自动降级，绝不中断主对话。
- **诚实边界与递归脱敏**：所有文本在写入与导出前递归脱敏嵌套/转义 JSON 凭据与图片 Base64；超 100 条消息的上下文保留系统提示与尾部最新轮次；对未返回 `reasoning_content` 的模型如实提示，绝不伪造思考过程。

```bash
# 终端 CLI 四级渐进排查示例
/trace                          # L1：直接查看最近一次执行的时间线与 Span 树
/trace list --failed            # L0：筛选失败或达到迭代上限的历史运行
/trace step 2                   # L2：查看第 2 步四问详情（看到什么 / 为何选工具 / 返回什么 / 下一步）
/trace step 2 --raw --prompt    # L2：展开脱敏后的完整工具返回与上下文消息摘要
/trace export --format md       # L3：二次脱敏导出复现报告到 .evidence/trace-<runId>.md
```

桌面端与 CLI 共用同一份 `TraceStore`：在桌面端点击单轮底部的 **查看轨迹** 或聊天顶栏的 **执行轨迹**（可切换「整个项目 / 本聊天」与「全部 / 仅失败」），即可直接查看 CLI 与桌面端产生的同项目轨迹。

---

## 技术架构

![XhlCLI 四层技术架构总览](docs/assets/xhlcli-architecture-overview.png)

核心架构遵循三条工程约束：
1. **单向依赖分层**：入口层（CLI / Desktop / Runtime API）指向核心引擎与领域接口，领域层不反向依赖 JLine、Electron、OkHttp、SQLite 或具体模型实现；新增模型不改 Agent 主循环，新增工具不改模型客户端。
2. **统一执行与事件模型**：ReAct、Plan、Team 共用不可变 `ChatMessage` / `ToolCall` / `ToolResult` / `RunEvent` 与 `DefaultToolExecutor` 安全管线，确保本地工具与 MCP 外部工具接受同等校验、审批与审计。
3. **本地优先与显式失败边界**：核心存储采用本地文件与嵌入式 SQLite，所有写盘均做路径校验、原子替换或锁保护；不引入云端强依赖，离线测试不消耗外部模型额度。

---

## 斜杠指令速查

| 指令 | 适用入口 | 用途 |
|---|---|---|
| `/trace [list\|show\|step\|export\|clean]` | CLI · 桌面端 | 查看执行时间线、单步四问显微镜、筛选失败运行与脱敏导出 |
| `/plan <目标>` | CLI · 桌面端 | 生成结构化任务计划，经人工确认（桌面支持划词批注与备注）后执行 |
| `/team <目标>` | CLI · 桌面端 | 启动 Planner / Worker 池 / Reviewer 多 Agent 协作并支持失败重规划 |
| `/model [list\|status\|use <模型>]` | CLI · 桌面端 | 查看已配置模型能力或动态切换 Provider 与模型 |
| `/mcp [list\|status\|tools\|resources\|read\|restart]` | CLI · 桌面端 | 查看与管理 MCP 外部工具和资源服务 |
| `/skill [list\|show\|enable\|disable\|reload\|run]` | CLI · 桌面端 | 管理复用技能；也支持直接输入 `/<技能名> <任务>` 调用 |
| `/save [--global] <内容>` / `/memory [...]` | CLI · 桌面端 | 保存、搜索、预览召回或清理长期记忆 |
| `/learn [--global] [关注点]` | CLI · 桌面端 | 从最近的对话中提炼候选规则，选中并确认后才保存 |
| `/context` / `/compact` | CLI · 桌面端(`/context`) | 查看上下文预算、校准系数、压缩报告与最近召回记忆 |
| `/index` / `/search` / `/search-text` | CLI | 构建代码库 AST+SQLite 语义索引、混合搜索与精确正则检索 |
| `/snapshot` / `/restore <N>` | CLI（桌面为侧栏 Diff 撤销） | 管理 Side-Git 隔离快照并将工作区恢复到指定轮次之前 |
| `/task [list\|add\|log\|cancel]` | CLI | 后台只读分析任务队列（不开放写文件、命令执行或 MCP） |
| `/browser` / `/prompt` / `/history` / `/config` | CLI | 浏览器沙箱会话管理、8 层系统提示词脱敏导出与配置核对 |

---

### 让 Agent 记住刚才的纠正

如果你刚刚纠正了 Agent 的做法，例如“改前端样式时别动后端接口”，可以在同一聊天中输入 `/learn 修改范围`。不指定关注点时直接输入 `/learn`。当前模型会根据近期对话提出最多三条规则，并说明依据。

先看预览，再复制其中的保存命令。假设这次预览编号为 `abc12345`：

- `/learn save abc12345 1` 只保存第一条；用 `1,3` 选择多条，或用 `all` 保存全部。
- `/learn cancel` 放弃这批候选。重新生成后请使用新编号。
- `/memory list` 查看已保存的规则，`/memory delete <记忆ID>` 删除误存的规则。

默认只保存到当前项目。要让所有项目都能参考，生成预览时使用 `/learn --global`。记忆按相关性召回，不会改写 `AGENTS.md` 或授予额外权限。已经想好规则原文时，直接用 `/save` 即可。详见[使用与验收步骤](docs/engineering/phase-21-active-learning-verification.md)。

---

## 安全模型与使用边界

- **审批与硬策略分离**：默认采用“按需审批”；桌面端可按聊天切换“帮我审批”（自动放行该会话的工具与命令调用），但底层路径越界、危险命令黑名单、敏感网页保护与 `/plan` 计划确认仍强制生效，无法被自动审批穿透。
- **桌面工作区互斥**：同一真实项目目录在桌面端同时仅允许一个活动任务；关闭窗口仅隐藏应用，需从菜单栏退出以结束进程；停止或退出不会自动回滚已落地的文件修改，可通过本轮 Diff 面板确认撤销。
- **可选本机 Headroom 压缩**：默认关闭；需要进一步压缩重复工具正文时可独立启动 Headroom 并在项目 `.env` 设置 `XHLCLI_HEADROOM_ENABLED=true`，服务不可用时自动回退原文。详见 [Headroom 使用与验收](docs/engineering/headroom-context-optimization-verification.md)。
- **CLI 后台只读任务**：`/task` 仅开放只读分析工具，使用独立历史与 SQLite 状态库；`cancel_requested` 表示正在请求停止，`canceled` 才表示本地已终止。详见 [后台任务说明](docs/engineering/task-background-lifecycle-verification.md)。

---

## 使用文档

按需直达对应权威文档：

- **桌面端使用、打包与排障**：[桌面运行与分发说明](desktop/README.md) · [桌面 MVP 验收](docs/engineering/desktop-mvp-verification.md) · [Plan/Diff 批注验收](docs/engineering/desktop-plan-diff-annotations-verification.md) · [桌面定时任务验收](docs/engineering/desktop-schedules-verification.md)
- **可观测性与上下文机制**：[`/trace` 验收与人工步骤](docs/engineering/agent-trace-observability-verification.md) · [混合分层上下文压缩验收](docs/engineering/hybrid-context-compaction-verification.md) · [Headroom 工具正文压缩](docs/engineering/headroom-context-optimization-verification.md)
- **协作、评估、记忆与后台任务**：[Team 自动分流与重规划](docs/engineering/team-routing-and-replanning-verification.md) · [多 Agent 最小化对照评测](docs/engineering/multi-agent-minimal-evaluation-verification.md) · [Agent 四维自动化评估流水线](docs/engineering/agent-evaluation-pipeline-verification.md) · [长期记忆召回说明](docs/engineering/memory-recall-verification.md) · [后台任务生命周期](docs/engineering/task-background-lifecycle-verification.md)
- **参与开发与架构规范**：[项目与文档地图](docs/PROJECT.md) · [技术设计](docs/TECH_DESIGN.md) · [当前执行进度](docs/PROGRESS.md) · [Agent 工作约定](AGENTS.md)
- **安全与反馈**：发现安全漏洞请查阅 [安全策略](.github/SECURITY.md)；普通缺陷与建议请提交 [GitHub Issue](https://github.com/sz-xiaohuolong/XhlCli/issues)（附上 `/trace export` 脱敏报告更利于复现）。

---

## 开发与验证

```bash
# 1. Java 全量测试与 Fat JAR 打包（离线运行，不消耗真实模型额度）
./mvnw test
./mvnw -q package -DskipTests

# 2. 桌面端单元测试、前端构建与 macOS 原地打包
cd desktop
npm test
npm run build
npm run package
```

## 许可证

[MIT](LICENSE)
