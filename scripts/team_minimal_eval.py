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
    try:
        return subprocess.run(command, check=False).returncode
    except FileNotFoundError:
        parser.error("缺少 java 命令，请使用项目要求的 JDK")


if __name__ == "__main__":
    raise SystemExit(main())
