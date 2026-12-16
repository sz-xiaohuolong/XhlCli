---
name: verify-xhlcli
description: 当需要真实运行 XhlCLI（可执行 Fat JAR CLI、Reflexion 跨任务反思闭环、/trace 轨迹观测或桌面端私有 JSONL stdio 后端）并留存隔离验收证据时使用。
---

# XhlCLI 项目验证技能

为不了解本仓库的执行者提供可重复执行的真实运行验证步骤：在隔离临时目录与本地环回 Mock 模型下启动真实 Fat JAR 与桌面桥接进程，检查用户可见输出与持久化副作用，留存脱敏证据到 `.evidence/verify-xhlcli/`，再清理本次实例。

## 启动（Launch）

1. 在仓库根目录构建最新 Fat JAR（无外网依赖，仅在源码变更后需要重打）：
   ```bash
   ./mvnw -q package -DskipTests
   ```
2. 确认目标 JAR 与桌面构建产物存在：
   ```bash
   ls -lh target/xhlcli-1.0.1.jar
   ```
3. 启动隔离验证环境时，使用独立临时 `HOME`、独立临时工作区目录以及本地 `127.0.0.1` 临时端口的 Mock 模型服务，避免读取或污染开发者真实的 `~/.xhlcli` 配置与历史。
4. 判断进入可操作状态：
   - CLI 模式：`java -jar target/xhlcli-1.0.1.jar --version` 返回退出码 `0` 且输出 `XhlCLI 1.0.1`。
   - 桌面后端模式：`java -cp target/xhlcli-1.0.1.jar com.xhlcli.desktop.DesktopMain` 接受一行 JSONL 请求 `{"id":1,"method":"state","params":{}}` 并返回含 `"id":1` 的 JSON 响应。

## 环境检查（Doctor）

每次验证前执行一次只读检查，确认工具链、构建产物与工作树归属正确：

```bash
java -version
node -v
java -jar target/xhlcli-1.0.1.jar --version
```

预期：Java 版本为 21+，Node 版本为 22+，`--version` 退出码为 `0` 且输出 `XhlCLI 1.0.1`。如任一检查异常，先修复环境或重新打包再继续，并重跑上述检查确认。

## 操作（Drive）

按需查阅功能地图 [features/README.md](features/README.md)，按具体入口执行：

- **Phase 20 Reflexion 跨进程避坑闭环**（[features/reflexion-closed-loop.md](features/reflexion-closed-loop.md)）：
  ```bash
  python3 .agents/skills/verify-xhlcli/scripts/verify_reflexion_e2e.py
  ```
- **CLI 会话与 `/trace` 观测**（[features/cli-trace-and-chat.md](features/cli-trace-and-chat.md)）：
  在隔离 `HOME` 下以标准输入管道向 `java -jar target/xhlcli-1.0.1.jar` 发送 `/help`、对话任务与 `/trace list`。
- **桌面端私有 JSONL 桥接与本地命令**（[features/desktop-bridge.md](features/desktop-bridge.md)）：
  通过 `XHLCLI_DESKTOP_TEST_HOME` 隔离目录启动 `DesktopMain` 并发送 `project.add`、`session.create`、`turn.start`（含 `/reflexion list`）JSONL 请求，或运行 `cd desktop && npm test`。

## 证据（Evidence）

- 证据保存目录：`.evidence/verify-xhlcli/<场景名>/`（该目录受 `.gitignore` 忽略，清理临时测试实例后仍保留）。
- 每项验证必须留存：
  1. 准确执行命令、退出码、标准输出/标准错误摘要；
  2. 持久化副作用核对（如 `<project>/.xhlcli/reflexion/episodes.jsonl` 内容、POSIX `0600` 权限、脱敏校验）；
  3. 跨进程第二次真实读取的验证记录（如 Session 2 实际发给本地 Mock 模型的 HTTP 请求 JSON 中确含 Session 1 生成的避坑教训）。
- 仅在外部 LLM API 边界使用本地环回 Mock 服务；CLI 进程、工具执行、文件锁、原子持久化、上下文组装与脱敏管线均为真实生产代码路径。

## 清理（Cleanup）

- 只关闭本次验证启动的本地 Mock HTTP 线程/子进程与 `DesktopMain` 子进程（通过进程对象句柄精确终止，禁止按 `java` 或 `python3` 进程名批量查杀）。
- 删除本次创建的临时 `temp_home` 与 `temp_project` 目录。
- 清理完成后确认 `.evidence/verify-xhlcli/` 下的证据文件依然存在且不含真实密钥。

## 辅助工具（Helpers）

- `python3 .agents/skills/verify-xhlcli/scripts/verify_reflexion_e2e.py`：一键执行真实双进程 Fat JAR 的 Reflexion 跨会话避坑闭环验收（含脱敏、文件权限、跨进程注入、`/reflexion` 命令族、证据留存与实例清理），通过时退出码 `0`。
