# Phase 20 Reflexion 跨任务异步反思闭环

验证单 Agent（`ReactAgent`）在真实 CLI 进程中执行任务失败后，后台异步评估并提炼脱敏教训落盘，并在全新 JVM 进程（Next Session）执行同类任务时自动将教训注入模型请求上下文避坑，同时支持 `/reflexion` 管理命令族。

## 子功能

- `rfx-async-write`：Session 1 执行失败或工具报错后前台立即返回，后台异步反思将教训原子写入 `<project>/.xhlcli/reflexion/episodes.jsonl`（POSIX `0600` 且敏感凭据脱敏）。
- `rfx-next-session-inject`：重启全新 Fat JAR 进程（Session 2）执行同类任务时，发往 LLM 的真实 HTTP 请求消息中包含 Session 1 教训（`user` 角色参考块，非 `system`）。
- `rfx-cli-manage`：`/reflexion status`、`/reflexion list`、`/reflexion show <id>`、`/reflexion wait`、`/reflexion delete <id>`、`/reflexion clear` 均输出准确并落盘生效。
- `rfx-desktop-local`：桌面端 `DesktopService` 无模型配置时即可执行 `/reflexion` 本地管理命令。

## 用户入口

- CLI Fat JAR：`java -jar target/xhlcli-1.0.1.jar`（交互式或管道输入）
- CLI 斜杠命令：`/reflexion [list [N]|status|show <id>|delete <id>|clear|wait|run]`
- 桌面端私有 JSONL stdio：`java -cp target/xhlcli-1.0.1.jar com.xhlcli.desktop.DesktopMain`（`turn.start` 输入 `/reflexion ...`）
- 自动化端到端辅助脚本：`python3 .agents/skills/verify-xhlcli/scripts/verify_reflexion_e2e.py`

## 使用具体工具操作

前置条件：已执行 `./mvnw -q package -DskipTests` 生成 `target/xhlcli-1.0.1.jar` 并通过 Doctor 检查。

1. 执行自动化双进程端到端验证脚本（内置本地环回 Mock OpenAI/DeepSeek SSE 服务与隔离目录）：
   ```bash
   python3 .agents/skills/verify-xhlcli/scripts/verify_reflexion_e2e.py
   ```
2. 观察脚本执行的两轮真实 Fat JAR 进程：
   - **Session 1**：向真实 CLI 进程发送构建排障任务（Mock 模型先调用 `execute_command` 模拟非 0 退出码且含伪造密钥字符串，再完成首轮）；紧接发送 `/reflexion wait`、`/reflexion status`、`/reflexion list` 与 `/exit`。
   - **落盘校验**：核对 `<temp_project>/.xhlcli/reflexion/episodes.jsonl` 存在、权限为 `0600`、包含生成的 `rfx-...` 教训且不包含未脱敏密钥。
   - **Session 2（新 JVM 进程）**：向全新 CLI 进程发送同类任务并 `/exit`；核对 Mock 服务记录的真实 HTTP 请求体中 `messages[1]` 为 `role: "user"` 且包含 Session 1 避坑建议，且本轮干净完成后未重复触发反思调用。
   - **管理命令校验**：在 Session 2 或 Session 3 中执行 `/reflexion show <id>`、`/reflexion delete <id>`、`/reflexion list`，确认返回“暂无反思教训”。
3. 检查 `.evidence/verify-xhlcli/reflexion-e2e/summary.json` 与日志摘要，确认退出码为 `0` 且临时目录已清理。

## 易错条件

- **代理环境变量干扰环回请求**：本机若设置 `HTTP_PROXY`/`HTTPS_PROXY`/`ALL_PROXY`，运行 CLI 子进程前必须清理代理变量或配置 `NO_PROXY=127.0.0.1,localhost`，否则请求本地 Mock 端口可能被代理拦截。
- **异步等待窗口**：Session 1 结束前须调用 `/reflexion wait`（或正常 `/exit` 触发 2 秒排空），避免主进程提前强杀导致异步写入未落盘。
- **macOS `/var` 路径规范化**：跨 CLI 与桌面端对比 `workspace` 时需确保双方均通过真实路径匹配；若测试目录位于 `/tmp` 或 `/var/folders`，已由 `TraceStore.workspaceKey` 统一规范化。
- **清理隔离**：严禁使用 `pkill java`；仅关闭脚本自建的本地 HTTP 服务与临时目录。
