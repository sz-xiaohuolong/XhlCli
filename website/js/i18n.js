/**
 * XhlCLI Official Website - Bilingual Content & Data (zh-CN / en)
 */

export const I18N = {
  'zh-CN': {
    metaTitle: 'XhlCLI | 本机运行的 AI 编程助手，桌面与终端合二为一',
    metaDesc: 'XhlCLI 是本机优先的 AI 编程助手，提供 macOS 桌面应用与 CLI 终端双入口，共用 Java 21 执行引擎，内置 Side-Git 隔离快照、/plan 计划批注、/team 多智能体协作与 /trace 全链路轨迹排查。',
    skipLink: '跳至正文内容',
    brandAria: 'XhlCLI 首页',
    navAria: '主导航',
    navMenu: '菜单',
    navWorkbench: '实景体验',
    navCapabilities: '核心能力',
    navArchitecture: '架构与安全',
    navCommands: '指令速查',
    navQuickstart: '快速上手',
    langSwitchAria: '切换界面语言',

    heroTitle: '本机运行的 AI 编程助手，桌面与终端合二为一',
    heroSubtitle: '共用同一套 Java 21 执行引擎，支持隔离快照撤回、计划批注与全链路轨迹排查。',
    heroCta: '立即安装体验',

    workbenchTabsAria: '产品实景视图',
    tabDesktop: 'macOS 桌面端',
    tabTrace: '/trace 轨迹时间线',
    tabPlan: '/plan 计划批注',
    tabCli: 'CLI 交互演练',

    zoomDesktopAria: '放大查看 macOS 桌面端截图',
    zoomTraceAria: '放大查看 /trace 执行轨迹截图',
    zoomPlanAria: '放大查看 /plan 计划审阅截图',
    zoomArchAria: '放大查看 XhlCLI 四层技术架构图',
    zoomHint: '点击放大查看矢量高清图',

    altDesktop: 'XhlCLI macOS 桌面端：左侧按项目组织会话，中间展示流式工具执行记录，右侧审阅本轮文件差异与撤销',
    captionDesktop: 'macOS 桌面端工作台：左侧按项目组织会话，中间展示工具调用与审批记录，右侧审阅本轮文件 Diff 并支持冲突保护撤销。',
    altTrace: 'XhlCLI 桌面端 /trace 轨迹时间线，展示首字延迟、Token 用量与 CONTEXT/LLM/TOOL 层级 Span 及单步四问显微镜',
    captionTrace: '/trace 轨迹时间线与四问显微镜：清晰展示每轮迭代、首字延迟（TTFT）、Token 消耗与层级 Span，支持一键导出脱敏报告。',
    altPlan: 'XhlCLI /plan 结构化计划审阅界面，支持划词批注、红线删除与确认后执行',
    captionPlan: '/plan 计划确认界面：先输出结构化执行步骤，人工划词批注或红线删改后再放行；即使开启自动审批也不会绕过计划确认。',
    altArch: 'XhlCLI 完整四层技术架构总览：1. 入口层、2. 核心执行层、3. 扩展能力层、4. 基础设施与观测层（/trace、多层安全围栏与 Side-Git 隔离快照）',
    captionArch: '完整四层技术架构矢量图：单向依赖分层，新增模型不改主循环，新增工具不改模型客户端。',

    altArtSidegit: 'Side-Git 隔离保护视觉示意：原项目代码仓库与本机独立快照恢复仓平行分离',
    artCaptionSidegit: '原仓库 .git 保持原样，所有编辑快照独立保存在 ~/.xhlcli/snapshots/ 并支持冲突校验回滚。',
    altArtTeam: '1+2+1 多智能体协作结构视觉示意：规划节点并行分流至两个执行节点并汇聚到独立审查透镜',
    artCaptionTeam: 'Planner 与 Reviewer 强制禁用本地工具权限，仅 Worker 池在安全围栏内读写代码与运行测试。',
    altArtEngine: '本机优先 AI 编程引擎概念视觉：单一核心连接桌面与终端并扩展多模型与 MCP 生态',

    cliScenarioAria: '选择终端演练场景',
    scenTrace: '/trace 排障',
    scenTeam: '/team 协作',
    scenRestore: '/restore 回滚',
    scenVision: '@image 护栏',
    cliReplay: '重新播放',

    capHeading: '可控、可查、本地优先的工程体验',
    capSubheading: '把模型执行过程从黑盒变成清晰的本地工作流：动手前先确认，改坏随时撤回，出问题有轨迹可查。',

    featSidegitTitle: '隔离快照保护，改动随时安全撤回',
    featSidegitDesc: '每轮修改前，Side-Git 自动把工作区状态保存到本机 ~/.xhlcli/snapshots/ 独立仓库中，完全不触碰你项目原有的 .git 历史与暂存区。发现误改或编译失败时，命令行用 /restore 或在桌面端右侧 Diff 面板一键撤回，并在恢复前做冲突检查。',
    featSidegitPt1: '零污染原仓库 Git 提交树、分支与暂存区',
    featSidegitPt2: '桌面端支持本轮文件级 Diff 审阅与行内批注',
    featSidegitPt3: '恢复前自动建立保护快照并检测外部手动修改冲突',
    sidegitVisualAria: 'Side-Git 隔离快照与原仓库分离示意',
    diagRepoLabel: '你的代码仓库 (.git)',
    diagRepoNote: '分支、暂存区与提交记录保持原样',
    diagSidegitLabel: 'Side-Git 隔离仓 (~/.xhlcli/snapshots/)',
    diagStep1: '每轮编辑前自动记录基线',
    diagStep2: '审阅差异与冲突校验',
    diagStep3: '按需精准还原修改与误删文件',

    featTraceTitle: '全链路 /trace 轨迹，把每一步摊开排查',
    featTraceDesc: '后台静默采集 ReAct、Plan 与 Team 全量执行 Span。元数据写入 SQLite WAL 索引库，脱敏正文落在本地 0600 权限 JSONL 日志中。桌面端与 CLI 共用同一份 TraceStore，从列表筛选、时间线到单步四问逐层钻取。',
    featTracePt1: '单线程异步写队列，写盘失败自动降级，不阻塞主对话',
    featTracePt2: '写入与导出前递归脱敏凭据、Authorization 头与图片 Base64',
    featTracePt3: '对未返回 reasoning_content 的模型如实提示，不伪造思考过程',
    traceLevelAria: '选择 /trace 排查层级',

    featCol1Title: '先确认计划，再分角色协同执行',
    featCol1Desc: '小改动用 ReAct 直接闭环，复杂重构切到 /plan 或 /team。/plan 生成有向无环图步骤并暂停等待人工批注；/team 采用 Planner（无工具）、Worker 池（持本地工具）与 Reviewer（无工具）1+2+1 协作，无依赖步骤并发执行，失败时按 50% 进度阈值决定局部修补还是重规划。',
    rolePlanner: '仅规划与拆解步骤，SubAgent 层强制禁用本地工具',
    roleWorker: '受安全围栏约束，执行代码读写、检索与测试验证',
    roleReviewer: '独立审查验收标准与改动质量，强制禁用本地工具',

    featCol2Title: '多模型自由切换，开放 MCP 与技能扩展',
    featCol2Desc: '统一 LlmClient 适配 DeepSeek、OpenAI、Anthropic 原生接口与本地 Ollama，支持运行时 /model use 动态切换。内置 MCP 2024-11-05（Stdio 与 Streamable HTTP）与三层 SKILL.md 按需加载，配合 EMA 校准的上下文预算、AST+SQLite 代码索引与长期记忆召回，长对话依然稳定。',
    ecoModelsLabel: '模型兼容',
    ecoModelsVal: 'DeepSeek、OpenAI、Anthropic、本地 Ollama 与推理强度调节',
    ecoMcpLabel: '外部生态',
    ecoMcpVal: 'MCP 2024-11-05 工具/资源热更新，内置 < 用户 < 项目三层 Skill',
    ecoContextLabel: '上下文与记忆',
    ecoContextVal: '零 LLM 旧观察折叠、滚动摘要、/save 长期记忆与可选本机 Headroom 压缩',

    archHeading: '清晰分层与不可穿透的安全边界',
    archSubheading: 'macOS 桌面端、CLI 终端与本地 Runtime API 共享同一套核心引擎，所有本地工具与外部 MCP 工具走同一条安全校验与审计管线。',
    prin1Title: '审批与硬策略分离',
    prin1Desc: '默认按需审批；即使桌面端开启会话级自动审批，PathGuard 路径越界拦截、CommandGuard 危险命令黑名单、SSRF 围栏与 /plan 计划确认依然强制生效。',
    prin2Title: '本地存储，凭据脱敏',
    prin2Desc: '会话、记忆、快照与轨迹均存储在本地文件与嵌入式 SQLite，不引入云端强依赖；API Key 不经命令行参数传入，日志与导出报告均自动脱敏。',
    prin3Title: '只读后台任务隔离',
    prin3Desc: 'CLI /task 后台队列与桌面端按 IANA 时区运行的每日定时任务均严格限定在只读分析权限内，不开放写文件、命令执行或外部 MCP 写操作。',

    cmdHeading: '斜杠指令速查',
    cmdSubheading: '按场景筛选或输入关键字检索，点击任意指令即可复制语法。',
    cmdFilterAria: '按类别筛选指令',
    catAll: '全部',
    catWorkflow: '规划与协作',
    catTrace: '轨迹与快照',
    catContext: '记忆与检索',
    catExt: '模型与扩展',
    cmdSearchLabel: '搜索斜杠指令',
    cmdSearchPlaceholder: '搜索 /trace、/plan、/mcp...',
    cmdTableCaption: 'XhlCLI 斜杠指令速查表',
    colCmd: '指令',
    colEntry: '适用入口',
    colDesc: '用途说明',
    colExample: '示例',
    cmdEmpty: '未找到匹配的指令，请换个关键字试试。',
    cmdCopied: '已复制指令：',
    cmdCountTpl: '显示 {shown} / {total}',

    qsHeading: '几分钟在本地跑起来',
    qsSubheading: '当前以命令行安装与 GitHub 源码构建为主。核心引擎基于 Java 21，仓库内置 Maven Wrapper，无需单独安装 Maven。',
    installMethodAria: '选择安装或构建方式',
    instCliSource: '源码运行 CLI',
    instCliScript: '命令行安装脚本',
    instDesktopSource: '启动 macOS 桌面端',
    copyBtn: '复制命令',
    copiedBtn: '已复制',
    qsStepsTitle: '首次配置三步走',
    qsStep1: '准备 Java 21 环境（如需启动桌面端，额外准备 Node.js 22+）。',
    qsStep2: '配置模型服务：CLI 可设置 DEEPSEEK_API_KEY 或写入 ~/.xhlcli/config.json；桌面端直接在「设置 → 模型与连接」填写并测试连接（支持 DeepSeek、OpenAI、Anthropic 与本地 Ollama）。',
    qsStep3: '在项目目录中直接输入自然语言任务，或输入 /help、/plan、/trace 探索完整指令。',
    qsGithubCta: '前往 GitHub 查看源码与文档',

    footerDesc: '开源本机 AI 编程助手，Java 21 核心引擎与 Electron + React 桌面端，基于 MIT 许可证分发。',
    footerProjectTitle: '项目',
    footerGithub: 'GitHub 仓库',
    footerDocs: '使用文档',
    footerIssues: '问题反馈',
    footerLicense: 'MIT 许可证',
    footerCommunityTitle: '作者与交流',
    footerBilibili: 'B站主页（视频演示与更新）',
    footerWechat: '微信公众号：小火龙AI 手记',
    footerEmail: '联系邮箱：szxiaohuolong@gmail.com',
    footerCredit: 'Java 21 · Electron 45 · React 19 · MCP 2024-11-05',

    dialogClose: '关闭',
    dialogCloseAria: '关闭预览弹窗',
    wechatTitle: '关注微信公众号',
    wechatDesc: '在微信中搜索以下公众号名称，获取 XhlCLI 架构拆解与版本更新记录：',
    wechatCopy: '复制名称',
    wechatCopiedAnnounce: '已复制公众号名称：小火龙AI 手记',
    installCopiedAnnounce: '已复制安装命令到剪贴板',
    langAnnounce: '已切换为简体中文',

    installMethods: {
      'cli-source': {
        code: `git clone https://github.com/sz-xiaohuolong/XhlCli.git\ncd XhlCli\n./mvnw -q package -DskipTests\nexport DEEPSEEK_API_KEY="your-api-key"\njava -jar target/xhlcli-1.0.1.jar`,
        note: '在任意目标项目目录运行 Fat JAR，启动所在目录即当前受保护的工作区。支持 --plain 纯文本模式与全局 ~/.xhlcli/config.json。'
      },
      'cli-script': {
        code: `curl -fsSL https://raw.githubusercontent.com/sz-xiaohuolong/XhlCli/main/install.sh | bash`,
        note: '适用于 macOS / Linux（需已安装 Java 21+）。安装到 ~/.xhlcli/bin/xhlcli；若线上 Release 尚未发布二进制包，请在克隆仓库目录内运行以自动从源码打包。'
      },
      'desktop-source': {
        code: `git clone https://github.com/sz-xiaohuolong/XhlCli.git\ncd XhlCli\n./mvnw -q package -DskipTests\ncd desktop && npm ci && npm start`,
        note: '桌面端已在 macOS Apple Silicon 上完成实机验收；如需生成独立应用包，可在 desktop/ 目录执行 npm run package。'
      }
    }
  },

  en: {
    metaTitle: 'XhlCLI | Local-first AI coding agent for desktop and terminal',
    metaDesc: 'XhlCLI is a local-first AI coding agent offering both a macOS desktop app and a CLI terminal powered by a single Java 21 engine, with Side-Git isolated snapshots, /plan review, /team collaboration, and /trace observability.',
    skipLink: 'Skip to main content',
    brandAria: 'XhlCLI Home',
    navAria: 'Primary',
    navMenu: 'Menu',
    navWorkbench: 'Preview',
    navCapabilities: 'Capabilities',
    navArchitecture: 'Architecture',
    navCommands: 'Commands',
    navQuickstart: 'Quick start',
    langSwitchAria: 'Switch language',

    heroTitle: 'Local-first AI coding agent for desktop and terminal',
    heroSubtitle: 'One Java 21 engine for macOS desktop and CLI, with isolated snapshots, annotated plans, and full execution traces.',
    heroCta: 'Get started',

    workbenchTabsAria: 'Product preview views',
    tabDesktop: 'macOS Desktop',
    tabTrace: '/trace Timeline',
    tabPlan: '/plan Review',
    tabCli: 'CLI Simulator',

    zoomDesktopAria: 'Inspect macOS desktop screenshot at full size',
    zoomTraceAria: 'Inspect /trace timeline screenshot at full size',
    zoomPlanAria: 'Inspect /plan review screenshot at full size',
    zoomArchAria: 'Inspect XhlCLI four-layer architecture diagram at full size',
    zoomHint: 'Click to inspect HD vector',

    altDesktop: 'XhlCLI macOS desktop app showing project sessions on the left, streaming tool execution in the center, and turn diff review on the right',
    captionDesktop: 'macOS desktop workspace: project-scoped sessions on the left, streaming tool calls and approvals in the center, and turn-level diff review with conflict-checked rollback on the right.',
    altTrace: 'XhlCLI desktop /trace timeline showing TTFT, token usage, hierarchical CONTEXT/LLM/TOOL spans, and Step 2 four-question inspector',
    captionTrace: '/trace timeline & four-question inspector: shows iteration timing, TTFT, token breakdown, and nested spans, with one-click redacted Markdown or JSON export.',
    altPlan: 'XhlCLI /plan review view supporting inline text annotations, strike-through edits, and approval before execution',
    captionPlan: '/plan review interface: pauses with structured steps for inline annotations or strike-through edits before touching code. Auto-approval never bypasses plan confirmation.',
    altArch: 'XhlCLI complete four-layer architecture overview covering Entrypoints, Core Engine, Extensions, and Infrastructure & Observability',
    captionArch: 'Complete four-layer vector architecture: unidirectional dependencies keep model providers, tools, and UI adapters cleanly decoupled.',

    altArtSidegit: 'Editorial sculpture illustrating separation between the user git repository and the isolated Side-Git snapshot chamber',
    artCaptionSidegit: 'Your repository .git stays untouched while all turn snapshots live in ~/.xhlcli/snapshots/ with conflict checks.',
    altArtTeam: 'Editorial sculpture depicting 1+2+1 orchestration branching from a planner to parallel workers and converging into an independent reviewer',
    artCaptionTeam: 'Local tools are disabled on Planner and Reviewer at SubAgent level; only the Worker pool edits code and runs tests.',
    altArtEngine: 'Editorial sculpture symbolizing a single local-first Java 21 engine bridging macOS desktop, CLI, and open model/MCP ecosystems',

    cliScenarioAria: 'Choose terminal walkthrough scenario',
    scenTrace: '/trace debug',
    scenTeam: '/team workflow',
    scenRestore: '/restore rollback',
    scenVision: '@image guard',
    cliReplay: 'Replay',

    capHeading: 'Inspectable, reversible, local-first engineering',
    capSubheading: 'Turn autonomous coding from a black box into a transparent local workflow: review plans first, revert safely, and trace every step.',

    featSidegitTitle: 'Isolated snapshots for safe one-step rollback',
    featSidegitDesc: 'Before each editing turn, Side-Git captures workspace state inside ~/.xhlcli/snapshots/ without touching your repository .git history or staging index. Revert mistakes anytime via /restore in the CLI or the desktop diff panel, with conflict detection built in.',
    featSidegitPt1: 'Zero mutation to your repository git commits, branches, or index',
    featSidegitPt2: 'Turn-level file diff inspection and inline annotations on desktop',
    featSidegitPt3: 'Creates a pre-restore safety snapshot and detects manual edit conflicts',
    sidegitVisualAria: 'Diagram showing separation between user git repository and Side-Git isolated snapshots',
    diagRepoLabel: 'Your Repository (.git)',
    diagRepoNote: 'Branches, staging area, and history stay untouched',
    diagSidegitLabel: 'Side-Git Store (~/.xhlcli/snapshots/)',
    diagStep1: 'Baseline captured before each turn',
    diagStep2: 'Diff review and conflict verification',
    diagStep3: 'Restore modified or deleted files cleanly',

    featTraceTitle: 'Full /trace observability without breaking the flow',
    featTraceDesc: 'Silently records ReAct, Plan, and Team spans in the background. Metadata lands in a SQLite WAL index while redacted payloads write to 0600 JSONL logs. Desktop and CLI share one TraceStore for four-level drilldown.',
    featTracePt1: 'Dedicated async writer degrades gracefully on I/O failure without interrupting chat',
    featTracePt2: 'Recursive redaction strips secrets, Authorization headers, and image Base64 before save or export',
    featTracePt3: 'Reports honestly when a model omits reasoning_content instead of fabricating thoughts',
    traceLevelAria: 'Choose /trace drilldown level',

    featCol1Title: 'Plan first, then coordinate specialized roles',
    featCol1Desc: 'Handle quick edits directly in ReAct, or switch to /plan and /team for larger refactors. /plan pauses with a DAG plan for human annotation; /team runs Planner (no tools), a bounded Worker pool (with tools), and Reviewer (no tools) in a 1+2+1 pipeline with a 50% progress replanning threshold.',
    rolePlanner: 'Decomposes tasks and dependencies only; local tools are disabled at SubAgent level',
    roleWorker: 'Executes file edits, code search, and tests inside workspace security guardrails',
    roleReviewer: 'Audits acceptance criteria and code quality independently; local tools are disabled',

    featCol2Title: 'Switch models freely, extend via MCP and Skills',
    featCol2Desc: 'A unified LlmClient supports DeepSeek, OpenAI, native Anthropic /v1/messages, and local Ollama with live /model use switching. Includes MCP 2024-11-05 (Stdio and Streamable HTTP), three-tier SKILL.md loading, EMA-calibrated token budgets, AST+SQLite search, and long-term memory.',
    ecoModelsLabel: 'Providers',
    ecoModelsVal: 'DeepSeek, OpenAI, Anthropic, local Ollama, and reasoning effort controls',
    ecoMcpLabel: 'Extensions',
    ecoMcpVal: 'MCP 2024-11-05 live tools and resources, plus built-in < user < project Skills',
    ecoContextLabel: 'Context & Memory',
    ecoContextVal: 'Zero-LLM observation folding, rolling summaries, /save memory, and optional local Headroom',

    archHeading: 'Layered design with enforced safety boundaries',
    archSubheading: 'The macOS desktop app, CLI terminal, and local Runtime API share one core engine so local tools and external MCP tools pass through the same security and audit pipeline.',
    prin1Title: 'Approval separated from hard guardrails',
    prin1Desc: 'On-demand approval is the default. Even when per-chat auto-approval is enabled on desktop, PathGuard workspace bounds, CommandGuard dangerous command blocks, SSRF protection, and /plan confirmation stay strictly enforced.',
    prin2Title: 'Local storage with credential redaction',
    prin2Desc: 'Sessions, memory, snapshots, and traces stay in local files and embedded SQLite with no mandatory cloud backend. API keys never pass via CLI flags and are redacted across logs and exports.',
    prin3Title: 'Read-only background task isolation',
    prin3Desc: 'Both the CLI /task background queue and desktop IANA-timezone daily schedules are restricted to read-only analysis tools with no file writes, shell commands, or MCP write access.',

    cmdHeading: 'Slash command reference',
    cmdSubheading: 'Filter by workflow or search by keyword. Click any command to copy its syntax.',
    cmdFilterAria: 'Filter commands by category',
    catAll: 'All',
    catWorkflow: 'Planning & Team',
    catTrace: 'Trace & Snapshots',
    catContext: 'Memory & Search',
    catExt: 'Models & Extensions',
    cmdSearchLabel: 'Search slash commands',
    cmdSearchPlaceholder: 'Search /trace, /plan, /mcp...',
    cmdTableCaption: 'XhlCLI slash command reference',
    colCmd: 'Command',
    colEntry: 'Surface',
    colDesc: 'Purpose',
    colExample: 'Example',
    cmdEmpty: 'No matching commands found. Try another keyword.',
    cmdCopied: 'Copied command: ',
    cmdCountTpl: '{shown} / {total}',

    qsHeading: 'Run locally in minutes',
    qsSubheading: 'Install via CLI script or build directly from GitHub source. Requires Java 21; the repository includes Maven Wrapper so no global Maven setup is needed.',
    installMethodAria: 'Choose installation or build method',
    instCliSource: 'Build CLI from source',
    instCliScript: 'CLI install script',
    instDesktopSource: 'Run macOS desktop',
    copyBtn: 'Copy',
    copiedBtn: 'Copied',
    qsStepsTitle: 'First-time setup in 3 steps',
    qsStep1: 'Install Java 21 (plus Node.js 22+ if you also want to launch the desktop app).',
    qsStep2: 'Configure a provider: set DEEPSEEK_API_KEY or edit ~/.xhlcli/config.json for CLI, or use Settings -> Models on desktop (DeepSeek, OpenAI, Anthropic, or local Ollama).',
    qsStep3: 'Run in any project directory with natural language, or type /help, /plan, or /trace to explore.',
    qsGithubCta: 'Explore source & docs on GitHub',

    footerDesc: 'Open-source local-first AI coding agent built with Java 21 and Electron + React under the MIT License.',
    footerProjectTitle: 'Project',
    footerGithub: 'GitHub Repository',
    footerDocs: 'Documentation',
    footerIssues: 'Issue Tracker',
    footerLicense: 'MIT License',
    footerCommunityTitle: 'Author & Community',
    footerBilibili: 'Bilibili Channel (Demos & Updates)',
    footerWechat: 'WeChat Official Account: 小火龙AI 手记',
    footerEmail: 'Email: szxiaohuolong@gmail.com',
    footerCredit: 'Java 21 · Electron 45 · React 19 · MCP 2024-11-05',

    dialogClose: 'Close',
    dialogCloseAria: 'Close preview dialog',
    wechatTitle: 'Follow on WeChat',
    wechatDesc: 'Search the official account name below in WeChat for XhlCLI architecture notes and release updates:',
    wechatCopy: 'Copy name',
    wechatCopiedAnnounce: 'Copied WeChat account name: 小火龙AI 手记',
    installCopiedAnnounce: 'Install commands copied to clipboard',
    langAnnounce: 'Switched language to English',

    installMethods: {
      'cli-source': {
        code: `git clone https://github.com/sz-xiaohuolong/XhlCli.git\ncd XhlCli\n./mvnw -q package -DskipTests\nexport DEEPSEEK_API_KEY="your-api-key"\njava -jar target/xhlcli-1.0.1.jar`,
        note: 'Run the Fat JAR inside any project directory. Your working directory becomes the active guarded workspace. Supports --plain mode and ~/.xhlcli/config.json.'
      },
      'cli-script': {
        code: `curl -fsSL https://raw.githubusercontent.com/sz-xiaohuolong/XhlCli/main/install.sh | bash`,
        note: 'For macOS and Linux (requires Java 21+). Installs to ~/.xhlcli/bin/xhlcli. If a release JAR is not yet published, run inside a cloned repo to build locally.'
      },
      'desktop-source': {
        code: `git clone https://github.com/sz-xiaohuolong/XhlCli.git\ncd XhlCli\n./mvnw -q package -DskipTests\ncd desktop && npm ci && npm start`,
        note: 'Desktop packaging is currently verified on macOS Apple Silicon. Run npm run package inside desktop/ to build a standalone XhlCLI.app bundle.'
      }
    }
  }
};

