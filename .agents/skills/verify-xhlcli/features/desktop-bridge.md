# 桌面端私有 JSONL 桥接与本地命令

验证 `com.xhlcli.desktop.DesktopMain` 在隔离 `XHLCLI_DESKTOP_TEST_HOME` 下的 JSONL stdio 协议、命令目录与无需模型的 `/reflexion` 管理命令。

## 子功能

- `desktop-state`：`state` 请求返回当前项目与会话结构。
- `desktop-commands-catalog`：`commands.list` 包含 `/reflexion` 及其子命令（`list`/`status`/`show`/`delete`/`clear`/`wait`）。
- `desktop-reflexion-local`：无需真实模型 Key，即可通过 `turn.start` 执行 `/reflexion status` 与 `/reflexion list`。

## 用户入口

- 私有 stdio 后端：`java -cp target/xhlcli-1.0.1.jar com.xhlcli.desktop.DesktopMain`
- 桌面 Node 自动化校验：`cd desktop && npm test && npm run build`

## 使用具体工具操作

前置条件：已构建 `target/xhlcli-1.0.1.jar`。

1. 运行桌面端 Node 自动化测试与构建：
   ```bash
   cd desktop && npm test && npm run build
   ```
   预期：全部测试通过（含 `repo-hygiene.test.cjs` 安全与无障碍护栏），构建退出码 `0`。
2. 运行 Java 侧桌面端桥接回归测试：
   ```bash
   ./mvnw test -Dtest=ReflexionCliAndDesktopTest,DesktopReasoningTest
   ```
   预期：全部通过，验证无模型本地管理命令、服务重启后持久化与多会话释放后状态正常。

## 易错条件

- 直接启动 `DesktopMain` 验证时必须设置独立 `XHLCLI_DESKTOP_TEST_HOME`，避免改写用户真实 `~/.xhlcli/desktop/state.json`。
- Electron 图形窗口真机点击验收需在有图形桌面的本机交互会话中执行，不能用无头单测结论冒充真机 GUI 点击验收。
