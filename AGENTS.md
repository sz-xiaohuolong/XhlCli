# Agent 工作约定

本文件规定 AI 编码 Agent 的工作行为与项目边界。
产品需求、技术方案和实施进度由对应项目文档维护，本文件只保留必要入口和约束。

## 1. 基本行为

- 默认使用简体中文沟通；代码与提交信息遵循项目约定和用户明确要求。
- 先查现有代码和测试，按需查阅相关项目文档；普通单点或局部编码任务不遍历 `docs/`。已有资料能回答的问题，不重复询问用户。
- 只修改当前任务涉及的内容，保留用户已有修改，不顺手进行无关重构。
- 优先沿用项目已有模式，不为假设中的未来需求提前建设复杂抽象。
- 如实说明已完成内容、未完成项和阻塞，不承诺未经实际安排的后台交付。

## 2. 规则与事实来源

- 遵循宿主的指令优先级，读取当前修改范围内适用的项目规则。
- 沿用项目已有的文档路径和职责分工，不创建重复的需求、设计或进度文档。
- 产品预期以已确认的需求为依据；当前实现以代码、配置、测试和运行结果核验。
- 发现文档、代码或用户目标不一致时，说明差异并确定需要修正的事实源，不静默猜测。

## 3. 开始与实施任务

- 开始前确认本次目标、修改范围、验收方式及必要的前置依赖。
- 只加载当前任务需要的上下文；跨会话继续任务时，核对已有进度与实际仓库状态。
- 按最小可验证闭环推进，只实现当前任务实际涉及的层和模块。
- 产品范围、公共契约、数据含义、权限或不可逆影响发生变化时，先明确必要决定，再实施。
- 已有明确授权覆盖本次工作时直接沿用；普通内部实现细节由 Agent 自主决定。
- 待确认方案与当前事实分开记录，未实现、未验证的设计不能写成既成事实。

## 4. 完成与验证

- 执行与本次改动相关、且项目要求的检查，验证受影响的行为和风险。
- 完成声明必须有对应的真实证据；未运行、失败、部分通过和环境限制须明确说明。
- 已有结果仍适用于当前代码、配置和环境时可以复用；变化使证据失效时，重验受影响部分。
- 常规单点或局部编码任务（`Tiny` / `Bounded`）默认不修改 `docs/`；仅在 Complex / Release 路径或用户明确要求时，同步受影响的现有文档和进度记录，说明结果、证据、遗留问题及必要的下一步。
- 检查通过且没有新变化时停止，不无依据地扩大测试或修改范围。
- 当本次改动涉及生产代码（`src/main/**`、`desktop/src/**`、`desktop/electron/**` 或 `desktop/package.json`）且已完成适用测试后，在 macOS arm64 本机默认自动执行 `./mvnw -q package -DskipTests` 与 `cd desktop && npm run package`，原地替换唯一桌面产物 `desktop/release/bundled/mac-arm64/XhlCLI.app`（禁止新建按功能命名的应用副本；仅当用户明确要求更新对外分享包时再追加 `npm run distribute`）。纯文档、注释或仅测试文件改动时跳过桌面端重打；若旧版 `XhlCLI.app` 正在运行导致文件占用或替换失败，需明确提示用户关闭旧应用后重试。

## 5. Git 与敏感信息

- 提交只包含本次任务相关修改，不混入无关格式化、重构或用户未授权的改动。
- 功能开发完成并完成适用检查后，默认提交本次相关改动并推送当前远程分支；核对远程引用后报告提交号。用户另有指示时以其为准。
- 仅在明确授权范围内推送远程或发布版本；已有授权不重复申请，不扩大授权目标。
- 不提交真实密钥、凭证、敏感环境配置或未经脱敏的数据。
- 日志、缓存、依赖目录和生成物按项目的版本控制约定处理。

## 6. 项目文档入口

- [项目定位与文档地图](docs/PROJECT.md)：按职责定位产品需求、技术设计、工程命令与历史制品。
- [当前执行进度](docs/PROGRESS.md)：核对目标版本、任务、验证证据和下一步。
- [当前技术设计](docs/TECH_DESIGN.md)：结合源码核验现有实现；目标方案见对应 Release 文档。
- [Phase 19 需求入口](docs/prd/phase-19-team-routing-and-replanning.md)：本次自动 Team 与失败重规划的需求、方案和验收。
- [Phase 20 需求入口](docs/prd/phase-20-verification-repair.md)：前台单 Agent 的失败反思与修复复验需求草案。
- [v1.1 需求入口](docs/prd/v1.1-trusted-task-lifecycle.md)：本批目标、范围、验收及设计、计划、证据链接。

## 7. 本项目的文档维护约定

- 使用 `vibe-workflow` 时沿用现有目录：需求与验收条件放 `docs/prd/`，目标技术方案放 `docs/specs/`，实施任务放 `docs/plans/`，研究与实际验收证据放 `docs/engineering/`；不创建平行的工作流文档目录或版本正文副本。
- **增量文档命名契约**（新需求四件套共享同一小写连字符 `<slug>`，老文件冻结豁免，新增不合规由 `RepoArchitectureLintTest` 自动拦截）：
  - 需求：`docs/prd/<slug>.md`
  - 设计：`docs/specs/YYYY-MM-DD-<slug>-design.md`
  - 计划：`docs/plans/YYYY-MM-DD-<slug>.md`
  - 验收/调研：`docs/engineering/<slug>-verification.md` 或 `docs/engineering/YYYY-MM-DD-<slug>-research.md`
