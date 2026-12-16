# CLI 交互会话与 `/trace` 轨迹观测

验证真实 Fat JAR 在隔离主目录下的 CLI 启动、帮助输出、ReAct 会话执行与 `/trace` 轨迹持久化查询（含 Reflexion 注入元数据）。

## 子功能

- `cli-meta`：`--version` 与 `--help` 正常返回退出码 `0`。
- `cli-trace-list`：执行一轮对话后 `/trace list` 列出该次 `runId`，且轨迹落盘于独立 `XHLCLI_TRACE_DIR`。
- `cli-trace-reflexion-meta`：当本轮注入了历史反思教训时，轨迹 JSONL 中 `CONTEXT` payload 记录 `reflexionEpisodeIds` 与 `reflexionTokens`。

## 用户入口

- `java -jar target/xhlcli-1.0.1.jar --version`
- `java -jar target/xhlcli-1.0.1.jar --help`
- 交互/管道命令：`/help`、`/trace list`、`/trace show <runId>`、`/exit`

## 使用具体工具操作

前置条件：`target/xhlcli-1.0.1.jar` 已构建；设置独立 `HOME` 与 `XHLCLI_TRACE_DIR` 环境变量。

1. 运行版本与帮助检查：
   ```bash
   java -jar target/xhlcli-1.0.1.jar --version
   java -jar target/xhlcli-1.0.1.jar --help
   ```
   预期：两次退出码均为 `0`，输出包含 `XhlCLI 1.0.1`。
2. 在运行 `verify_reflexion_e2e.py` 时，脚本同时指定独立 `XHLCLI_TRACE_DIR` 并检查 Session 2 生成的轨迹 JSONL 文件包含非空 `reflexionEpisodeIds` 与 `reflexionTokens > 0`。

## 易错条件

- 未设置 `XHLCLI_TRACE_DIR` 时默认写入 `~/.xhlcli/traces`，验证时必须覆写 `XHLCLI_TRACE_DIR` 以防污染用户真实轨迹库。
- `TraceStore` 采用后台单线程写队列，检查文件前需确保 CLI 正常 `/exit` 触发 `close()` 排空。
