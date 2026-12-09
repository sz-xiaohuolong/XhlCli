package com.xhlcli.desktop;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import com.xhlcli.trace.*;
import com.xhlcli.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Assumptions;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class DesktopTraceTest {
    @TempDir Path temp;
    private ObjectNode params(String... values) {
        var p = DesktopJson.MAPPER.createObjectNode(); for (int i=0; i<values.length; i+=2) p.put(values[i], values[i+1]); return p;
    }
    private static void await(BlockingQueue<ObjectNode> events) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            var event = events.poll(100, TimeUnit.MILLISECONDS);
            if (event != null && event.path("event").asText().equals("turn.finished")) return;
        } fail("桌面回合未及时结束");
    }
    @Test void rpcSupportsListTurnLookupFoldedDetailExportAndLegacyTurn() throws Exception {
        Path home = temp.resolve("home"), project = Files.createDirectory(temp.resolve("project"));
        try (var service = new DesktopService(home, Map.of(), e -> {})) {
            String projectId = service.handle("project.add", params("path", project.toString())).path("id").asText();
            String session = service.handle("session.create", params("projectId", projectId)).path("id").asText();
            try (var store = new TraceStore(home.resolve(".xhlcli/traces"), text -> text)) {
                var recorder = new DefaultTraceRecorder(store).scoped(session, "turn", text -> text);
                try (var execution = TraceExecution.start(recorder, "rpc-run", "REACT", "model", project, "测试目标")) {
                    TraceExecution.stream((messages, tools, listener, token) -> {
                        listener.onTextDelta("模型输出");
                        return new ChatResponse("模型输出", List.of(new ToolCall("call", "read_file", "{}")), new TokenUsage(3, 1, true));
                    }, List.of(ChatMessage.user("上下文")), List.of(), delta -> {}, new com.xhlcli.llm.CancellationToken());
                    TraceExecution.executeTool((call, token) -> new ToolResult(call.id(), call.name(), ToolResultStatus.SUCCESS,
                            "工具摘要", DesktopJson.MAPPER.createObjectNode().put("text", "原始输出"), 1, false, 0, ""),
                            new ToolCall("call", "read_file", "{}"), new com.xhlcli.llm.CancellationToken());
                    execution.finish(new RunResult("rpc-run", RunStatus.COMPLETED, "模型输出", "", 1, new TokenUsage(3,1,true)));
                }
            }
            var list = service.handle("traces.list", params("projectId", projectId, "mode", "react")); assertEquals(1, list.path("runs").size());
            assertEquals(1, service.handle("traces.list", params("sessionId", session)).path("runs").size());
            assertEquals(0, service.handle("traces.list", params("projectId", projectId).put("failedOnly", true)).path("runs").size());
            assertTrue(service.handle("traces.get", params("runId", "rpc-run")).path("found").asBoolean());
            assertTrue(service.handle("traces.get", params("sessionId", session, "turnId", "turn")).path("found").asBoolean());
            assertFalse(service.handle("traces.get", params("sessionId", session, "turnId", "legacy")).path("found").asBoolean());
            var step = service.handle("traces.step", params("runId", "rpc-run").put("stepNumber", 1));
            assertTrue(step.at("/observations/0/rawOutput").isNull());
            var raw = service.handle("traces.step", params("runId", "rpc-run").put("stepNumber", 1).put("includeRaw", true));
            assertTrue(raw.at("/observations/0/rawOutput").asText().contains("原始输出"));
            assertThrows(IllegalArgumentException.class, () -> service.handle("traces.step", params("runId", "rpc-run")));
            assertThrows(IllegalArgumentException.class, () -> service.handle("traces.step", params().put("stepNumber", 1)));
            var exported = service.handle("traces.export", params("runId", "rpc-run", "projectId", projectId, "format", "json"));
            assertTrue(exported.path("ok").asBoolean()); assertEquals(".evidence/trace-rpc-run.json", exported.path("relativePath").asText());
            assertTrue(Files.isRegularFile(Path.of(exported.path("path").asText())));
            var entry = DesktopCommands.catalog(null).stream().filter(e -> e.command().equals("/trace")).findFirst().orElseThrow();
            assertFalse(entry.requiresModel());
            try (var resources = new DesktopWorkspace(home, project, new DesktopConfig(home, Map.of()))) {
                assertTrue(DesktopCommands.local(DesktopCommands.parse("/trace"), resources, home, project, new DesktopConfig(home, Map.of()),
                        DesktopJson.MAPPER.createObjectNode(), List.of(), new com.xhlcli.llm.CancellationToken(), m -> {}).contains("rpc-run"));
            }
        }
    }
    @Test void modelTurnPersistsTraceIdAndLocalCommandUsesIt() throws Exception {
        HttpServer server;
        try { server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); }
        catch (IOException denied) { Assumptions.assumeTrue(false, "当前环境不允许绑定本地 HTTP 测试端口"); return; }
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            String text = "data: {\"choices\":[{\"delta\":{\"content\":\"完成\"},\"finish_reason\":null}]}\n\n"
                    + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":4,\"completion_tokens\":1}}\n\n"
                    + "data: [DONE]\n\n";
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8); exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length); try (var stream = exchange.getResponseBody()) { stream.write(bytes); }
        }); server.start();
        Path home = temp.resolve("home"), project = Files.createDirectory(temp.resolve("project")); var events = new LinkedBlockingQueue<ObjectNode>();
        try (var service = new DesktopService(home, Map.of("DEEPSEEK_API_KEY", "fake-test-key", "DEEPSEEK_BASE_URL", "http://127.0.0.1:" + server.getAddress().getPort()), events::add)) {
            String projectId = service.handle("project.add", params("path", project.toString())).path("id").asText();
            String session = service.handle("session.create", params("projectId", projectId, "model", "deepseek:deepseek-chat")).path("id").asText();
            service.handle("turn.start", params("sessionId", session, "input", "测试模型回合")); await(events);
            var turn = service.handle("state", params()).at("/sessions/0/turns/0");
            assertEquals("completed", turn.path("status").asText()); assertFalse(turn.path("traceRunId").asText().isBlank());
            assertTrue(service.handle("traces.get", params("runId", turn.path("traceRunId").asText())).path("found").asBoolean());
            assertTrue(service.handle("traces.get", params("sessionId", session, "turnId", turn.path("id").asText())).path("found").asBoolean());
            service.handle("turn.start", params("sessionId", session, "input", "/trace")); await(events);
            var traceTurn = service.handle("state", params()).at("/sessions/0/turns/1"); assertEquals("completed", traceTurn.path("status").asText());
            assertTrue(traceTurn.path("answer").asText().contains(turn.path("traceRunId").asText()));
        } finally { server.stop(0); }
    }
}
