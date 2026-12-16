#!/usr/bin/env python3
"""End-to-end real Fat JAR verification for XhlCLI Phase 20 (Reflexion) + Trace + DesktopMain stdio."""
from __future__ import annotations

import http.server
import json
import os
import shutil
import stat
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[4]
JAR_PATH = REPO_ROOT / "target" / "xhlcli-1.0.1.jar"
EVIDENCE_DIR = REPO_ROOT / ".evidence" / "verify-xhlcli" / "reflexion-e2e"
SYNTHETIC_SECRET = "fixture-token-99887766"


class MockLlmState:
    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.requests: list[dict] = []
        self.actor_calls = 0
        self.reflection_calls = 0


def make_handler(state: MockLlmState):
    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, fmt: str, *args) -> None:
            return

        def do_POST(self) -> None:
            length = int(self.headers.get("Content-Length", "0"))
            raw = self.rfile.read(length).decode("utf-8", errors="replace")
            payload = json.loads(raw)
            messages = payload.get("messages") or []
            tools = payload.get("tools") or []
            sys_text = messages[0].get("content", "") if messages else ""
            is_reflection = (not tools) and ("仅根据真实轨迹生成中文 JSON 对象" in sys_text)

            with state.lock:
                state.requests.append({
                    "index": len(state.requests) + 1,
                    "path": self.path,
                    "is_reflection": is_reflection,
                    "tools_count": len(tools),
                    "messages": messages,
                })
                if is_reflection:
                    state.reflection_calls += 1
                    reflection_json = json.dumps({
                        "symptom": "read_file 读取 missing_build_config.yaml 失败（文件不存在）",
                        "rootCause": "未先调用 list_dir 确认项目真实文件名即直接读取",
                        "lesson": f"读取构建配置文件前，必须先调用 list_dir 确认真实文件名（如 actual_config.yaml），避免盲目读取不存在路径。泄露样本 Bearer {SYNTHETIC_SECRET}",
                        "tags": ["read_file", "build_config", "list_dir"],
                        "confidence": "HIGH",
                    }, ensure_ascii=False)
                    sse = (
                        f"data: {json.dumps({'choices': [{'delta': {'content': reflection_json}}]}, ensure_ascii=False)}\n\n"
                        "data: [DONE]\n\n"
                    )
                else:
                    state.actor_calls += 1
                    if state.actor_calls == 1:
                        # Session 1 iter 0: call read_file on a missing file (no HITL required)
                        delta = {
                            "tool_calls": [{
                                "index": 0,
                                "id": "call-missing-1",
                                "type": "function",
                                "function": {
                                    "name": "read_file",
                                    "arguments": json.dumps({"path": "missing_build_config.yaml"}),
                                },
                            }]
                        }
                        sse = (
                            f"data: {json.dumps({'choices': [{'delta': delta}]}, ensure_ascii=False)}\n\n"
                            "data: [DONE]\n\n"
                        )
                    elif state.actor_calls == 2:
                        # Session 1 iter 1: finish without recovering the failed tool call -> PARTIAL_FAILURE
                        delta = {"content": "无法读取 missing_build_config.yaml，本轮先结束。"}
                        sse = (
                            f"data: {json.dumps({'choices': [{'delta': delta}]}, ensure_ascii=False)}\n\n"
                            "data: [DONE]\n\n"
                        )
                    else:
                        # Session 2 iter 0: clean completion after receiving injected lesson
                        delta = {"content": "已参考历史教训先核对目录，完成 build_config 检查。"}
                        sse = (
                            f"data: {json.dumps({'choices': [{'delta': delta}]}, ensure_ascii=False)}\n\n"
                            "data: [DONE]\n\n"
                        )

            body = sse.encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    return Handler