export const TRACE_SAMPLES = {
  'zh-CN': {
    l0: {
      cmd: '/trace list --failed',
      output: `RUN ID       MODE    STATUS          STEPS  DURATION  MODEL
tr_9a41c2    REACT   MAX_ITERATIONS  8      24.1s     deepseek-v4-flash
tr_8e10f7    TEAM    FAILED          5      18.6s     claude-sonnet-4
tr_7c22b9    REACT   OK              3      9.36s     deepseek-v4-flash`
    },
    l1: {
      cmd: '/trace',
      output: `Run tr_7c22b9 · REACT · OK · Total 9.36s · Tokens 3,420 (in 2,890 / out 530)
├─ [CONTEXT] prompt_assemble & recall        18ms
├─ [LLM #1]  deepseek-v4-flash (TTFT 640ms) 2.41s  -> grep_code, read_file
├─ [TOOL]    grep_code ("TokenBudget")       42ms  OK (6 matches)
├─ [TOOL]    read_file (TokenBudget.java)    14ms  OK (184 lines)
├─ [LLM #2]  deepseek-v4-flash (TTFT 590ms) 3.18s  -> apply_patch
├─ [TOOL]    apply_patch (TokenBudget.java)  21ms  OK (Side-Git pre-turn saved)
└─ [LLM #3]  final answer (TTFT 510ms)      3.07s  OK`
    },
    l2: {
      cmd: '/trace step 2 --prompt',
      output: `Step 2 / 3 · LLM + TOOL · 3.20s
[1. 看到了什么] 8-layer system prompt + 6 grep matches + TokenBudget.java:1-184
[2. 为何选工具] 定位到 EMA 校准系数未持久化，决定调用 apply_patch 补齐写盘逻辑
[3. 返回了什么] apply_patch OK (+14 / -3 lines, 触发 Side-Git 快照 #4)
[4. 下一步动作] 进入 Step 3 汇总修改并提示运行 ./mvnw test -Dtest=TokenBudgetTest`
    },
    l3: {
      cmd: '/trace export --format md',
      output: `✓ 二次递归脱敏检查通过（API Key / Bearer / Base64 已全部掩码）
✓ 已导出复现报告：.evidence/trace-tr_7c22b9.md (18.4 KB)
提示：可直接附在 GitHub Issue 中辅助定位执行异常。`
    }
  },
  en: {
    l0: {
      cmd: '/trace list --failed',
      output: `RUN ID       MODE    STATUS          STEPS  DURATION  MODEL
tr_9a41c2    REACT   MAX_ITERATIONS  8      24.1s     deepseek-v4-flash
tr_8e10f7    TEAM    FAILED          5      18.6s     claude-sonnet-4
tr_7c22b9    REACT   OK              3      9.36s     deepseek-v4-flash`
    },
    l1: {
      cmd: '/trace',
      output: `Run tr_7c22b9 · REACT · OK · Total 9.36s · Tokens 3,420 (in 2,890 / out 530)
├─ [CONTEXT] prompt_assemble & recall        18ms
├─ [LLM #1]  deepseek-v4-flash (TTFT 640ms) 2.41s  -> grep_code, read_file
├─ [TOOL]    grep_code ("TokenBudget")       42ms  OK (6 matches)
├─ [TOOL]    read_file (TokenBudget.java)    14ms  OK (184 lines)
├─ [LLM #2]  deepseek-v4-flash (TTFT 590ms) 3.18s  -> apply_patch
├─ [TOOL]    apply_patch (TokenBudget.java)  21ms  OK (Side-Git pre-turn saved)
└─ [LLM #3]  final answer (TTFT 510ms)      3.07s  OK`
    },
    l2: {
      cmd: '/trace step 2 --prompt',
      output: `Step 2 / 3 · LLM + TOOL · 3.20s
[1. Context seen]   8-layer system prompt + 6 grep matches + TokenBudget.java:1-184
[2. Tool decision]  EMA calibration factor was not persisted; invoked apply_patch
[3. Tool result]    apply_patch OK (+14 / -3 lines, Side-Git snapshot #4 saved)
[4. Next step]      Proceed to Step 3 summary and suggest ./mvnw test -Dtest=TokenBudgetTest`
    },
    l3: {
      cmd: '/trace export --format md',
      output: `✓ Recursive redaction verified (API keys, Bearer tokens, and image Base64 masked)
✓ Exported report: .evidence/trace-tr_7c22b9.md (18.4 KB)
Tip: Attach this sanitized file to a GitHub Issue for fast reproduction.`
    }
  }
};

