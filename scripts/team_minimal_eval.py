#!/usr/bin/env python3
"""运行多 Agent 最小评测并生成 JSON 与 Markdown 报告。"""

import argparse
import subprocess
from pathlib import Path


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=("mock", "real"), default="mock", help="离线模拟或使用本机模型配置")
    parser.add_argument("--tasks", help="题目编号，逗号分隔，例如 T1,T3")
    parser.add_argument("--output", type=Path, help="报告目录，缺省时新建临时目录")
    parser.add_argument("--project", type=Path, default=Path.cwd(), help="项目配置目录，缺省为当前目录")
    parser.add_argument("--reasoning", choices=("none", "default"), default="none", help="推理设置")
    parser.add_argument("--timeout-sec", type=int, default=180, help="每组每题的限时（秒）")
    parser.add_argument("--pipeline", action="store_true", help="启用四维自动化评估流水线")
    parser.add_argument("--groups", help="执行组，逗号分隔：REACT_SINGLE、TEAM_SERIAL_1W、TEAM_PARALLEL_2W")
    parser.add_argument("--repeats", type=int, default=1, help="流水线中每题每组重复次数")
    parser.add_argument("--judge", choices=("off", "mock", "real"), default="off", help="可选的独立模型评审")
    parser.add_argument("--judge-model", help="评审模型，格式为 provider:model；缺省复用当前模型配置")
    parser.add_argument("--max-model-calls", type=int, help="流水线最多发出的被测模型请求数，默认 500")
    parser.add_argument("--max-tokens", type=int, help="被测模型已知 Token 预算，默认 250000；在调用之间检查")
    parser.add_argument("--budget-sec", type=int, help="整批运行时间预算，默认 900 秒")
    parser.add_argument("--baseline", type=Path, help="对比同口径的既有流水线 report.json")
    parser.add_argument("--max-judge-calls", type=int, help="校准和正式评审合计调用上限，默认 100")
    parser.add_argument("--max-judge-tokens", type=int, help="评审已知 Token 预算，默认 50000")
    parser.add_argument("--calibration", type=Path, help="带版本与标签来源的评审校准 JSON")
    args = parser.parse_args()
    if not 1 <= args.timeout_sec <= 3600:
        parser.error("--timeout-sec 必须为 1 至 3600 秒")

    root = Path(__file__).resolve().parent.parent
    jar = root / "target" / "xhlcli-1.0.1.jar"
    if not jar.is_file():
        parser.error("缺少评测 JAR，请先在仓库执行 ./mvnw package -DskipTests")

    command = [
        "java", "-cp", str(jar), "com.xhlcli.team.eval.TeamEvalMain",
        "--mode", args.mode, "--project", str(args.project),
        "--reasoning", args.reasoning, "--timeout-sec", str(args.timeout_sec),
    ]
    if args.tasks is not None:
        command.extend(("--tasks", args.tasks))
    if args.output is not None:
        command.extend(("--output", str(args.output)))
    if args.pipeline:
        command.extend(("--pipeline", "true", "--repeats", str(args.repeats), "--judge", args.judge))
        if args.judge_model is not None:
            command.extend(("--judge-model", args.judge_model))
        if args.groups is not None:
            command.extend(("--groups", args.groups))
        if args.baseline is not None:
            command.extend(("--baseline", str(args.baseline)))
        if args.calibration is not None:
            command.extend(("--calibration", str(args.calibration)))
        for flag, value in (("--max-model-calls", args.max_model_calls), ("--max-tokens", args.max_tokens), ("--budget-sec", args.budget_sec),
                            ("--max-judge-calls", args.max_judge_calls), ("--max-judge-tokens", args.max_judge_tokens)):
            if value is not None:
                command.extend((flag, str(value)))
    elif args.groups is not None or args.repeats != 1 or args.judge != "off" or args.judge_model is not None or args.baseline is not None or args.calibration is not None or any(value is not None for value in (args.max_model_calls, args.max_tokens, args.budget_sec, args.max_judge_calls, args.max_judge_tokens)):
        parser.error("--groups 与 --repeats 需要同时使用 --pipeline")
    try:
        return subprocess.run(command, check=False).returncode
    except FileNotFoundError:
        parser.error("缺少 java 命令，请使用项目要求的 JDK")


if __name__ == "__main__":
    raise SystemExit(main())
