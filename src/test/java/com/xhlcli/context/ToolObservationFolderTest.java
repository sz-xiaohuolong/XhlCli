package com.xhlcli.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.ToolCall;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ToolObservationFolderTest {
    private static final String LARGE_DATA = "详情".repeat(650);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void protectsRecentGroupsAndEmergencyStopsAsSoonAsHardBudgetFits() {
        var history = new ArrayList<ChatMessage>();
        add(history, "a", "execute_command", "{}", "success", LARGE_DATA);
        add(history, "b", "grep_code", "{}", "success", LARGE_DATA);
        add(history, "c", "read_file", "{}", "success", LARGE_DATA);
        history.add(ChatMessage.user("仍在处理的请求"));
        var policy = new ContextCompactionPolicy(.8, .5, 5, 600, 24000);
        var folder = new ToolObservationFolder(mapper, null);
        var softBudget = new TokenBudget(2200, 0, 0, 0);
        assertEquals(history, folder.foldToTarget(history, List.of(), softBudget, policy, 600).messages());

        var hardBudget = new TokenBudget(1300, 0, 0, 0);
        var emergency = folder.foldToTarget(history, List.of(), hardBudget, policy, 650);
        assertEquals(1, emergency.foldedToolCount());
        assertTrue(hardBudget.remainingInputTokens(emergency.messages(), List.of()) >= 0);
        assertSame(history.get(3), emergency.messages().get(3));
        assertSame(history.get(5), emergency.messages().get(5));
        assertSame(history.getLast(), emergency.messages().getLast());
    }

    @Test
    void foldsOnlyStaleReadResolvedFailureAndOldDiffBeforeActiveTools() throws Exception {
        var history = new ArrayList<ChatMessage>();
        add(history, "active", "read_file", "{\"path\":\"active.txt\"}", "success", LARGE_DATA);
        add(history, "noise", "mcp__lookup", "{}", "success", LARGE_DATA);
        add(history, "read", "read_file", "{\"path\":\"./a.txt\"}", "success", LARGE_DATA);
        add(history, "diff", "git_diff", "{}", "success", LARGE_DATA);
        add(history, "failed", "execute_command", "{\"command\":\"mvn test\"}", "error", LARGE_DATA);
        add(history, "patch", "apply_patch", "{\"path\":\"a.txt\"}", "success", "完成修改");
        add(history, "pass", "execute_command", "{\"command\":\"mvn test\"}", "success", "通过");
        history.add(ChatMessage.user("继续"));
        var policy = new ContextCompactionPolicy(.8, .5, 3, 600, 24000);
        var budget = new TokenBudget(3800, 0, 0, 0);
        var result = new ToolObservationFolder(mapper, null).foldToTarget(history, List.of(), budget, policy, 1750);

        assertEquals(3, result.foldedToolCount());
        assertTrue(budget.estimateCalibratedRequestInputTokens(result.messages(), List.of()) <= 1750);
        assertEquals("stale_file_read", data(result.messages().get(5)).path("reason").asText());
        assertEquals("a.txt", data(result.messages().get(5)).path("target").asText().replace("./", ""));
        assertEquals("stale_diff", data(result.messages().get(7)).path("reason").asText());
        assertEquals("resolved_command_failure", data(result.messages().get(9)).path("reason").asText());
        assertEquals("error", mapper.readTree(result.messages().get(9).content()).path("status").asText());
        assertEquals("保留摘要", mapper.readTree(result.messages().get(9).content()).path("summary").asText());
        for (int i : List.of(1, 3, 11, 13)) assertSame(history.get(i), result.messages().get(i));
    }

    @Test
    void newerReadMustCoverTheSameRangeAndFailedWritesDoNotInvalidateReads() throws Exception {
        var history = new ArrayList<ChatMessage>();
        add(history, "other", "read_file", "{\"path\":\"a\",\"offset\":1,\"limit\":20}", "success", LARGE_DATA);
        add(history, "stale", "read_file", "{\"path\":\"a\",\"offset\":25,\"limit\":10}", "success", LARGE_DATA);
        add(history, "write", "write_file", "{\"path\":\"a\"}", "error", "未写入");
        add(history, "new", "read_file", "{\"path\":\"a\",\"offset\":25,\"limit\":10}", "success", "新内容");
        var policy = new ContextCompactionPolicy(.8, .5, 2, 600, 24000);
        var result = new ToolObservationFolder(mapper, null).foldToTarget(
                history, List.of(), new TokenBudget(1800, 0, 0, 0), policy, 900);
        assertEquals(1, result.foldedToolCount());
        assertSame(history.get(1), result.messages().get(1));
        assertEquals("stale_file_read", data(result.messages().get(3)).path("reason").asText());
    }

    @Test
    void successfulWriteAndRevertOnlyInvalidateMatchingPaths() throws Exception {
        for (String mutation : List.of("write_file", "revert_turn")) {
            var history = new ArrayList<ChatMessage>();
            add(history, "other", "read_file", "{\"path\":\"b\"}", "success", LARGE_DATA);
            add(history, "read", "read_file_outline", "{\"path\":\"a\"}", "success", LARGE_DATA);
            add(history, "mutation", mutation, "{\"path\":\"a\"}", "success", "已修改");
            var result = new ToolObservationFolder(mapper, null).foldToTarget(
                    history, List.of(), new TokenBudget(2000, 0, 0, 0),
                    new ContextCompactionPolicy(.8, .5, 1, 600, 24000), 900);
            assertEquals(1, result.foldedToolCount());
            assertSame(history.get(1), result.messages().get(1));
            assertEquals("stale_file_read", data(result.messages().get(3)).path("reason").asText());
        }
    }

    @Test
    void commandExitCodeAndNewUnresolvedFailureAffectPriority() throws Exception {
        var history = new ArrayList<ChatMessage>();
        add(history, "noise", "grep_code", "{}", "success", LARGE_DATA);
        add(history, "failed", "execute_command", "{\"command\":\"mvn test\"}", "success", LARGE_DATA);
        var failed = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(history.get(3).content());
        failed.put("summary", "命令执行完成 (exit code: 1)\n旧失败");
        history.set(3, ChatMessage.tool("failed", failed.toString()));
        add(history, "pass", "execute_command", "{\"command\":\"mvn test\"}", "success", "通过");
        var policy = new ContextCompactionPolicy(.8, .5, 1, 600, 24000);
        var folder = new ToolObservationFolder(mapper, null);
        var budget = new TokenBudget(2000, 0, 0, 0);
        var resolved = folder.foldToTarget(history, List.of(), budget, policy, 900);
        assertEquals("resolved_command_failure", data(resolved.messages().get(3)).path("reason").asText());

        add(history, "new", "execute_command", "{\"command\":\"其他检查\"}", "failed", "新失败");
        var unresolved = folder.foldToTarget(history, List.of(), budget, policy, 900);
        assertEquals(1, unresolved.foldedToolCount());
        assertEquals("high_noise", data(unresolved.messages().get(1)).path("reason").asText());
        assertSame(history.get(3), unresolved.messages().get(3));
    }

    @Test
    void foldsStrictPlainTextAndNeverReplacesShortOrLargerObservations() {
        var history = new ArrayList<ChatMessage>();
        add(history, "short", "grep_code", "{}", "success", "短输出");
        add(history, "plain", "execute_command", "{}", "success", "");
        history.set(3, ChatMessage.tool("plain", "{\"data\":{}} Bearer synthetic-secret " + LARGE_DATA));
        history.add(ChatMessage.assistant("保留"));
        var folder = new ToolObservationFolder(mapper, null);
        var result = folder.foldToTarget(history, List.of(), new TokenBudget(1500, 0, 0, 0),
                new ContextCompactionPolicy(.8, .5, 1, 0, 24000), 200);
        assertEquals(1, result.foldedToolCount());
        assertSame(history.get(1), result.messages().get(1));
        assertTrue(result.messages().get(3).content().startsWith("[已折叠历史工具输出:"));
        assertFalse(result.messages().get(3).content().contains("synthetic-secret"));
    }

    @Test
    void foldsSummaryHeavyReadAndCommandOutputsWhenDataIsEmpty() throws Exception {
        List<ChatMessage> history = new ArrayList<>();
        for (String tool : List.of("read_file", "execute_command")) {
            history.add(ChatMessage.assistant("", List.of(new ToolCall(tool, tool, "{}"))));
            var body = mapper.createObjectNode().put("status", "success").put("summary", "输出首行 " + LARGE_DATA)
                    .put("elapsed_ms", 12).put("truncated", false).put("continue_hint", "继续检查");
            body.putObject("data");
            history.add(ChatMessage.tool(tool, body.toString()));
        }
        history.add(ChatMessage.user("最近提问"));
        var result = new ToolObservationFolder(mapper, null).foldToTarget(history, List.of(),
                new TokenBudget(1600, 0, 0, 0), new ContextCompactionPolicy(.8, .5, 1, 600, 24000), 435);
        assertEquals(2, result.foldedToolCount());
        for (int i : List.of(1, 3)) {
            var folded = mapper.readTree(result.messages().get(i).content());
            assertTrue(folded.at("/data/folded").asBoolean());
            assertTrue(folded.path("summary").asText().contains("输出首行"));
            assertEquals("success", folded.path("status").asText());
            assertEquals("继续检查", folded.path("continue_hint").asText());
            assertEquals(history.get(i).toolCallId(), result.messages().get(i).toolCallId());
            assertTrue(TokenBudget.estimateTokens(result.messages().get(i)) < TokenBudget.estimateTokens(history.get(i)));
        }
    }

    @Test
    void usesEmergencyFoldingWhenOnlyTheCalibratedBudgetIsExceeded() {
        var history = new ArrayList<ChatMessage>();
        add(history, "a", "execute_command", "{}", "success", LARGE_DATA);
        add(history, "b", "read_file", "{}", "success", LARGE_DATA);
        history.add(ChatMessage.user("继续"));
        var budget = new TokenBudget(1400, 0, 0, 0);
        budget.restoreCalibration(1.8);
        assertTrue(budget.remainingInputTokens(history, List.of()) > 0);
        assertTrue(budget.remainingCalibratedInputTokens(history, List.of()) < 0);
        var result = new ToolObservationFolder(mapper, null).foldToTarget(history, List.of(), budget,
                ContextCompactionPolicy.defaults(), 600);
        assertEquals(1, result.foldedToolCount());
        assertSame(history.get(3), result.messages().get(3));
        assertTrue(budget.remainingHardBudget(result.messages(), List.of()) >= 0);
    }

    @Test
    void capsObservationRedactsNestedCredentialsAndWritesCompleteFile(@TempDir Path dir) throws Exception {
        var values = mapper.createObjectNode().put("api_key", "fake\"escaped-secret").put("end", "完整输出标记");
        var raw = mapper.createObjectNode().put("status", "success").put("summary", "Bearer synthetic-token custom-secret")
                .put("elapsed_ms", 2).put("continue_hint", "继续读取");
        raw.putObject("data").put("body", LARGE_DATA).set("metadata", values);
        var policy = new ContextCompactionPolicy(.8, .5, 1, 600, 1024);
        var folder = new ToolObservationFolder(mapper, dir, value -> value.replace("custom-secret", "***"));
        String capped = folder.capSingleObservation(raw.toString(), policy);
        var tree = mapper.readTree(capped);
        assertTrue(capped.length() <= 1024);
        assertTrue(tree.path("truncated").asBoolean());
        assertEquals(raw.toString().length(), tree.path("original_chars").asInt());
        assertEquals(2, tree.path("elapsed_ms").asInt());
        assertTrue(tree.path("continue_hint").asText().contains("继续读取"));
        Path file = Path.of(tree.path("data").path("overflow_file").asText());
        assertEquals(dir, file.getParent());
        assertEquals(List.of(file), files(dir));
        String stored = Files.readString(file);
        for (String secret : List.of("escaped-secret", "synthetic-token", "custom-secret")) {
            assertFalse(stored.contains(secret));
            assertFalse(capped.contains(secret));
        }
        assertEquals("完整输出标记", mapper.readTree(stored).at("/data/metadata/end").asText());

        var history = List.of(ChatMessage.assistant("", List.of(new ToolCall("overflow", "read_file", "{}"))),
                ChatMessage.tool("overflow", capped), ChatMessage.user("继续"));
        var folded = folder.foldToTarget(history, List.of(),
                new TokenBudget(2000, 0, 0, 0), policy, 300);
        assertEquals(1, folded.foldedToolCount());
        assertEquals(file.toString(), data(folded.messages().get(1)).path("overflow_file").asText());
    }

    @Test
    void handlesUnwritableDirectoryAndLeavesSmallObservationsUntouched(@TempDir Path dir) throws Exception {
        Path notDirectory = Files.writeString(dir.resolve("占用"), "原内容");
        var folder = new ToolObservationFolder(mapper, notDirectory.resolve("cache"));
        var policy = new ContextCompactionPolicy(.8, .5, 1, 600, 1024);
        String small = "{\"data\":\"短输出\"}";
        assertSame(small, folder.capSingleObservation(small, policy));
        var raw = mapper.createObjectNode().put("summary", "摘要".repeat(800)).put("data", LARGE_DATA);
        String capped = assertDoesNotThrow(() -> folder.capSingleObservation(raw.toString(), policy));
        var tree = mapper.readTree(capped);
        assertTrue(capped.length() <= 1024);
        assertTrue(tree.path("truncated").asBoolean());
        assertFalse(tree.path("data").has("overflow_file"));
        assertTrue(tree.path("continue_hint").asText().contains("写入工具溢出文件失败"));
        assertEquals("原内容", Files.readString(notDirectory));
    }

    private JsonNode data(ChatMessage message) throws Exception {
        return mapper.readTree(message.content()).path("data");
    }

    private List<Path> files(Path dir) throws Exception {
        try (var paths = Files.list(dir)) {
            return paths.toList();
        }
    }

    private void add(List<ChatMessage> history, String id, String tool, String arguments, String status, String data) {
        var body = mapper.createObjectNode().put("status", status).put("summary", "保留摘要")
                .put("elapsed_ms", 1).put("truncated", false).put("original_chars", data.length()).put("continue_hint", "");
        body.putObject("data").put("text", data);
        Collections.addAll(history, ChatMessage.assistant("", List.of(new ToolCall(id, tool, arguments))),
                ChatMessage.tool(id, body.toString()));
    }
}