export const CLI_SCENARIOS = {
  'zh-CN': {
    trace: {
      title: 'xhlcli · /trace 四级渐进排障',
      meta: 'Model: deepseek-v4-flash · TraceStore (SQLite WAL)',
      mode: 'MODE: TRACE',
      tokens: 'Tokens: 3,420 · TTFT 640ms',
      subsystems: 'TraceStore: Active · Redaction: On',
      lines: [
        { type: 'prompt', text: '/trace' },
        { type: 'info', text: 'Run tr_7c22b9 | REACT | OK | 3 steps | 9.36s | 4 tool calls' },
        { type: 'span', text: '  [LLM #1]  2.41s (TTFT 640ms) -> grep_code, read_file' },
        { type: 'span', text: '  [TOOL]    grep_code ("TokenBudget") 42ms -> 6 matches' },
        { type: 'span', text: '  [LLM #2]  3.18s (TTFT 590ms) -> apply_patch' },
        { type: 'prompt', text: '/trace step 2' },
        { type: 'box', header: 'Step 2 四问显微镜', text: '看到: TokenBudget.java:1-184 与上下文配额报告\n选择: apply_patch 修复 EMA 校准写盘\n返回: OK (+14 / -3 lines, 已生成 Side-Git 快照 #4)\n后续: 汇总变更并提示定向单元测试' },
        { type: 'success', text: '✓ 可运行 /trace export --format md 导出二次脱敏复现报告' }
      ]
    },
    team: {
      title: 'xhlcli · /team 1+2+1 多智能体协作',
      meta: 'Model: claude-sonnet-4 · Planner(无工具) + Workers + Reviewer(无工具)',
      mode: 'MODE: TEAM',
      tokens: 'Tokens: 4,210 · Batches: 3',
      subsystems: 'Workers: 2 · Reviewer: Tool-Disabled',
      lines: [
        { type: 'prompt', text: '/team 为路由模块拆分策略接口并补齐并发单元测试' },
        { type: 'agent', who: 'Planner', text: '生成 3 批无环 DAG 任务（Planner 无本地工具权限）' },
        { type: 'box', header: 'DAG 执行批次', text: 'Batch 1: [T1 分析 OrderRoutingRule, T2 抽离 RoutingStrategy]\nBatch 2: [T3 实现新路由与兼容适配 (依赖 T1, T2)]\nBatch 3: [T4 补充并发单元测试 (依赖 T3)]' },
        { type: 'agent', who: 'Worker-1', text: '读取 OrderRoutingRule.java，定位 4 处分片逻辑' },
        { type: 'agent', who: 'Worker-2', text: '创建 RoutingStrategy.java 并应用补丁' },
        { type: 'diff', removed: '- public class LegacyRouter { /* 硬编码分片 */ }', added: '+ public interface RoutingStrategy { int route(long orderId); }' },
        { type: 'agent', who: 'Reviewer', text: '独立审查改动范围与测试断言（Reviewer 无本地工具权限）' },
        { type: 'success', text: '✓ Reviewer 验收通过，改动已落地至当前工作区' }
      ]
    },
    restore: {
      title: 'xhlcli · Side-Git 隔离快照与安全撤回',
      meta: 'Store: ~/.xhlcli/snapshots/ · Host .git untouched',
      mode: 'MODE: SNAPSHOT',
      tokens: 'Tokens: 1,180 · Side-Git Ready',
      subsystems: 'Host .git: Clean · Conflict Guard: On',
      lines: [
        { type: 'prompt', text: '/snapshot' },
        { type: 'info', text: '1. pre-turn #4 (2 分钟前)  修复 AuthFilter 令牌校验' },
        { type: 'info', text: '2. pre-turn #3 (11 分钟前) 调整 SQLite WAL busy_timeout' },
        { type: 'warn', text: '! 检测到 AuthService.java 编译报错，准备回退本轮改动' },
        { type: 'prompt', text: '/restore 1' },
        { type: 'box', header: 'Side-Git 恢复流程', text: '1. 建立 pre-restore 保护快照，防止误操作\n2. 校验外部手动改动冲突 -> 无冲突\n3. 还原 AuthFilter.java 并找回被删除的 AuthService.java' },
        { type: 'success', text: '✓ 工作区已安全恢复到 #4 之前；原项目 .git 提交与暂存区零污染' }
      ]
    },
    vision: {
      title: 'xhlcli · 多模态预处理与纯文本模型护栏',
      meta: 'Model: deepseek-chat (supportsVision=false)',
      mode: 'MODE: GUARDRAIL',
      tokens: 'Tokens: 1,240 · Image Guard On',
      subsystems: 'ImageProcessor: Active · Fallback: Safe',
      lines: [
        { type: 'prompt', text: '结合截图排查布局问题 @image:docs/assets/desktop-readme.png' },
        { type: 'agent', who: 'ImageProcessor', text: '读取 PNG 图片 (2720x1800)，执行 Alpha 白底平铺与等比缩放' },
        { type: 'warn', text: '! 当前模型 deepseek-chat 不支持图像输入 (supportsVision = false)' },
        { type: 'box', header: '非视觉模型降级护栏', text: '自动移除图像 Base64 载荷并替换为可读占位摘要，避免上游返回 HTTP 400 错误' },
        { type: 'success', text: '✓ 请求已安全降级；输入 /model use <视觉模型> 即可切换多模态识别' }
      ]
    }
  },
  en: {
    trace: {
      title: 'xhlcli · /trace Four-Level Drilldown',
      meta: 'Model: deepseek-v4-flash · TraceStore (SQLite WAL)',
      mode: 'MODE: TRACE',
      tokens: 'Tokens: 3,420 · TTFT 640ms',
      subsystems: 'TraceStore: Active · Redaction: On',
      lines: [
        { type: 'prompt', text: '/trace' },
        { type: 'info', text: 'Run tr_7c22b9 | REACT | OK | 3 steps | 9.36s | 4 tool calls' },
        { type: 'span', text: '  [LLM #1]  2.41s (TTFT 640ms) -> grep_code, read_file' },
        { type: 'span', text: '  [TOOL]    grep_code ("TokenBudget") 42ms -> 6 matches' },
        { type: 'span', text: '  [LLM #2]  3.18s (TTFT 590ms) -> apply_patch' },
        { type: 'prompt', text: '/trace step 2' },
        { type: 'box', header: 'Step 2 Inspector', text: 'Seen:    TokenBudget.java:1-184 and context budget summary\nTool:    apply_patch to persist EMA calibration factor\nResult:  OK (+14 / -3 lines, Side-Git snapshot #4 saved)\nNext:    Summarize diff and suggest targeted JUnit test' },
        { type: 'success', text: '✓ Run /trace export --format md to save a redacted reproduction report' }
      ]
    },
    team: {
      title: 'xhlcli · /team 1+2+1 Multi-Agent Pipeline',
      meta: 'Model: claude-sonnet-4 · Planner(no tools) + Workers + Reviewer(no tools)',
      mode: 'MODE: TEAM',
      tokens: 'Tokens: 4,210 · Batches: 3',
      subsystems: 'Workers: 2 · Reviewer: Tool-Disabled',
      lines: [
        { type: 'prompt', text: '/team Extract routing strategy interface and add concurrent unit tests' },
        { type: 'agent', who: 'Planner', text: 'Created 3 acyclic DAG batches (local tools disabled on Planner)' },
        { type: 'box', header: 'DAG Execution Batches', text: 'Batch 1: [T1 Inspect OrderRoutingRule, T2 Define RoutingStrategy]\nBatch 2: [T3 Implement router adapter (depends on T1, T2)]\nBatch 3: [T4 Add concurrency tests (depends on T3)]' },
        { type: 'agent', who: 'Worker-1', text: 'Analyzed OrderRoutingRule.java and located 4 shard branches' },
        { type: 'agent', who: 'Worker-2', text: 'Created RoutingStrategy.java and applied patch cleanly' },
        { type: 'diff', removed: '- public class LegacyRouter { /* hardcoded sharding */ }', added: '+ public interface RoutingStrategy { int route(long orderId); }' },
        { type: 'agent', who: 'Reviewer', text: 'Auditing acceptance criteria and diff scope (local tools disabled)' },
        { type: 'success', text: '✓ Approved by Reviewer; workspace changes verified' }
      ]
    },
    restore: {
      title: 'xhlcli · Side-Git Isolated Snapshot Rollback',
      meta: 'Store: ~/.xhlcli/snapshots/ · Host .git untouched',
      mode: 'MODE: SNAPSHOT',
      tokens: 'Tokens: 1,180 · Side-Git Ready',
      subsystems: 'Host .git: Clean · Conflict Guard: On',
      lines: [
        { type: 'prompt', text: '/snapshot' },
        { type: 'info', text: '1. pre-turn #4 (2m ago)   Update AuthFilter token verification' },
        { type: 'info', text: '2. pre-turn #3 (11m ago)  Tune SQLite WAL busy_timeout' },
        { type: 'warn', text: '! Build error detected in AuthService.java; reverting turn' },
        { type: 'prompt', text: '/restore 1' },
        { type: 'box', header: 'Side-Git Recovery', text: '1. Capture pre-restore safety snapshot\n2. Check external manual edits -> no conflict\n3. Restore AuthFilter.java and recover deleted AuthService.java' },
        { type: 'success', text: '✓ Workspace restored cleanly; host .git history and index stayed untouched' }
      ]
    },
    vision: {
      title: 'xhlcli · Image Pipeline & Non-Vision Model Guardrail',
      meta: 'Model: deepseek-chat (supportsVision=false)',
      mode: 'MODE: GUARDRAIL',
      tokens: 'Tokens: 1,240 · Image Guard On',
      subsystems: 'ImageProcessor: Active · Fallback: Safe',
      lines: [
        { type: 'prompt', text: 'Review layout alignment from @image:docs/assets/desktop-readme.png' },
        { type: 'agent', who: 'ImageProcessor', text: 'Loaded PNG (2720x1800), flattened alpha on white and resized cleanly' },
        { type: 'warn', text: '! Active model deepseek-chat does not accept image payloads (supportsVision = false)' },
        { type: 'box', header: 'Vision Degradation Guardrail', text: 'Stripped Base64 image data and substituted text metadata placeholder to prevent HTTP 400 errors' },
        { type: 'success', text: '✓ Request degraded safely; run /model use <vision-model> when image inspection is needed' }
      ]
    }
  }
};

