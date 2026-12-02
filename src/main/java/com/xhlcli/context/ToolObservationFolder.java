package com.xhlcli.context;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xhlcli.config.SecretRedactor;
import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.ToolCall;
import com.xhlcli.model.ToolDefinition;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/** 只根据本轮请求已有的消息缩短工具观察，保留原有工具调用协议。 */
public final class ToolObservationFolder {
    private static final List<String> METADATA = List.of(
            "status", "summary", "elapsed_ms", "truncated", "original_chars", "continue_hint");
    private static final Set<String> HIGH_NOISE_TOOLS = Set.of(
            "execute_command", "grep_search", "grep_code", "list_files", "list_dir", "find_files",
            "glob_files", "web_search", "fetch_url", "web_fetch", "codebase_search", "search_code");
    private static final Set<String> FILE_MUTATIONS = Set.of("write_file", "apply_patch", "revert_turn");
    private static final Pattern COMMAND_EXIT = Pattern.compile("^命令执行完成 \\(exit code: (-?\\d+)\\)");
    private static final Pattern CREDENTIAL_FIELD = Pattern.compile(
            "(?i)api[_-]?key|authorization|token|password");
    private static final String RETRIEVE_HINT = "如需精确原文请重新调用对应工具或查看溢出文件";

    private final ObjectMapper mapper;
    private final ObjectReader strictReader;
    private final Path overflowDirectory;
    private final UnaryOperator<String> redactor;

    public ToolObservationFolder(ObjectMapper mapper, Path overflowDirectory) {
        this(mapper, overflowDirectory, UnaryOperator.identity());
    }

    public ToolObservationFolder(ObjectMapper mapper, Path overflowDirectory, UnaryOperator<String> redactor) {
        this.mapper = Objects.requireNonNull(mapper);
        this.strictReader = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.overflowDirectory = overflowDirectory;
        this.redactor = Objects.requireNonNull(redactor);
    }

    public static ToolObservationFolder forProject(ObjectMapper mapper, Path projectDir, UnaryOperator<String> redactor) {
        return new ToolObservationFolder(mapper, projectDir.resolve(".xhlcli/cache/tool-overflow"), redactor);
    }

    public Path archiveOverflow(String observationJson) throws IOException {
        JsonNode parsed = readObject(observationJson);
        return writeOverflow(parsed == null ? sanitize(observationJson) : sanitizeJson(parsed).toString());
    }

    public String capSingleObservation(String observationJson, ContextCompactionPolicy policy) {
        int originalChars = observationJson.length();
        if (originalChars <= policy.maxSingleToolChars()) {
            return observationJson;
        }

        JsonNode parsed = readObject(observationJson);
        JsonNode sanitized = parsed == null ? null : sanitizeJson(parsed);
        String safeObservation = sanitized == null ? sanitize(observationJson) : sanitized.toString();
        originalChars = sanitized == null ? originalChars : Math.max(originalChars, sanitized.path("original_chars").asInt());
        ObjectNode replacement = metadata(sanitized);
        replacement.put("truncated", true);
        replacement.put("original_chars", originalChars);
        ObjectNode data = replacement.putObject("data");
        data.put("overflow_truncated", true);
        data.put("original_chars", originalChars);

        String notice = "完整工具输出未缓存，请缩小范围重新调用工具。";
        if (sanitized != null && sanitized.at("/data/overflow_file").isTextual()) {
            data.set("overflow_file", sanitized.at("/data/overflow_file"));
            notice = "如需完整脱敏输出，请查看溢出文件。";
        } else if (overflowDirectory != null) {
            try {
                data.put("overflow_file", writeOverflow(safeObservation).toString());
                notice = "如需完整脱敏输出，请查看溢出文件。";
            } catch (IOException | SecurityException failure) {
                notice = "写入工具溢出文件失败（" + failure.getClass().getSimpleName() + "），请缩小范围重新调用工具。";
                data.put("overflow_error", notice);
            }
        }
        String originalHint = replacement.path("continue_hint").asText("");
        replacement.put("continue_hint", originalHint.isBlank() ? notice : originalHint + "\n" + notice);

        int limit = policy.maxSingleToolChars();
        data.put("preview", "");
        if (replacement.toString().length() > limit) {
            replacement.put("continue_hint", notice);
            fitText(replacement, replacement, "summary", replacement.path("summary").asText(""), limit);
        }
        fitText(replacement, data, "preview", prefix(safeObservation, 800), limit);
        return replacement.toString();
    }