def clean_env(home_dir: Path, trace_dir: Path, base_url: str) -> dict[str, str]:
    env = dict(os.environ)
    for proxy_key in ("HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "http_proxy", "https_proxy", "all_proxy"):
        env.pop(proxy_key, None)
    env["NO_PROXY"] = "127.0.0.1,localhost"
    env["HOME"] = str(home_dir)
    env["XHLCLI_TRACE_DIR"] = str(trace_dir)
    env["DEEPSEEK_API_KEY"] = "fixture-local-deepseek-key"
    env["DEEPSEEK_BASE_URL"] = base_url
    env["DEEPSEEK_MODEL"] = "deepseek-chat"
    env["XHLCLI_REFLEXION_ENABLED"] = "true"
    return env


def run_cli(project_dir: Path, env: dict[str, str], commands: list[str]) -> subprocess.CompletedProcess[str]:
    stdin_text = "\n".join(commands) + "\n"
    return subprocess.run(
        ["java", f"-Duser.home={env['HOME']}", "-jar", str(JAR_PATH)],
        cwd=str(project_dir),
        env=env,
        input=stdin_text,
        text=True,
        capture_output=True,
        timeout=60,
    )


def verify_desktop_bridge(project_dir: Path, desktop_home: Path) -> dict:
    env = dict(os.environ)
    for proxy_key in ("HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "http_proxy", "https_proxy", "all_proxy"):
        env.pop(proxy_key, None)
    env["XHLCLI_DESKTOP_TEST_HOME"] = str(desktop_home)
    proc = subprocess.Popen(
        ["java", "-cp", str(JAR_PATH), "com.xhlcli.desktop.DesktopMain"],
        cwd=str(REPO_ROOT),
        env=env,
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
    )
    responses = []
    try:
        assert proc.stdin is not None and proc.stdout is not None
        def send(req_id: int, method: str, params: dict) -> dict:
            proc.stdin.write(json.dumps({"id": req_id, "method": method, "params": params}, ensure_ascii=False) + "\n")
            proc.stdin.flush()
            deadline = time.time() + 15
            while time.time() < deadline:
                line = proc.stdout.readline()
                if not line:
                    raise RuntimeError("DesktopMain exited unexpectedly")
                msg = json.loads(line)
                if msg.get("id") == req_id:
                    responses.append(msg)
                    return msg
            raise TimeoutError(f"DesktopMain timeout on {method}")

        state_resp = send(1, "state", {})
        proj_resp = send(2, "project.add", {"path": str(project_dir)})
        project_id = proj_resp["result"]["id"]
        sess_resp = send(3, "session.create", {"projectId": project_id})
        session_id = sess_resp["result"]["id"]
        cmds_resp = send(4, "commands.list", {"sessionId": session_id})
        catalog_text = json.dumps(cmds_resp["result"], ensure_ascii=False)
        if "/reflexion wait" not in catalog_text:
            raise AssertionError("Desktop commands.list missing /reflexion wait")

        proc.stdin.close()
        proc.wait(timeout=10)
        return {
            "exit_code": proc.returncode,
            "state_ok": "result" in state_resp,
            "commands_has_reflexion": "/reflexion wait" in catalog_text,
        }
    finally:
        if proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                proc.kill()


def main() -> int:
    if not JAR_PATH.is_file():
        print(f"[FAIL] Missing Fat JAR: {JAR_PATH}", file=sys.stderr)
        return 1

    # 1. Doctor check
    ver = subprocess.run(["java", "-jar", str(JAR_PATH), "--version"], capture_output=True, text=True, timeout=15)
    if ver.returncode != 0 or "XhlCLI 1.0.1" not in ver.stdout:
        print(f"[FAIL] Doctor --version failed: rc={ver.returncode} out={ver.stdout!r} err={ver.stderr!r}", file=sys.stderr)
        return 1

    EVIDENCE_DIR.mkdir(parents=True, exist_ok=True)
    tmp_root = Path(tempfile.mkdtemp(prefix="xhlcli-verify-rfx-"))
    home_dir = tmp_root / "home"
    project_dir = tmp_root / "project"
    trace_dir = tmp_root / "traces"
    desktop_home = tmp_root / "desktop-home"
    home_dir.mkdir()
    project_dir.mkdir()
    trace_dir.mkdir()
    desktop_home.mkdir()
    (project_dir / "actual_config.yaml").write_text("name: demo\n", encoding="utf-8")

    state = MockLlmState()
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), make_handler(state))
    port = server.server_address[1]
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()

    try:
        base_url = f"http://127.0.0.1:{port}/v1"
        env = clean_env(home_dir, trace_dir, base_url)

        # 2. Session 1: failure -> async reflection -> persist
        s1 = run_cli(project_dir, env, [
            "请检查项目 build_config 配置",
            "/reflexion wait",
            "/reflexion status",
            "/reflexion list",
            "/exit",
        ])
        (EVIDENCE_DIR / "session1.log").write_text(
            f"EXIT={s1.returncode}\n--- STDOUT ---\n{s1.stdout}\n--- STDERR ---\n{s1.stderr}\n",
            encoding="utf-8",
        )
        assert s1.returncode == 0, f"Session 1 failed: {s1.stderr}"
        assert "反思队列已排空" in s1.stdout, f"Session 1 wait missing: {s1.stdout}"
        assert "已写入：1" in s1.stdout, f"Session 1 status missing reflected=1: {s1.stdout}"
        assert SYNTHETIC_SECRET not in s1.stdout, "Secret leaked in Session 1 stdout!"

        episodes_file = project_dir / ".xhlcli" / "reflexion" / "episodes.jsonl"
        assert episodes_file.is_file(), f"Missing episodes.jsonl at {episodes_file}"
        mode = stat.S_IMODE(episodes_file.stat().st_mode)
        assert mode == 0o600, f"Expected 0600 permissions, got {oct(mode)}"
        raw_episodes = episodes_file.read_text(encoding="utf-8").strip().splitlines()
        assert len(raw_episodes) == 1, f"Expected 1 persisted episode, got {len(raw_episodes)}"
        assert SYNTHETIC_SECRET not in raw_episodes[0], "Secret leaked in episodes.jsonl!"
        episode = json.loads(raw_episodes[0])
        episode_id = episode["id"]
        assert episode_id.startswith("rfx-"), f"Unexpected episode id: {episode_id}"
        assert "list_dir" in episode["lesson"], f"Lesson missing expected content: {episode}"

        # 3. Session 2 (brand new JVM process!): Next Session auto-inject + show + delete + list
        s2 = run_cli(project_dir, env, [
            "请检查项目 build_config 配置",
            f"/reflexion show {episode_id}",
            f"/reflexion delete {episode_id}",
            "/reflexion list",
            "/exit",
        ])
        (EVIDENCE_DIR / "session2.log").write_text(
            f"EXIT={s2.returncode}\n--- STDOUT ---\n{s2.stdout}\n--- STDERR ---\n{s2.stderr}\n",
            encoding="utf-8",
        )
        assert s2.returncode == 0, f"Session 2 failed: {s2.stderr}"
        assert f"ID：{episode_id}" in s2.stdout, f"Session 2 show output missing id: {s2.stdout}"
        assert "已删除指定教训" in s2.stdout, f"Session 2 delete output missing: {s2.stdout}"
        assert "暂无反思教训" in s2.stdout, f"Session 2 empty list missing: {s2.stdout}"
        assert SYNTHETIC_SECRET not in s2.stdout, "Secret leaked in Session 2 stdout!"
        assert episodes_file.read_text(encoding="utf-8").strip() == "", "episodes.jsonl should be empty after delete"

        # 4. Assert exact HTTP wire-level requests recorded by Mock LLM server
        with state.lock:
            assert state.reflection_calls == 1, f"Expected exactly 1 reflection call (clean Session 2 must skip), got {state.reflection_calls}"
            assert state.actor_calls == 3, f"Expected 3 actor calls total, got {state.actor_calls}"
            s2_actor_req = [r for r in state.requests if not r["is_reflection"]][-1]
            msgs = s2_actor_req["messages"]
            assert msgs[0]["role"] == "system", f"Expected messages[0] system, got {msgs[0]['role']}"
            assert msgs[1]["role"] == "user", f"Expected injected lesson as user role, got {msgs[1]['role']}"
            assert "历史反思教训（Reflexion 情景记忆）" in msgs[1]["content"], "Missing Reflexion header in Session 2 request"
            assert "必须先调用 list_dir 确认真实文件名" in msgs[1]["content"], "Missing Session 1 lesson in Session 2 request"
            assert SYNTHETIC_SECRET not in json.dumps(msgs, ensure_ascii=False), "Secret leaked in Session 2 LLM request!"

        # 5. Assert Trace JSONL recorded reflexionEpisodeIds & reflexionTokens
        trace_runs_dir = trace_dir / "runs"
        trace_files = sorted(trace_runs_dir.glob("*.jsonl")) if trace_runs_dir.is_dir() else []
        trace_has_reflexion_meta = False
        for tf in trace_files:
            content = tf.read_text(encoding="utf-8")
            if episode_id in content and '"reflexionTokens"' in content:
                trace_has_reflexion_meta = True
                break
        assert trace_has_reflexion_meta, f"No trace JSONL under {trace_runs_dir} recorded reflexionEpisodeIds={episode_id}"

        # 6. Verify DesktopMain stdio bridge
        desktop_result = verify_desktop_bridge(project_dir, desktop_home)
        assert desktop_result["exit_code"] == 0 and desktop_result["commands_has_reflexion"], desktop_result

        summary = {
            "status": "PASS",
            "jar": str(JAR_PATH),
            "doctor_version": ver.stdout.strip(),
            "session1_episode_id": episode_id,
            "episodes_file_mode": oct(mode),
            "secret_redacted": True,
            "session2_next_session_injected": True,
            "session2_injected_role": msgs[1]["role"],
            "mock_actor_calls": state.actor_calls,
            "mock_reflection_calls": state.reflection_calls,
            "trace_recorded_reflexion_meta": trace_has_reflexion_meta,
            "desktop_bridge": desktop_result,
        }
        (EVIDENCE_DIR / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(summary, ensure_ascii=False, indent=2))
        return 0
    finally:
        server.shutdown()
        server.server_close()
        shutil.rmtree(tmp_root, ignore_errors=True)


if __name__ == "__main__":
    raise SystemExit(main())
