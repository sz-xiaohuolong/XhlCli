package com.xhlcli.trace;

import com.xhlcli.agent.AgentRunner;
import com.xhlcli.cli.*;
import com.xhlcli.config.*;
import com.xhlcli.llm.CancellationToken;
import com.xhlcli.model.*;
import com.xhlcli.render.PlainRunRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TraceCliTest {
    @TempDir Path temp;
    @Test void parserRecognizesEveryTraceForm() {
        var parser = new ChatCommandParser();
        for (String input : List.of("/trace", "/trace list --failed", "/trace show run", "/trace step 1 --raw --prompt", "/trace export", "/trace clean --days 14"))
            assertEquals(ChatCommand.TRACE, parser.parse(input));
    }
    @Test void chatLoopQueriesExportsAndCleansPersistedTrace() throws Exception {
        try (var store = new TraceStore(temp.resolve("traces"), text -> text)) {
            store.recordRun(TraceStoreTest.run("cli", temp, Instant.now().toString()));
            store.recordSpan(TraceStoreTest.span("cli", "span"), TraceStoreTest.payload("cli", "span", "原始输出详情"));
            String output = loop(store, List.of("/trace", "/trace list --failed", "/trace show cli", "/trace step 1 cli", "/trace step 1 cli --raw --prompt",
                    "/trace export cli --format json", "/trace export --format md", "/trace clean --days 0", "/trace", "/exit"), RunStatus.COMPLETED);
            assertTrue(output.contains("执行轨迹 cli")); assertTrue(output.contains("原始输出已折叠"));
            assertTrue(output.contains("原始输出详情")); assertTrue(output.contains("已导出")); assertTrue(output.contains("已清理 1 条"));
            assertTrue(output.contains("暂无执行轨迹")); assertTrue(Files.isRegularFile(temp.resolve(".evidence/trace-cli.json")));
            assertTrue(Files.isRegularFile(temp.resolve(".evidence/trace-cli.md")));
        }
    }
    @Test void failedAndLimitedTurnsPrintTraceHint() throws Exception {
        try (var store = new TraceStore(temp.resolve("traces"), text -> text)) {
            for (RunStatus status : List.of(RunStatus.FAILED, RunStatus.LIMIT_REACHED))
                assertTrue(loop(store, List.of("执行测试", "/exit"), status).contains("提示：输入 /trace 查看本次执行轨迹"));
            assertFalse(loop(store, List.of("执行测试", "/exit"), RunStatus.COMPLETED).contains("提示：输入 /trace 查看本次执行轨迹"));
        }
    }
    @Test void malformedOptionsAreRejectedClearly() throws Exception {
        try (var store = new TraceStore(temp.resolve("traces"), text -> text)) {
            for (String input : List.of("step", "step 0", "list --limit 0", "list --mode bad", "clean --days -1", "list --limit", "show --raw", "list extra", "unknown"))
                assertThrows(IllegalArgumentException.class, () -> TraceCommands.execute(store, temp, input), input);
        }
    }
    private String loop(TraceStore store, List<String> input, RunStatus status) {
        var queue = new ArrayDeque<>(input); var output = new ByteArrayOutputStream();
        var renderer = new PlainRunRenderer(new PrintStream(output), new PrintStream(output), "fake-key");
        var agent = new AgentRunner() {
            public RunResult run(String input, RunEventSink events, CancellationToken token) { return new RunResult("test-run", status, "结果", "测试原因", 0, TokenUsage.unknown()); }
            public void clearHistory() {}
            public List<ChatMessage> history() { return List.of(ChatMessage.system("规则")); }
        };
        var config = new ChatConfig("fake-key", "fake-model", URI.create("https://example.invalid"), Duration.ofSeconds(1), Duration.ofSeconds(1),
                Duration.ofSeconds(1), LogLevel.WARN, new AgentSettings(5, Duration.ofSeconds(10)), Map.of());
        var loop = new ChatLoop(prompt -> queue.isEmpty() ? null : queue.removeFirst(), new ChatCommandParser(), agent, renderer, config);
        loop.setProjectDirectory(temp); loop.setTraceStore(store); assertEquals(0, loop.run()); return output.toString(java.nio.charset.StandardCharsets.UTF_8);
    }
}
