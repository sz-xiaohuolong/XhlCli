package com.xhlcli.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xhlcli.context.ToolObservationFolder;
import com.xhlcli.model.ToolResult;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;

/** 工具观察超出字符预算时，先归档原文，再生成有效的 JSON 节选。 */
public final class ToolResultBudget {
    public static final int DEFAULT_MAX_CHARS = 8_000;
    private static final String CONTINUE_HINT = "Retry with a narrower request to read more of this result.";
    private static final String COMPACT_CONTINUE_HINT = "Use a narrower request.";
    private static final String COMPACT_SUMMARY = "Result truncated.";

    @FunctionalInterface
    public interface OverflowArchiver {
        Path archive(String observationJson) throws IOException;
    }

    private final int maxChars;
    private final ObjectMapper mapper;
    private final OverflowArchiver archiver;

    public ToolResultBudget(int maxChars, ObjectMapper mapper) {
        this(maxChars, mapper, null);
    }

    public ToolResultBudget(int maxChars, ObjectMapper mapper, OverflowArchiver archiver) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }
        this.maxChars = maxChars;
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.archiver = archiver;
    }

    public static ToolResultBudget forProject(ObjectMapper mapper, Path projectDirectory, UnaryOperator<String> redactor) {
        return new ToolResultBudget(DEFAULT_MAX_CHARS, mapper,
                ToolObservationFolder.forProject(mapper, projectDirectory, redactor)::archiveOverflow);
    }

    public ToolResult apply(ToolResult result) {
        Objects.requireNonNull(result, "result");
        var data = result.data();
        String source = serialize(data);
        // 保留原有 data 计数口径；当主要内容位于 summary 时同时记录可追溯的正文大小。
        int originalChars = Math.max(result.originalChars(), source.length());
        ToolResult withSize = new ToolResult(
                result.callId(), result.toolName(), result.status(), result.summary(), data, result.elapsedMillis(),
                result.truncated(), originalChars, result.continueHint());
        String observation = withSize.observationJson(mapper);
        if (observation.length() <= maxChars) return withSize;

        ObjectNode excerpt = mapper.createObjectNode();
        String notice = "";
        if (data.path("overflow_file").isTextual()) {
            excerpt.set("overflow_file", data.path("overflow_file"));
            notice = "可查看溢出文件。";
        } else if (archiver != null) {
            try {
                excerpt.put("overflow_file", archiver.archive(observation).toString());
                notice = "可查看完整脱敏工具输出的溢出文件。";
            } catch (IOException | SecurityException failure) {
                notice = "写入工具溢出文件失败（" + failure.getClass().getSimpleName() + "）。";
            }
        }

        String summary = result.summary();
        String content = data.isEmpty() && data.isContainerNode() ? "" : source;
        int originalSize = Math.max(originalChars, summary.length());
        String hint = notice + (result.continueHint().isBlank() ? "" : result.continueHint() + " ") + CONTINUE_HINT;
        if (!fits(truncated(result, originalSize, excerpt, "", "", hint))) {
            hint = notice + COMPACT_CONTINUE_HINT;
        }
        String finalHint = hint;
        ToolResult withSummary = truncated(result, originalSize, excerpt, summary, "", finalHint);
        if (!fits(withSummary)) {
            if (!content.isEmpty() && fits(truncated(result, originalSize, excerpt, COMPACT_SUMMARY, "", finalHint))) {
                return largestPrefix(content, size ->
                        truncated(result, originalSize, excerpt, COMPACT_SUMMARY, prefix(content, size), finalHint));
            }
            return largestPrefix(summary, size ->
                    truncated(result, originalSize, excerpt, prefix(summary, size), "", finalHint));
        }
        return largestPrefix(content, size ->
                truncated(result, originalSize, excerpt, summary, prefix(content, size), finalHint));
    }

    private ToolResult largestPrefix(String content, IntFunction<ToolResult> candidate) {
        int low = 0;
        int high = content.length();
        while (low < high) {
            int middle = low + (high - low + 1) / 2;
            if (fits(candidate.apply(middle))) low = middle;
            else high = middle - 1;
        }
        return candidate.apply(low);
    }

    private boolean fits(ToolResult result) {
        return result.observationJson(mapper).length() <= maxChars;
    }

    private ToolResult truncated(ToolResult result, int originalChars, ObjectNode metadata, String summary,
                                 String preview, String hint) {
        ObjectNode data = metadata.deepCopy();
        data.put("preview", preview);
        return new ToolResult(result.callId(), result.toolName(), result.status(), summary, data,
                result.elapsedMillis(), true, originalChars, hint);
    }

    private static String prefix(String content, int size) {
        int end = size;
        if (end > 0 && end < content.length() && Character.isHighSurrogate(content.charAt(end - 1))) end--;
        return content.substring(0, end);
    }

    private String serialize(com.fasterxml.jackson.databind.JsonNode data) {
        try {
            return mapper.writeValueAsString(data);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("无法序列化工具输出", failure);
        }
    }
}
