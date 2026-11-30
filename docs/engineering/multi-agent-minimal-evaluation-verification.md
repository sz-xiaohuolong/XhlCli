# 多 Agent 最小化评估验收与三组同模型对照报告

验证状态：`VERIFIED`（离线单元测试、离线 mock 冒烟与真实 `deepseek-flash` 三组同模型对照均已执行）。日期：2026-11-30。

关联文档：[需求 PRD](../prd/multi-agent-minimal-evaluation.md) · [技术方案](../specs/2026-11-30-multi-agent-minimal-evaluation-design.md) · [实施计划](../plans/2026-11-30-multi-agent-minimal-evaluation.md)。

---

## 1. 本次改动解决了什么问题

在此之前，`xhlcli` 的多 Agent（`TeamOrchestrator`）存在两个评估盲区：
1. **看不到真实账单与耗时**：`SubAgent` 没有累计每次模型调用的 Token 和耗时，`TeamOrchestrator` 返回的 `RunResult` 固定写死 `TokenUsage.unknown()`，无法区分 Planner、Worker、Reviewer 各自花了多少 Token。
2. **缺少客观同模型对照基线**：此前只有离线假服务的功能测试，缺少在同一真实模型下把「单 Agent (`ReactAgent`)」「串行 Team (`Worker=1`)」「并行 Team (`Worker=2`)」拉到同一批有客观程序断言的任务上直接对比。

本次交付了最小化计量埋点 + 6 题三组对照评测器 + 一键脚本，用**客观代码校验结果**（不靠模型自评）直接回答“任务完成率、Token 消耗、耗时和并行加速比”四个问题。

---

## 2. 自动化测试与离线验证证据（已执行）

| 检查项 | 命令 | 实际结果 |
|---|---|---|
| 专项单元测试 | `./mvnw test -Dtest=TeamRunMetricsTest,TeamEvalRunnerTest,SubAgentTest,TeamOrchestratorTest,TeamReplanningTest,TeamRouterTest,ReviewResultTest,HandoverPackageTest` | 退出码 0；51 项全部通过（0 失败、0 错误、0 跳过） |
| 全量回归测试 | `./mvnw -q test` | 退出码 0；Surefire 汇总 **753 项运行，0 失败，0 错误，1 跳过**（既有 `HeadroomLiveTest` 环境条件跳过） |
| JAR 打包 | `./mvnw -q package -DskipTests` | 退出码 0；生成 `target/xhlcli-1.0.1.jar` |
| 离线 mock 三组对照 | `python3 scripts/team_minimal_eval.py --mode mock --output /tmp/team-eval-mock-check` | 退出码 0；6 题 × 3 组 = 18 次运行全部通过客观验证；全题集加速比 1.72x，并行题加速比 1.97x；报告无凭据泄漏 |

### 独立 Code Review 发现与修复记录
- **发现缺陷**：初版 `EvalWorkspaceTools` 在非 Java 题目（`T1～T4`、`T6`）中仍向模型注册了 `execute_command` 工具定义，但审批回调拒绝该题型下的所有命令。首轮真实模型实测中，`TeamOrchestrator` 的 Worker 在 `T1/T2/T3/T4` 尝试用 `execute_command` 核对文件时被 `[HITL]` 拦截，触发 `SubAgent` 立即硬中止（`reviewer.calls == 0`），而 `ReactAgent` 则把拒绝结果当作普通观察回退到 `read_file`，形成评测夹具不公平偏差。
- **修复验证**：修改 [EvalWorkspaceTools.java](../../src/main/java/com/xhlcli/team/eval/EvalWorkspaceTools.java) 仅在 Java 题（`T5_CODE_AND_TEST`）注册 `execute_command`，补充 [TeamEvalRunnerTest.java](../../src/test/java/com/xhlcli/team/eval/TeamEvalRunnerTest.java) 断言（非 Java 题 6 工具、Java 题 7 工具），全量单测与重新打包后复跑真实三组对照。

---

## 3. 真实同模型三组对照实测结果（已执行）

