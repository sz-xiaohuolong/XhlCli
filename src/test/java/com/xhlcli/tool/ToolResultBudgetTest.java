package com.xhlcli.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.model.ToolResult;
import com.xhlcli.model.ToolResultStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ToolResultBudgetTest {
    @TempDir Path project;
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void archivesCompleteRedactedSummaryBeforeTruncatingAndKeepsItsPrefix() throws Exception {
        String summary = "读取结果\nBearer synthetic-token " + "数据".repeat(5000) + "全文末尾 synthetic-key";
        var budget = ToolResultBudget.forProject(mapper, project, text -> text.replace("synthetic-key", "***"));
        var result = budget.apply(new ToolResult("read", "read_file", ToolResultStatus.SUCCESS, summary,
                mapper.createObjectNode(), 12, false, 0, "用行号继续读取"));
        Path archive = Path.of(result.data().path("overflow_file").asText());

        assertTrue(result.truncated());
        assertTrue(result.summary().startsWith("读取结果"));
        assertFalse(result.summary().contains("全文末尾"));
        assertTrue(result.observationJson(mapper).length() <= ToolResultBudget.DEFAULT_MAX_CHARS);
        assertTrue(result.continueHint().contains("溢出文件"));
        assertTrue(result.continueHint().contains("用行号继续读取"));
        assertEquals(project.resolve(".xhlcli/cache/tool-overflow"), archive.getParent());
        try (var files = Files.list(archive.getParent())) {
            assertEquals(java.util.List.of(archive), files.toList());
        }
        var stored = mapper.readTree(Files.readString(archive));
        assertTrue(stored.path("summary").asText().endsWith("全文末尾 ***"));
        assertTrue(stored.path("summary").asText().contains("Bearer ***"));
        assertFalse(stored.toString().contains("synthetic-token"));
        assertFalse(stored.toString().contains("synthetic-key"));
        assertEquals(12, stored.path("elapsed_ms").asInt());
        assertFalse(stored.path("truncated").asBoolean());
    }

    @Test
    void failureToWriteArchiveKeepsResultAndReportsFailureWithoutLeakingException() {
        var budget = new ToolResultBudget(500, mapper, original -> {
            throw new java.io.IOException("synthetic-key");
        });
        var result = budget.apply(new ToolResult("command", "execute_command", ToolResultStatus.SUCCESS,
                "执行日志".repeat(200), mapper.createObjectNode(), 1, false, 0, ""));
        assertTrue(result.truncated());
        assertTrue(result.summary().startsWith("执行日志"));
        assertTrue(result.continueHint().contains("写入工具溢出文件失败"));
        assertFalse(result.continueHint().contains("synthetic-key"));
        assertFalse(result.data().has("overflow_file"));
        assertTrue(result.observationJson(mapper).length() <= 500);
    }

    @Test
    void archivesOnlyWhenAboveThresholdAndKeepsTheLegacyConstructorUsable() {
        var calls = new AtomicInteger();
        var budget = new ToolResultBudget(450, mapper, text -> {
            calls.incrementAndGet();
            return project.resolve("unused.json");
        });
        var small = new ToolResult("id", "echo_text", ToolResultStatus.SUCCESS, "完整文本",
                mapper.createObjectNode(), 0, false, 0, "");
        assertFalse(budget.apply(small).truncated());
        assertEquals(0, calls.get());

        String text = "开头".repeat(500);
        var longSummary = new ToolResult("id", "read_file", ToolResultStatus.SUCCESS, text,
                mapper.createObjectNode(), 0, false, 0, "");
        var bounded = new ToolResultBudget(450, mapper).apply(longSummary);
        assertTrue(bounded.truncated());
        assertFalse(bounded.summary().isEmpty());
        assertTrue(text.startsWith(bounded.summary()));
        assertTrue(bounded.observationJson(mapper).length() <= 450);
        assertFalse(bounded.data().has("overflow_file"));
    }
}