    private Path writeOverflow(String content) throws IOException {
        Path directory = overflowDirectory.toAbsolutePath().normalize();
        Files.createDirectories(directory);
        Path target = directory.resolve("observation-" + UUID.randomUUID() + ".json");
        Path temporary = Files.createTempFile(directory, ".observation-", ".tmp");
        try {
            Files.writeString(temporary, content);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | SecurityException failure) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException | SecurityException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
        return target;
    }

    public record FoldResult(List<ChatMessage> messages, int foldedToolCount) {
        public FoldResult {
            messages = List.copyOf(messages);
        }
    }

    public FoldResult foldToTarget(List<ChatMessage> messages, List<ToolDefinition> tools, TokenBudget budget,
                                   ContextCompactionPolicy policy, int targetTokens) {
        return foldToTarget(messages, tools, budget, policy, targetTokens, true);
    }

    public FoldResult foldToTarget(List<ChatMessage> messages, List<ToolDefinition> tools, TokenBudget budget,
                                   ContextCompactionPolicy policy, int targetTokens, boolean allowEmergency) {
        if (withinTarget(messages, tools, budget, targetTokens)) {
            return new FoldResult(messages, 0);
        }
        var groups = ConversationTurnGrouper.group(messages);
        List<Observation> observations = observations(groups);
        classify(observations);
        observations.sort(Comparator.comparingInt(Observation::tier).thenComparingInt(o -> o.messageIndex));

        List<ChatMessage> folded = new ArrayList<>(messages);
        int protectedFrom = Math.max(0, groups.size() - policy.keepRecentGroups());
        int count = foldEligible(observations, folded, budget, tools, policy, targetTokens, 0, protectedFrom,
                false);
        if (allowEmergency && budget.remainingHardBudget(folded, tools) < 0) {
            // 即使最新消息是用户追问，仍保护它之前最近一次工具调用及全部结果。
            int lastWorkGroup = groups.size() - 1;
            while (lastWorkGroup >= 0 && !groups.get(lastWorkGroup).hasToolCalls()) {
                lastWorkGroup--;
            }
            int emergencyEnd = lastWorkGroup < 0 ? groups.size() - 1 : lastWorkGroup;
            count += foldEligible(observations, folded, budget, tools, policy, targetTokens, protectedFrom,
                    emergencyEnd, true);
        }
        return new FoldResult(folded, count);
    }

    private int foldEligible(List<Observation> observations, List<ChatMessage> messages, TokenBudget budget,
                             List<ToolDefinition> tools, ContextCompactionPolicy policy, int targetTokens,
                             int fromGroup, int toGroup, boolean emergency) {
        int folded = 0;
        for (Observation observation : observations) {
            if (observation.groupIndex < fromGroup || observation.groupIndex >= toGroup) continue;
            ChatMessage original = messages.get(observation.messageIndex);
            if (original.content().length() < policy.minFoldableChars()) continue;
            ChatMessage replacement = fold(original, observation, policy.minFoldableChars());
            if (TokenBudget.estimateTokens(replacement) >= TokenBudget.estimateTokens(original)) continue;
            messages.set(observation.messageIndex, replacement);
            folded++;
            if (emergency ? budget.remainingHardBudget(messages, tools) >= 0
                    : withinTarget(messages, tools, budget, targetTokens)) break;
        }
        return folded;
    }

    private static boolean withinTarget(List<ChatMessage> messages, List<ToolDefinition> tools,
                                        TokenBudget budget, int targetTokens) {
        return budget.estimateCalibratedRequestInputTokens(messages, tools) <= targetTokens
                && budget.remainingHardBudget(messages, tools) >= 0;
    }

    private List<Observation> observations(List<ConversationTurnGrouper.MessageGroup> groups) {
        List<Observation> observations = new ArrayList<>();
        for (int groupIndex = 0; groupIndex < groups.size(); groupIndex++) {
            var group = groups.get(groupIndex);
            var calls = ConversationTurnGrouper.indexToolCalls(group.messages());
            for (int offset = 0; offset < group.messages().size(); offset++) {
                ChatMessage message = group.messages().get(offset);
                if (message.role() != ChatMessage.Role.TOOL) continue;
                ToolCall call = calls.get(message.toolCallId());
                observations.add(new Observation(group.startIndex() + offset, groupIndex,
                        call == null ? "未知工具" : call.name(), readObject(call == null ? "" : call.argumentsJson()),
                        readObject(message.content())));
            }
        }
        return observations;
    }