- `docs/PROJECT.md` 是唯一文档地图与版本追溯索引；`docs/PROGRESS.md` 是唯一当前执行进度。索引只关联事实源，不复制正文或完整进度表，不另建子目录 `README.md` 索引。
- 同一份 PRD 可承接目标说明与行为规格职责，不为模板名称另建内容重复的 Brief/SPEC；小改动复用已有任务记录，不机械生成整套文档。
- 拟议方案保留在 `docs/specs/` 并标明状态；实现并验证后，将成立部分同步到 `docs/TECH_DESIGN.md`。通过需求、验收、任务编号和证据链接追溯版本。
- 已发布材料保留当时的决定、正文和验收结论；历史状态的解释由索引和原证据承接，不将本次整理冒充重新批准、实现或验证。

## 8. 代码图谱检索约定（CodeGraph）

- **结构定位优先使用图谱**：本机已通过 `codegraph init --local-only` 初始化本地索引（`.codegraph/` 由其自身 `.gitignore` 忽略，严禁提交入库）。排查同语言内部的模块机制、跨文件调用链、接口与实现类关系时，优先使用 `codegraph_explore`（或 CLI `codegraph explore` / `callers` / `impact` / `implementations` / `cycles` / `affected`）快速定位源码与调用路径。
- **不把图谱当作全量穷举保证**：`codegraph_explore` 存在单次返回文件数与字符预算上限，且静态 AST 图谱无法自动连通反射、字符串事件分发、配置绑定以及 **Java（`src/main/java`）↔ Electron（`desktop/`）跨进程协议调用**。
- **高风险改动必须全文兜底核验**：凡涉及公共契约修改、符号重命名/删除、全仓影响面评估或 Java/Electron 跨端联动排查时，必须在图谱定位之后补跑全文/正则搜索（`batch_search`）并结合 `read_file` 核对原文；纯日志字面量、配置项与文档检索直接使用原生搜索与 `read_file`。
- **同步与上下文卫生**：MCP 会话运行期间依赖 FSEvents 自动增量同步（默认 2 秒防抖）；若返回结果带待同步过期提示，必须以 `read_file` 读取实时文件为准。升级 `codegraph` CLI 后如 `codegraph status` 提示索引版本过期，执行 `codegraph index` 重建；长会话多次调用 `codegraph_explore` 后注意上下文驻留增长，及时清理或压缩上下文。

<!-- vibe-workflow:stack-rules:start -->
## 项目技术栈与工程规范

- **技术栈**：核心 CLI 与引擎为 Java 21（`pom.xml` `maven.compiler.release=21`，Maven Wrapper `./mvnw`）；桌面端 `desktop/` 为 Electron + React + esbuild（Node 原生 `node --test`）。具体依赖及版本号以 `pom.xml` 与 `desktop/package.json` 为唯一事实源。
- **常用命令**：
  - Java 全量测试：`./mvnw test`；定向测试：`./mvnw test -Dtest=<TestClass>`
  - 构建可执行 Fat JAR：`./mvnw package -DskipTests`（产物 `target/xhlcli-1.0.1.jar`）
  - 离线 Team 验收 / 评测：`python3 scripts/team_acceptance_demo.py`、`python3 scripts/team_minimal_eval.py --mode mock`
  - 桌面端测试、构建与原地重打应用：`cd desktop && npm test`、`cd desktop && npm run build`、`cd desktop && npm run package`（须先构建 Fat JAR，原地替换 `desktop/release/bundled/mac-arm64/XhlCLI.app`）
- **目录边界**：
  - `src/main/java/com/xhlcli/`：核心 Agent、工具、安全围栏、长期记忆、RAG、MCP、Team 编排、桌面桥接与后台任务
  - `src/test/java/com/xhlcli/`：JUnit 5 单元与集成测试（优先隔离临时目录与本地 Mock，不依赖外网付费模型）
  - `desktop/`：Electron/React 桌面适配层，UI 视觉系统规范见 `DESIGN.md`（与技术架构 `docs/TECH_DESIGN.md` 区分）
  - `scripts/`：验收与基准脚本；`docs/`：工程文档事实源（按第 7 节分工）
- **自动化护栏与项目黄金规则**：
  1. 架构包隔离、依赖白名单、Java 21/入口配置、禁止 `StructuredTaskScope`、禁止新增静默 `IOException` 吞吐与凭据泄漏、以及 `README.md`/`docs/` 本地链接完整性与新增文档命名契约由 `RepoArchitectureLintTest` 自动强制检查；Electron 沙箱、权限边界与纯图标按钮无障碍由 `desktop/test/repo-hygiene.test.cjs` 强制检查；`PLANNER`/`REVIEWER` 禁用工具由 `SubAgentTest` 强制检查。
  2. 所有文件写入、命令执行与持久化状态更新须遵循工作区路径校验与锁/原子替换；诊断日志、错误摘要与评测报告严禁写入未脱敏凭据。
  3. 严格区分离线 Mock 验证与真实模型/环境验证；未实际运行的场景不得声明为 `VERIFIED`。
  4. 临时原始日志或截图如需留存，统一放入 `.evidence/`（Git 忽略），文档只保留命令、摘要与指针。
<!-- vibe-workflow:stack-rules:end -->
