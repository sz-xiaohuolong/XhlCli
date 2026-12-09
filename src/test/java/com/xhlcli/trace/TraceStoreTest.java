package com.xhlcli.trace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.DriverManager;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TraceStoreTest {
    @TempDir Path temp;
    private static final ObjectMapper MAPPER = new ObjectMapper();
    static TraceRun run(String id, Path workspace, String started) {
        return new TraceRun(id, "session", "turn", "REACT", "model", workspace.toString(), "测试目标", "COMPLETED",
                started, Instant.now().toString(), 5, 10, 2, true, 1, 1, "");
    }
    static TracePayload payload(String id, String span, String raw) throws Exception {
        var node = MAPPER.createObjectNode().put("runId", id).put("spanId", span).put("iteration", 1).put("kind", "TOOL")
                .put("toolCallId", "call").put("toolName", "read_file").put("argumentsJson", "{\"api_key\":\"abcdefghijklmnopqrstuvwxyz\"}")
                .put("approver", "policy").put("policyReason", "测试原因").put("outputSummary", "输出摘要").put("rawOutput", raw);
        return MAPPER.treeToValue(node, TracePayload.class);
    }
    static TraceSpan span(String id, String span) {
        return new TraceSpan(span, id, null, 1, 1, "TOOL", "read_file", "OK", Instant.now().toString(), 5, -1, 0, 0, false, "摘要", 0);
    }
    @Test void writesBothTracksAndFlushesBeforeQueries() throws Exception {
        try (var store = new TraceStore(temp.resolve("traces"), text -> text)) {
            store.recordRun(run("run", temp, Instant.now().toString()));
            store.recordSpan(span("run", "span"), payload("run", "span", "正文"));
            var detail = store.getRunDetail("run").orElseThrow();
            assertEquals(1, detail.spans().size()); assertEquals(1, detail.spans().getFirst().payloadLine());
            assertEquals("正文", store.getStepDetail("run", 1, true).orElseThrow().observations().getFirst().rawOutput());
            assertNull(store.getStepDetail("run", 1, false).orElseThrow().observations().getFirst().rawOutput());
            assertEquals("run", store.getRunDetailByTurn("session", "turn").orElseThrow().run().runId());
            assertTrue(store.awaitFlush(Duration.ofSeconds(2)));
            assertTrue(Files.isRegularFile(temp.resolve("traces/runs/run.jsonl")));
            try (var db = DriverManager.getConnection("jdbc:sqlite:" + temp.resolve("traces/index.db")); var query = db.createStatement()) {
                try (var rs = query.executeQuery("SELECT count(*) FROM trace_spans")) { assertTrue(rs.next()); assertEquals(1, rs.getInt(1)); }
                try (var rs = query.executeQuery("PRAGMA journal_mode")) { assertTrue(rs.next()); assertEquals("wal", rs.getString(1)); }
            }
        }
        try (var store = new TraceStore(temp.resolve("traces"), text -> text)) { assertTrue(store.getRun("run").isPresent()); }
    }
    @Test void redactsEveryTrackAndNeverStoresImageData() throws Exception {
        String image = "data:image/png;base64," + "YWJj".repeat(100);
        try (var store = new TraceStore(temp.resolve("traces"), text -> text.replace("private-value", "***"))) {
            store.recordRun(run("safe", temp, Instant.now().toString()));
            store.recordSpan(span("safe", "span"), payload("safe", "span", "Bearer abcdefghijklmnopqrstuvwxyz private-value " + image));
            store.awaitFlush(Duration.ofSeconds(2));
            String body = Files.readString(temp.resolve("traces/runs/safe.jsonl"));
            assertFalse(body.contains("abcdefghijklmnopqrstuvwxyz")); assertFalse(body.contains("private-value"));
            assertFalse(body.contains("YWJj")); assertTrue(body.contains("[image]"));
            try { assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(temp.resolve("traces/runs/safe.jsonl"))); }
            catch (UnsupportedOperationException unsupported) { /* 非 POSIX 环境。 */ }
        }
    }
    @Test void capsUtf8TextAt64KiBAndPreservesOriginalLength() throws Exception {
        try (var store = new TraceStore(temp.resolve("traces"), text -> text)) {
            store.recordRun(run("large", temp, Instant.now().toString()));
            String raw = "输出".repeat(40000); store.recordSpan(span("large", "span"), payload("large", "span", raw));
            var observation = store.getStepDetail("large", 1, true).orElseThrow().observations().getFirst();
            assertTrue(observation.truncated()); assertEquals(raw.length(), observation.originalChars());
            assertTrue(observation.rawOutput().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 65536);
            assertFalse(observation.rawOutput().contains("�"));
        }
    }
    @Test void rejectsTraversalAndSymbolicLinks() throws Exception {
        try (var store = new TraceStore(temp.resolve("traces"), text -> text)) {
            for (String id : List.of("../escape", "x/y", "", "x".repeat(129))) {
                assertThrows(IllegalArgumentException.class, () -> store.recordRun(run(id, temp, Instant.now().toString())));
                assertThrows(IllegalArgumentException.class, () -> store.getRun(id));
            }
            store.recordRun(run("safe", temp, Instant.now().toString()));
            Path outside = Files.createDirectory(temp.resolve("outside"));
            Files.createSymbolicLink(temp.resolve(".evidence"), outside);
            assertThrows(IllegalArgumentException.class, () -> store.exportRun("safe", temp, "json"));
        }
    }
    @Test void unwritableStorageDegradesWithoutCrashing() throws Exception {
        Path file = Files.writeString(temp.resolve("not-directory"), "只读");
        try (var store = new TraceStore(file.resolve("traces"), text -> text)) {
            assertDoesNotThrow(() -> store.recordRun(run("run", temp, Instant.now().toString())));
            assertTrue(store.listRuns(null, false, null, 20).isEmpty());
        }
        Path readOnly = Files.createDirectory(temp.resolve("readonly"));
        try {
            Files.setPosixFilePermissions(readOnly, PosixFilePermissions.fromString("r-x------"));
            try (var store = new TraceStore(readOnly.resolve("traces"), text -> text)) {
                assertDoesNotThrow(() -> store.recordRun(run("run", temp, Instant.now().toString())));
                assertTrue(store.getRun("run").isEmpty());
            }
        } finally { Files.setPosixFilePermissions(readOnly, PosixFilePermissions.fromString("rwx------")); }
    }
    @Test void retentionDeletesIndexAndBodyAndExportIsRedacted() throws Exception {
        try (var store = new TraceStore(temp.resolve("traces"), text -> text)) {
            store.recordRun(new TraceRun("old", null, null, "REACT", "model", temp.toString(), "目标", "RUNNING",
                    Instant.now().minus(Duration.ofDays(20)).toString(), null, 0, 0, 0, false, 0, 0, ""));
            store.recordSpan(span("old", "span"), payload("old", "span", "正文"));
            // RUNNING 记录不应被自动清理；显式完成后再清理。
            store.awaitFlush(Duration.ofSeconds(2));
            store.recordRun(run("old", temp, Instant.now().minus(Duration.ofDays(20)).toString()));
            store.recordRun(run("new", temp, Instant.now().toString()));
            assertFalse(store.getRun("old").isPresent()); assertFalse(Files.exists(temp.resolve("traces/runs/old.jsonl")));
            store.recordSpan(span("new", "new-span"), payload("new", "new-span", "Bearer abcdefghijklmnop"));
            for (String format : List.of("json", "md")) {
                var exported = store.exportRun("new", temp, format);
                assertEquals(temp.toRealPath().resolve(".evidence/trace-new." + format), exported.path());
                assertEquals(Files.size(exported.path()), exported.bytes()); assertFalse(Files.readString(exported.path()).contains("abcdefghijklmnop"));
            }
            assertThrows(IllegalArgumentException.class, () -> store.exportRun("new", temp, "../txt"));
            assertEquals(1, store.cleanOlderThan(0)); assertTrue(store.listRuns(null, false, null, 20).isEmpty());
            assertFalse(Files.exists(temp.resolve("traces/runs/new.jsonl")));
        }
    }
    @Test void redactsNestedJsonCredentialsAndImagesBeforeTruncation() throws Exception {
        try (var store = new TraceStore(temp.resolve("traces"), text -> text)) {
            store.recordRun(run("nested", temp, Instant.now().toString()));
            String nested = MAPPER.writeValueAsString(Map.of("argumentsJson", MAPPER.writeValueAsString(Map.of("password", "short-secret")),
                    "data", Map.of("api_key", "another-short-secret", "image_url", "data:image/png;base64,YWJjYWJj", "imageBase64", "ZGVmZGVm")));
            store.recordSpan(span("nested", "span"), payload("nested", "span", nested));
            var observation = store.getStepDetail("nested", 1, true).orElseThrow().observations().getFirst();
            assertFalse(observation.rawOutput().contains("short-secret")); assertFalse(observation.rawOutput().contains("YWJj"));
            assertFalse(observation.rawOutput().contains("ZGVm"));
        }
    }
    @Test void contextScopeRestoresOnExceptionAndWorkerReuse() {
        assertNull(TraceContext.current());
        try (var root = TraceContext.withScope("root", "parent", 1)) {
            var snapshot = TraceContext.capture();
            assertThrows(IllegalStateException.class, () -> { try (var inner = TraceContext.withScope("child", "tool", 2)) { throw new IllegalStateException(); } });
            assertEquals(snapshot, TraceContext.current());
        }
        assertNull(TraceContext.current());
    }
    @Test void contextDigestsRedactEmbeddedToolSecretsAndKeepLatestMessagesOver100() throws Exception {
        try (var store = new TraceStore(temp.resolve("traces"), text -> text)) {
            var recorder = new DefaultTraceRecorder(store);
            List<com.xhlcli.model.ChatMessage> longHistory = new ArrayList<>();
            longHistory.add(com.xhlcli.model.ChatMessage.system("系统基线规则"));
            for (int i = 1; i <= 103; i++) longHistory.add(com.xhlcli.model.ChatMessage.user("历史问题-" + i));
            String nestedToolJson = MAPPER.writeValueAsString(Map.of(
                    "data", Map.of("api_key", "leaked-other-key-999", "imageBase64", "AAAA_BASE64_PAYLOAD")));
            longHistory.add(com.xhlcli.model.ChatMessage.tool("c1", nestedToolJson));
            longHistory.add(com.xhlcli.model.ChatMessage.user("最新关键问题-CURRENT"));
            try (var exec = TraceExecution.start(recorder, "long-ctx", "REACT", "model", temp, "长上下文测试")) {
                TraceExecution.stream((m, t, l, c) -> new com.xhlcli.model.ChatResponse("完成", new com.xhlcli.model.TokenUsage(10, 2, true)),
                        longHistory, List.of(), d -> {}, new com.xhlcli.llm.CancellationToken());
                exec.finish(new com.xhlcli.model.RunResult("long-ctx", com.xhlcli.model.RunStatus.COMPLETED, "完成", "", 1, new com.xhlcli.model.TokenUsage(10, 2, true)));
            }
            var step = store.getStepDetail("long-ctx", 1, true).orElseThrow();
            assertEquals(longHistory.size(), step.context().messageCount());
            List<String> digests = step.context().messageDigests();
            assertTrue(digests.getFirst().contains("系统基线规则"));
            assertTrue(digests.stream().anyMatch(d -> d.contains("已省略中间")));
            assertTrue(digests.getLast().contains("最新关键问题-CURRENT"));
            String persisted = Files.readString(temp.resolve("traces/runs/long-ctx.jsonl"));
            assertFalse(persisted.contains("leaked-other-key-999"));
            assertFalse(persisted.contains("AAAA_BASE64_PAYLOAD"));
            var exported = store.exportRun("long-ctx", temp, "json");
            String exportedJson = Files.readString(exported.path());
            assertFalse(exportedJson.contains("leaked-other-key-999"));
            assertFalse(exportedJson.contains("AAAA_BASE64_PAYLOAD"));
        }
    }
}