    private static void classify(List<Observation> observations) {
        Set<String> changedPaths = new HashSet<>();
        Map<String, List<ReadRange>> newerReads = new HashMap<>();
        boolean newerModificationOrDiff = false;
        Boolean latestCommandSucceeded = null;

        for (int i = observations.size() - 1; i >= 0; i--) {
            Observation observation = observations.get(i);
            String tool = observation.tool;
            String path = normalizedPath(observation.path());
            if (tool.equals("read_file") || tool.equals("read_file_outline")) {
                ReadRange range = ReadRange.from(observation.arguments);
                if (!path.isEmpty() && (changedPaths.contains(path)
                        || newerReads.getOrDefault(path, List.of()).stream().anyMatch(read -> read.covers(range)))) {
                    observation.staleReason = "stale_file_read";
                }
                if (!path.isEmpty() && tool.equals("read_file") && observation.success()) {
                    newerReads.computeIfAbsent(path, ignored -> new ArrayList<>()).add(range);
                }
            } else if (tool.equals("execute_command")) {
                if (observation.commandFailed()) {
                    if (Boolean.TRUE.equals(latestCommandSucceeded)) observation.staleReason = "resolved_command_failure";
                    if (latestCommandSucceeded == null) latestCommandSucceeded = false;
                } else if (observation.success() && latestCommandSucceeded == null) {
                    latestCommandSucceeded = true;
                }
            } else if (tool.equals("git_diff") || tool.equals("git_status")) {
                if (newerModificationOrDiff) observation.staleReason = "stale_diff";
                if (tool.equals("git_diff") && observation.success()) newerModificationOrDiff = true;
            } else if (FILE_MUTATIONS.contains(tool) && observation.success()) {
                newerModificationOrDiff = true;
                if (!path.isEmpty()) changedPaths.add(path);
                for (String field : List.of("paths", "restoredFiles", "removedFiles")) {
                    JsonNode paths = observation.data().path(field);
                    if (paths.isArray()) {
                        paths.forEach(value -> {
                            String changed = normalizedPath(value.asText(""));
                            if (!changed.isEmpty()) changedPaths.add(changed);
                        });
                    }
                }
            }
        }
    }

    private ChatMessage fold(ChatMessage original, Observation observation, int minFoldableChars) {
        String reason = observation.reason();
        int originalChars = original.content().length();
        if (observation.body == null) {
            String preview = prefix(sanitize(original.content()), 160);
            return ChatMessage.tool(original.toolCallId(),
                    "[已折叠历史工具输出: tool=%s, reason=%s, original_chars=%d, preview=%s]"
                            .formatted(sanitize(observation.tool), reason, originalChars, preview));
        }
        if (!observation.body.has("data") || observation.data().path("folded").asBoolean(false)) {
            return original;
        }
        ObjectNode replacement = metadata(observation.body);
        ObjectNode data = replacement.putObject("data");
        data.put("folded", true);
        data.put("reason", reason);
        data.put("tool", sanitize(observation.tool));
        String target = observation.path().isEmpty() ? observation.arguments.path("command").asText("") : observation.path();
        data.put("target", prefix(sanitize(target), 160));
        data.put("original_chars", observation.data().path("original_chars").asInt(originalChars));
        data.put("retrieve_hint", RETRIEVE_HINT);
        for (String field : List.of("overflow_truncated", "overflow_file", "overflow_error")) {
            if (observation.data().has(field)) data.set(field, observation.data().get(field));
        }
        ChatMessage dataOnly = ChatMessage.tool(original.toolCallId(), replacement.toString());
        if (TokenBudget.estimateTokens(dataOnly) < TokenBudget.estimateTokens(original)) return dataOnly;
        String summary = observation.body.path("summary").asText("");
        if (summary.length() < minFoldableChars || summary.isBlank()) return original;
        // 此时替换 data 无法节省空间，主要内容在 summary。
        replacement.put("summary", "[已折叠历史工具输出: tool=%s, reason=%s, original_chars=%d] %s"
                .formatted(sanitize(observation.tool), reason, originalChars, prefix(sanitize(summary), 160)));
        return ChatMessage.tool(original.toolCallId(), replacement.toString());
    }

