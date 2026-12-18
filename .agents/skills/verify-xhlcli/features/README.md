# XhlCLI 功能验证地图

本目录维护 XhlCLI 的可执行功能验证地图，所有命令均针对本仓库真实构建产物 `target/xhlcli-1.0.1.jar` 与桌面桥接协议编写。

## 基础条件

- 每次验证均使用独立的临时 `HOME`、临时工作区与本地环回 Mock HTTP 端口，绝不写入开发者 `~/.xhlcli`。
- 验收前先执行 `SKILL.md` 中的环境检查（Doctor）。

## 功能索引

- [Phase 21 `/learn` 主动学习](../../../../docs/engineering/phase-21-active-learning-verification.md)：运行 `python3 scripts/learn_acceptance.py`，核对确认前不写入、项目与全局范围、桌面会话隔离及新进程实际收到的记忆。
- [Phase 20 Reflexion 跨任务异步反思闭环](reflexion-closed-loop.md)：失败触发异步反思、情景记忆持久化与脱敏、跨进程新会话自动注入避坑、`/reflexion` 管理命令族。
- [CLI 交互会话与 `/trace` 轨迹观测](cli-trace-and-chat.md)：真实 Fat JAR 启动、`/help`、任务执行、`/trace` 列表与元数据核对。
- [桌面端私有 JSONL 桥接与本地命令](desktop-bridge.md)：`DesktopMain` 私有 stdio 协议、`commands.list` 与 `/reflexion` 无需模型管理入口。
