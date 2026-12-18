#!/usr/bin/env python3
"""在临时项目中，使用真实 CLI 和桌面后端验证 /learn 的确认、隔离及跨进程召回。"""

import json
import os
from pathlib import Path
import re
import select
import subprocess
import tempfile
import threading
import time
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ROOT = Path(__file__).resolve().parents[1]
JAR = ROOT / 'target/xhlcli-1.0.1.jar'
EVIDENCE = ROOT / '.evidence/verify-xhlcli/learn-e2e'
PROMPT = '构建 AtlasWidget 时请先检查 Maven Wrapper。'
PROJECT = '构建 AtlasWidget 前先检查 Maven Wrapper。'
GLOBAL = 'AtlasWidget 的构建说明采用中文。'
REASON = '用户纠正了构建方式。'
SECRET = 'synthetic-private-value-21576'


def dump(value):
    return json.dumps(value, ensure_ascii=False)


class Model(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def do_POST(self):
        request = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        self.server.calls.append(request)
        if request.get('tools'):
            answer = '好的，已了解 AtlasWidget 的构建要求。'
        else:
            answer = dump({'rules': [{'rule': PROJECT, 'reason': REASON},
                                     {'rule': GLOBAL, 'reason': '用户偏好中文。'}]})
        delta = {'choices': [{'delta': {'content': answer}}]}
        body = ('data: ' + dump(delta) + '\n\ndata: [DONE]\n\n').encode()
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream; charset=utf-8')
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)


class Console:
    def __init__(self, process):
        self.process = process
        self.buffer = b''

    def send(self, text):
        self.process.stdin.write((text + '\n').encode())
        self.process.stdin.flush()

    def read(self, delimiter=b'You > '):
        deadline = time.monotonic() + 20
        while delimiter not in self.buffer:
            remaining = deadline - time.monotonic()
            if remaining <= 0 or not select.select([self.process.stdout], [], [], remaining)[0]:
                raise TimeoutError('等待应用响应超时：' + repr(self.buffer[-240:]))
            data = os.read(self.process.stdout.fileno(), 65536)
            if not data:
                raise RuntimeError('应用提前退出：' + repr(self.buffer[-240:]))
            self.buffer += data
        response, _, self.buffer = self.buffer.partition(delimiter)
        return response.decode()

    def ask(self, text):
        self.send(text)
        return self.read()

    def rpc(self, method, **params):
        self.send(dump({'id': 1, 'method': method, 'params': params}))
        reply = turn = None
        while reply is None or (method == 'turn.start' and turn is None):
            msg = json.loads(self.read(b'\n'))
            if 'id' in msg:
                assert 'error' not in msg, msg
                reply = msg['result']
            if msg.get('event') == 'turn.finished':
                assert msg['sessionId'] == params['sessionId'], msg
                turn = msg['data']
        if turn is not None:
            assert turn['status'] == 'completed', turn
            return turn['answer']
        return reply


@contextmanager
def launch(env, cwd, desktop=False):
    args = ['java', '-Duser.home=' + env['HOME']]
    args += ['-cp', str(JAR), 'com.xhlcli.desktop.DesktopMain'] if desktop else ['-jar', str(JAR)]
    with subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.PIPE, env=env, cwd=cwd) as process:
        try:
            console = Console(process)
            if desktop:
                assert json.loads(console.read(b'\n'))['event'] == 'ready'
            else:
                console.read()
            yield console
            if not desktop:
                console.send('/exit')
            process.stdin.close()
            assert process.wait(timeout=15) == 0, process.returncode
        finally:
            if process.poll() is None:
                process.kill()


def memories(folder):
    file = folder / '.xhlcli/memory/long_term.jsonl'
    return [json.loads(line) for line in file.read_text().splitlines()] if file.exists() else []


def selection(preview, number):
    assert PROJECT in preview and GLOBAL in preview and REASON in preview, preview
    match = re.search(r'/learn save ([a-zA-Z0-9_-]+) ', preview)
    assert match, preview
    return f'/learn save {match[1]} {number}'