    private ObjectNode metadata(JsonNode body) {
        ObjectNode copy = mapper.createObjectNode();
        if (body != null) {
            for (String field : METADATA) {
                if (body.has(field)) copy.set(field, body.get(field));
            }
        }
        return copy;
    }

    private JsonNode readObject(String text) {
        try {
            JsonNode parsed = strictReader.readTree(text);
            return parsed != null && parsed.isObject() ? parsed : null;
        } catch (JsonProcessingException invalidJson) {
            return null;
        }
    }

    private String sanitize(String text) {
        return SecretRedactor.redact(redactor.apply(text), null);
    }

    private JsonNode sanitizeJson(JsonNode node) {
        if (node.isTextual()) return mapper.getNodeFactory().textNode(sanitize(node.textValue()));
        if (node.isObject()) {
            ObjectNode safe = mapper.createObjectNode();
            node.properties().forEach(field -> safe.set(sanitize(field.getKey()),
                    CREDENTIAL_FIELD.matcher(field.getKey()).matches()
                            ? mapper.getNodeFactory().textNode("***") : sanitizeJson(field.getValue())));
            return safe;
        }
        if (node.isArray()) {
            var safe = mapper.createArrayNode();
            node.forEach(value -> safe.add(sanitizeJson(value)));
            return safe;
        }
        return node;
    }

    private static String normalizedPath(String path) {
        if (path.isBlank()) return "";
        try {
            return Path.of(path).normalize().toString();
        } catch (InvalidPathException failure) {
            return "";
        }
    }

    private static String prefix(String text, int maxChars) {
        if (text.length() <= maxChars) return text;
        int end = maxChars;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return text.substring(0, end);
    }

    private static void fitText(ObjectNode root, ObjectNode owner, String field, String value, int limit) {
        owner.put(field, value);
        if (root.toString().length() <= limit) return;
        int low = 0;
        int high = value.length();
        while (low < high) {
            int middle = low + (high - low + 1) / 2;
            owner.put(field, prefix(value, middle));
            if (root.toString().length() <= limit) low = middle;
            else high = middle - 1;
        }
        owner.put(field, prefix(value, low));
    }

    private record ReadRange(long offset, long endExclusive) {
        static ReadRange from(JsonNode args) {
            if (!args.has("offset") && !args.has("limit")) return new ReadRange(1, Long.MAX_VALUE);
            long start = Math.max(1, args.path("offset").asInt(1));
            int length = Math.min(2000, args.path("limit").asInt(200));
            return new ReadRange(start, start + length);
        }

        boolean covers(ReadRange previous) {
            return offset <= previous.offset && endExclusive >= previous.endExclusive;
        }
    }

    private final class Observation {
        private final int messageIndex;
        private final int groupIndex;
        private final String tool;
        private final JsonNode arguments;
        private final JsonNode body;
        private String staleReason;

        private Observation(int messageIndex, int groupIndex, String tool, JsonNode arguments, JsonNode body) {
            this.messageIndex = messageIndex;
            this.groupIndex = groupIndex;
            this.tool = tool;
            this.arguments = arguments == null ? mapper.missingNode() : arguments;
            this.body = body;
        }

        private String path() {
            return arguments.path("path").asText(data().path("path").asText(""));
        }

        private JsonNode data() {
            return body == null ? mapper.missingNode() : body.path("data");
        }

        private boolean success() {
            return body != null && body.path("status").asText().equalsIgnoreCase("success");
        }

        private boolean commandFailed() {
            if (body == null) return false;
            String status = body.path("status").asText("");
            if (status.equalsIgnoreCase("error") || status.equalsIgnoreCase("failed")) return true;
            for (String field : List.of("exit_code", "exitCode")) {
                if (data().path(field).asInt(body.path(field).asInt(0)) != 0) return true;
            }
            var exit = COMMAND_EXIT.matcher(body.path("summary").asText(""));
            return exit.find() && !exit.group(1).equals("0");
        }

        private int tier() {
            if (staleReason != null) return 1;
            return HIGH_NOISE_TOOLS.contains(tool) || tool.startsWith("mcp__") ? 2 : 3;
        }

        private String reason() {
            if (staleReason != null) return staleReason;
            return tier() == 2 ? "high_noise" : "older_tool";
        }
    }
}