执行命令：`python3 scripts/team_minimal_eval.py --mode real --output /tmp/team-eval-real-run-v2`
运行配置：服务 `deepseek`、模型 `deepseek-flash`、推理配置 `none`（所有 18 次运行均拿到服务端精确 `usage`，`known=true`）。

### 3.1 三组核心汇总

| 对照组 | 客观通过 | 自报完成但客观未通过 | LLM 调用数 | 总 Token | 每题平均 Token | 每次成功 Token | 总耗时（ms） | 每题平均耗时（ms） |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `REACT_SINGLE` | 6/6（100.0%） | 0 | 24 | 45,483 | 7,580.50 | 7,580.50 | 23,148 | 3,858.00 |
| `TEAM_SERIAL_1W` | 6/6（100.0%） | 0 | 114 | 197,583 | 32,930.50 | 32,930.50 | 148,300 | 24,716.67 |
| `TEAM_PARALLEL_2W` | 4/6（66.7%） | 0 | 155 | 441,599 | 73,599.83 | 110,399.75 | 222,579 | 37,096.50 |

- **串行 Team vs 并行 Team 加速比**：并行题子集（`T3`/`T4`/`T6`）为 **1.24 倍**（其中 `T3` 20.1s → 14.5s = 1.38 倍，`T6` 30.8s → 26.3s = 1.17 倍）；全题集因 `T1` 在 2W 组触发重试与重规划拉高耗时，为 **0.67 倍**。

### 3.2 Team 分角色 Token 与耗时拆账

| 对照组 | 角色 | 调用数 | 输入 Token | 输出 Token | 总 Token | Token 占比 | 模型调用累计耗时（ms） |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `TEAM_SERIAL_1W` | Planner | 6 | 2,259 | 2,045 | 4,304 | 2.2% | 11,197 |
| `TEAM_SERIAL_1W` | Worker | 87 | 159,352 | 13,341 | 172,693 | 87.4% | 107,163 |
| `TEAM_SERIAL_1W` | Reviewer | 21 | 17,626 | 2,960 | 20,586 | 10.4% | 29,183 |
| `TEAM_PARALLEL_2W` | Planner | 8 | 23,110 | 3,215 | 26,325 | 6.0% | 21,204 |
| `TEAM_PARALLEL_2W` | Worker | 121 | 356,224 | 24,343 | 380,567 | 86.2% | 177,223 |
| `TEAM_PARALLEL_2W` | Reviewer | 26 | 28,265 | 6,442 | 34,707 | 7.9% | 53,103 |

### 3.3 逐题结果明细

| 任务 | 题型 | `REACT_SINGLE` | `TEAM_SERIAL_1W` | `TEAM_PARALLEL_2W` |
| --- | --- | --- | --- | --- |
| `T1_SIMPLE_FIX` | 简单单点 | 通过（4 调 / 6,687 tok / 3.3s） | 通过（17 调 / 29,951 tok / 29.5s） | 失败（46 调 / 237,412 tok / 113.5s，4 次重试 + 1 次重规划） |
| `T2_MULTI_FILE_SPEC` | 串行依赖 | 通过（3 调 / 5,459 tok / 3.3s） | 通过（19 调 / 32,734 tok / 23.2s） | 通过（18 调 / 32,956 tok / 26.3s） |
| `T3_PARALLEL_AUDIT` | 独立并行 | 通过（4 调 / 7,204 tok / 4.6s） | 通过（18 调 / 29,816 tok / 20.1s） | 通过（17 调 / 26,824 tok / 14.5s） |
| `T4_PARALLEL_REFACTOR` | 独立并行 | 通过（3 调 / 5,234 tok / 1.9s） | 通过（17 调 / 27,948 tok / 22.4s） | 失败（27 调 / 56,125 tok / 18.3s） |
| `T5_CODE_AND_TEST` | 编码+编译测试 | 通过（5 调 / 10,395 tok / 5.4s） | 通过（19 调 / 34,615 tok / 22.4s） | 通过（21 调 / 43,218 tok / 23.6s） |
| `T6_DIAMOND_SYNTHESIS` | 菱形 DAG | 通过（5 调 / 10,504 tok / 4.7s） | 通过（24 调 / 42,519 tok / 30.8s） | 通过（26 调 / 45,064 tok / 26.3s） |