def verify(root, server):
    home, first, other = [root / name for name in ('home', 'project-a', 'project-b')]
    for folder in (home, first, other):
        folder.mkdir()
    env = {k: os.environ[k] for k in ('PATH', 'JAVA_HOME', 'LANG', 'TMPDIR') if k in os.environ}
    env.update(HOME=str(home), XHLCLI_DESKTOP_TEST_HOME=str(home), TERM='dumb', NO_COLOR='1',
               XHLCLI_TRACE_DIR=str(root / 'traces'), XHLCLI_REFLEXION_ENABLED='false',
               DEEPSEEK_API_KEY='fixture-learn-only', DEEPSEEK_MODEL='deepseek-chat',
               DEEPSEEK_BASE_URL=f'http://127.0.0.1:{server.server_port}/v1')
    calls = server.calls
    with launch(env, first) as cli:
        assert '/learn' in cli.ask('/help')
        cli.ask('/learn')
        assert not calls, '空会话不应调用模型'
        cli.ask(PROMPT + ' 示例凭据：Bearer ' + SECRET)
        preview = cli.ask('/learn 关注构建步骤')
        save = selection(preview, 1)
        assert len(calls) == 2 and not calls[-1].get('tools')
        request = dump(calls[-1]['messages'])
        assert PROMPT in request and '关注构建步骤' in request and '已了解' in request
        assert SECRET not in request, '对话中的凭据进入了提炼请求'
        assert not memories(first) and not memories(home)
        cli.ask(save + ',9')
        assert not memories(first), '含无效编号时不应部分保存'
        answer = cli.ask(save)
        rows = memories(first)
        assert len(rows) == 1 and rows[0]['content'] == PROJECT and rows[0]['scope'] == 'project', answer
        assert rows[0]['id'] in answer and not memories(home), answer
        assert len(calls) == 2, '保存时不应调用模型'
        assert rows[0]['id'] in cli.ask('/memory list')
        assert PROJECT in cli.ask('/memory recall AtlasWidget')
        stale = selection(cli.ask('/learn'), 2)
        assert PROJECT not in dump(calls[-1]), '记忆管理命令的输出被用来生成候选'
    with launch(env, first) as cli:
        assert '失效' in cli.ask(stale)
        assert len(memories(first)) == 1
        n = len(calls)
        cli.ask('构建 AtlasWidget')
        assert len(calls) == n + 1 and calls[-1].get('tools')
        messages = calls[-1]['messages']
        assert any(m['role'] == 'user' and PROJECT in m['content'] and rows[0]['id'] in m['content'] for m in messages)
        assert GLOBAL not in dump(messages) and REASON not in dump(messages)
        cleared = selection(cli.ask('/learn'), 2)
        cli.ask('/clear')
        assert '失效' in cli.ask(cleared)
        assert len(memories(first)) == 1
    with launch(env, first, desktop=True) as app:
        project = app.rpc('project.add', path=str(first))['id']
        session = app.rpc('session.create', projectId=project)['id']
        second = app.rpc('session.create', projectId=project)['id']
        catalog = app.rpc('commands.list', sessionId=session)
        assert any(entry['command'] == '/learn' for entry in catalog)

        def turn(text, sid=session):
            return app.rpc('turn.start', sessionId=sid, input=text)

        turn('我希望 AtlasWidget 的构建说明统一使用中文。')
        previous = selection(turn('/learn --global'), 2)
        assert PROJECT not in dump(calls[-1]), '自动召回的参考资料进入了学习输入'
        turn('/learn cancel')
        turn(previous)
        assert not memories(home)
        turn('继续说明 AtlasWidget')
        assert GLOBAL not in dump(calls[-1]) and REASON not in dump(calls[-1]), '未确认候选混入了模型上下文'
        save = selection(turn('/learn --global 关注说明语言'), 2)
        before = len(calls)
        assert save != previous and not memories(home)
        turn(previous)
        turn(save, second)
        assert not memories(home), '过期或其他会话的确认写入了记忆'
        answer = turn(save)
        rows = memories(home)
        assert len(rows) == 1 and rows[0]['content'] == GLOBAL and rows[0]['scope'] == 'global', answer
        assert rows[0]['id'] in answer and len(memories(first)) == 1
        assert len(calls) == before, '确认操作产生了额外请求'
    with launch(env, other) as cli:
        n = len(calls)
        cli.ask('构建 AtlasWidget')
        assert len(calls) == n + 1 and calls[-1].get('tools')
        messages = calls[-1]['messages']
        assert any(m['role'] == 'user' and GLOBAL in m['content'] for m in messages)
        assert PROJECT not in dump(messages), '项目记忆跨项目泄漏'
        cli.ask('/memory delete ' + rows[0]['id'])
        assert not memories(home)
    return {'result': 'PASS', 'processes': 4, 'requests': len(calls),
            'project_recalled_after_restart': True, 'desktop_cancel_and_session_isolation': True,
            'only_global_recalled_in_second_project': True, 'global_deleted': True}


def main():
    if not __debug__:
        raise RuntimeError('验收需要启用 Python 断言')
    if not JAR.is_file():
        raise FileNotFoundError('请先运行 ./mvnw -q package -DskipTests')
    with tempfile.TemporaryDirectory(prefix='xhlcli-learn-') as folder, ThreadingHTTPServer(('127.0.0.1', 0), Model) as server:
        server.calls = []
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            report = verify(Path(folder).resolve(), server)
        finally:
            server.shutdown()
    EVIDENCE.mkdir(parents=True, exist_ok=True)
    (EVIDENCE / 'summary.json').write_text(dump(report) + '\n')
    print(dump(report))


if __name__ == '__main__':
    main()