export const COMMANDS = [
  {
    cmd: '/trace [list|show|step|export|clean]',
    copy: '/trace',
    cat: 'trace',
    entry: { 'zh-CN': 'CLI · 桌面端', en: 'CLI · Desktop' },
    desc: { 'zh-CN': '查看执行时间线、单步四问详情、筛选失败运行并导出脱敏报告', en: 'Inspect timelines, step details, failed runs, and export redacted reports' },
    example: '/trace step 2 --prompt'
  },
  {
    cmd: '/plan <goal>',
    copy: '/plan',
    cat: 'workflow',
    entry: { 'zh-CN': 'CLI · 桌面端', en: 'CLI · Desktop' },
    desc: { 'zh-CN': '生成结构化 DAG 任务计划，经人工确认或桌面划词批注后再执行', en: 'Generate a structured DAG plan and pause for human approval or annotations' },
    example: '/plan 重构认证拦截器并补单测'
  },
  {
    cmd: '/team <goal>',
    copy: '/team',
    cat: 'workflow',
    entry: { 'zh-CN': 'CLI · 桌面端', en: 'CLI · Desktop' },
    desc: { 'zh-CN': '启动 Planner / Worker 池 / Reviewer 1+2+1 多智能体协作与失败重规划', en: 'Run 1+2+1 Planner / Worker / Reviewer orchestration with replanning' },
    example: '/team 拆分存储接口并补齐测试'
  },
  {
    cmd: '/snapshot',
    copy: '/snapshot',
    cat: 'trace',
    entry: { 'zh-CN': 'CLI（桌面侧栏）', en: 'CLI (Desktop Diff)' },
    desc: { 'zh-CN': '列出保存在 ~/.xhlcli/snapshots/ 的 Side-Git 隔离快照', en: 'List isolated Side-Git snapshots stored in ~/.xhlcli/snapshots/' },
    example: '/snapshot'
  },
  {
    cmd: '/restore <N>',
    copy: '/restore 1',
    cat: 'trace',
    entry: { 'zh-CN': 'CLI（桌面侧栏）', en: 'CLI (Desktop Diff)' },
    desc: { 'zh-CN': '将工作区回滚到指定轮次之前，含冲突校验且零污染原仓库 .git', en: 'Roll back workspace to a prior turn with conflict checks and zero .git mutation' },
    example: '/restore 1'
  },
  {
    cmd: '/model [list|status|use <name>]',
    copy: '/model list',
    cat: 'ext',
    entry: { 'zh-CN': 'CLI · 桌面端', en: 'CLI · Desktop' },
    desc: { 'zh-CN': '查看已配置模型能力，或在运行时动态切换 DeepSeek/OpenAI/Anthropic/Ollama', en: 'Inspect configured providers or switch models at runtime' },
    example: '/model use deepseek-v4-flash'
  },
  {
    cmd: '/mcp [list|status|tools|resources|restart]',
    copy: '/mcp list',
    cat: 'ext',
    entry: { 'zh-CN': 'CLI · 桌面端', en: 'CLI · Desktop' },
    desc: { 'zh-CN': '管理 MCP 2024-11-05 外部工具与资源服务，支持热更新', en: 'Manage MCP 2024-11-05 external tool and resource servers with hot reload' },
    example: '/mcp tools'
  },
  {
    cmd: '/skill [list|show|enable|disable|reload]',
    copy: '/skill list',
    cat: 'ext',
    entry: { 'zh-CN': 'CLI · 桌面端', en: 'CLI · Desktop' },
    desc: { 'zh-CN': '管理内置、用户级与项目级三层 SKILL.md 技能，支持 /<技能名> 直接调用', en: 'Manage built-in, user, and project SKILL.md modules or invoke via /<skill>' },
    example: '/skill reload'
  },
  {
    cmd: '/save [--global] <note>',
    copy: '/save',
    cat: 'context',
    entry: { 'zh-CN': 'CLI · 桌面端', en: 'CLI · Desktop' },
    desc: { 'zh-CN': '保存项目级或全局长期记忆，后续对话按需自动召回', en: 'Store project or global long-term memory for future recall' },
    example: '/save 接口变更须同步更新 OpenAPI'
  },
  {
    cmd: '/memory [list|search|recall|clear]',
    copy: '/memory list',
    cat: 'context',
    entry: { 'zh-CN': 'CLI · 桌面端', en: 'CLI · Desktop' },
    desc: { 'zh-CN': '检索、预览召回效果或清理本机长期记忆条目', en: 'Search, preview recall scoring, or prune local memory entries' },
    example: '/memory search SQLite'
  },
  {
    cmd: '/context · /compact',
    copy: '/context',
    cat: 'context',
    entry: { 'zh-CN': 'CLI · 桌面端', en: 'CLI · Desktop' },
    desc: { 'zh-CN': '查看 Token 预算、EMA 校准系数与最近召回记忆，或手动触发压缩', en: 'Inspect token budget, EMA calibration, and memory recall, or compact history' },
    example: '/context'
  },
  {
    cmd: '/index · /search · /search-text',
    copy: '/index',
    cat: 'context',
    entry: { 'zh-CN': 'CLI', en: 'CLI' },
    desc: { 'zh-CN': '构建 JavaParser AST + SQLite 混合代码索引并执行语义或正则检索', en: 'Build JavaParser AST + SQLite code index and run hybrid or regex search' },
    example: '/search TraceStore'
  },
  {
    cmd: '/task [list|add|log|cancel]',
    copy: '/task list',
    cat: 'workflow',
    entry: { 'zh-CN': 'CLI', en: 'CLI' },
    desc: { 'zh-CN': '管理后台只读分析任务队列（SQLite 持久状态，不开放写操作）', en: 'Manage persistent read-only background analysis queue backed by SQLite' },
    example: '/task list'
  },
  {
    cmd: '/config · /prompt · /help',
    copy: '/config',
    cat: 'ext',
    entry: { 'zh-CN': 'CLI', en: 'CLI' },
    desc: { 'zh-CN': '核对生效的非敏感配置来源、导出脱敏 8 层系统提示词或查看全部指令', en: 'Inspect active non-sensitive config sources, export redacted system prompts, or list help' },
    example: '/config'
  }
];