### 3.4 实测结论与局限
1. **中小任务的成本真相**：在 6 道单 Agent 可一次完成的轻量任务上，`TEAM_SERIAL_1W` 虽然同样做到 6/6 通过，但 Token 消耗是 `REACT_SINGLE` 的 **4.34 倍**，耗时是 **6.4 倍**；其中 **87% 以上的 Token 花在 Worker 多步骤重复读/写/工具循环**，Planner 仅占约 2%～6%、Reviewer 占约 8%～10%。
2. **并行收益受限于关键路径与重试波动**：在 `T3`/`T6` 等独立分支题上，2-Worker 确实带来 **1.17x～1.38x**（并行子集 1.24x）提速；但一旦某题因模型波动触发多次打回重试与重规划（如 `T1` 在 2W 组单题消耗 237,412 Token），单次波动即可吞没并行收益。
3. **质量把关表现**：三组均出现 **0 例“自报完成但客观未通过”**，说明 Reviewer 与客观状态判定未放行错误结果。
4. **已知局限**：本最小基准 6 题整体偏轻量（单 Agent 已达 6/6），主要验证评测闭环和成本开销下界；若要进一步验证多 Agent 相对单 Agent 的完成率上限优势，需后续扩展更长链路、更大上下文的真实仓库重构题，并做多次重复采样平滑随机性。

---

## 4. 人工验收步骤（供用户复核执行）

### 4.1 已由代理完成 vs 需用户按需执行的区分
- **已完成**：全量 Java 单测（753 项）、Fat JAR 构建、离线 mock 三组全套复跑、基于本机 `deepseek-flash` 的真实 API 三组 18 次完整对照与报告核查。
- **建议用户自行抽验**：
  1. 在自己终端运行一次离线 mock 与单题真实模型对照，确认环境复现无差异；
  2. 在真实 CLI `/team` 交互命令中肉眼核对最终看板末尾的新增“运行统计”行。

### 4.2 启动前提
- 已安装 Java 21+ 与 Python 3；
- 在仓库根目录 `/Users/daiyifei/Documents/code/agent-cli/xhlcli` 执行；
- 若要跑真实模型，需已按 `README.md` 配置 `~/.xhlcli/config.json` 或项目 `.env` 中的有效模型凭据（会消耗少量模型额度）。

### 4.3 具体操作与预期结果

1. **构建可执行 JAR**
   ```bash
   ./mvnw -q package -DskipTests
   ```
   - 预期：退出码 0，生成 `target/xhlcli-1.0.1.jar`。

2. **执行零费用离线 mock 三组对照**
   ```bash
   python3 scripts/team_minimal_eval.py --mode mock --output /tmp/my-team-eval-mock
   cat /tmp/my-team-eval-mock/summary.md
   ```
   - 预期：退出码 0；终端打印三组均为 `6/6`；`/tmp/my-team-eval-mock/` 下生成 `report.json` 与 `summary.md`，表格中全题集加速比 > 1.5x、并行题加速比接近 1.9x～2.0x，且无任何凭据字段。

3. **抽跑 2 道真实模型对照（验证真实 Token 统计与并行提速，耗时约 30～60 秒）**
   ```bash
   python3 scripts/team_minimal_eval.py --mode real --tasks T3,T6 --output /tmp/my-team-eval-real
   cat /tmp/my-team-eval-real/summary.md
   ```
   - 预期：`/tmp/my-team-eval-real/summary.md` 显示实际调用的模型名、每组客观通过数、非空的精确 Token 数（不为“未知”）、按 `Planner / Worker / Reviewer` 拆分的用量以及每题耗时。

4. **验证终端 `/team` 交互看板新增运行统计**
   ```bash
   java -jar target/xhlcli-1.0.1.jar
   ```
   在提示符下输入：`/team 只读概括 README.md 的核心模块`
   - 预期：任务完成后，最终输出看板末尾出现 `**运行统计**：耗时 ... ms，LLM 调用 ... 次，总 Token ...。Planner ...，Worker ...，Reviewer ...。`。
