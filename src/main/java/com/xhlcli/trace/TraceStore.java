package com.xhlcli.trace;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import com.xhlcli.prompt.PromptExporter;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;

/** 单写线程维护索引与正文；故障只影响轨迹，不阻断任务。 */
public final class TraceStore implements AutoCloseable {
    static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration FLUSH_TIMEOUT = Duration.ofSeconds(5);
    private final Path root;
    private final UnaryOperator<String> redactor;
    private final ThreadPoolExecutor writer;
    private final Object databaseLock = new Object();
    private final AtomicLong warningAt = new AtomicLong();
    private final Map<String, Long> lines = new HashMap<>();
    private Connection connection;
    private volatile boolean closed;

    public TraceStore(Path traceDir, UnaryOperator<String> redactor) {
        this.root = traceDir.toAbsolutePath().normalize();
        this.redactor = Objects.requireNonNull(redactor);
        writer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2048), task -> {
            Thread thread = new Thread(task, "xhlcli-trace-writer"); thread.setDaemon(true); return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
        submit(() -> {
            Files.createDirectories(root.resolve("runs"));
            if (Files.isSymbolicLink(root.resolve("runs")) || Files.isSymbolicLink(root.resolve("index.db")))
                throw new java.io.IOException("轨迹路径不能是符号链接");
            connection = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("index.db"));
            try (Statement s = connection.createStatement()) {
                s.execute("PRAGMA busy_timeout=5000"); s.execute("PRAGMA journal_mode=WAL");
                s.execute("CREATE TABLE IF NOT EXISTS trace_runs (run_id TEXT PRIMARY KEY, workspace TEXT, session_id TEXT, turn_id TEXT, started_at TEXT, status TEXT, mode TEXT, json TEXT NOT NULL)");
                s.execute("CREATE TABLE IF NOT EXISTS trace_spans (span_id TEXT PRIMARY KEY, run_id TEXT, sequence INTEGER, json TEXT NOT NULL)");
                s.execute("CREATE INDEX IF NOT EXISTS idx_trace_runs_workspace_time ON trace_runs(workspace, started_at DESC)");
                s.execute("CREATE INDEX IF NOT EXISTS idx_trace_runs_session_turn ON trace_runs(session_id, turn_id)");
                s.execute("CREATE INDEX IF NOT EXISTS idx_trace_spans_run_seq ON trace_spans(run_id, sequence ASC)");
            }
            cleanup(14, 200);
        });
    }
    public static Path defaultDir() {
        String value = System.getProperty("xhlcli.trace.dir");
        if (value == null || value.isBlank()) value = System.getenv("XHLCLI_TRACE_DIR");
        return value == null || value.isBlank() ? Path.of(System.getProperty("user.home"), ".xhlcli", "traces") : Path.of(value);
    }
    public static void validateRunId(String id) {
        if (id == null || !id.matches("^[A-Za-z0-9._-]{1,128}$")) throw new IllegalArgumentException("无效的轨迹 runId");
    }
    public String redact(String value) {
        return redactStructured(value, redactor);
    }
    public static String redactStructured(String value, UnaryOperator<String> redactor) {
        if (value == null) return null;
        String input = redactor == null ? value : redactor.apply(value);
        if (input != null && (input.stripLeading().startsWith("{") || input.stripLeading().startsWith("["))) {
            try { input = MAPPER.writeValueAsString(redactEmbedded(MAPPER.readTree(input), 0, redactor)); }
            catch (com.fasterxml.jackson.core.JsonProcessingException malformed) { /* 普通文本按正则脱敏。 */ }
        }
        String text = PromptExporter.redactSensitive(input, null);
        text = text.replaceAll("(?i)data:image/[^;\\s]+;base64,[A-Za-z0-9+/=_-]+", "[image]");
        text = text.replaceAll("(?i)(\\\"(?:base64|b64_json|image_?base64)\\\"\\s*:\\s*\\\")[^\\\"]*(\\\")", "$1[image]$2");
        text = text.replaceAll("(?i)(\\\\\\\"(?:base64|b64_json|image_?base64)\\\\\\\"\\s*:\\s*\\\\\\\")[^\\\\\"]*(\\\\\\\")", "$1[image]$2");
        text = text.replaceAll("(?i)(\\\\\\\"(?:api[-_]?key|apikey|authorization|token|password|secret|key)\\\\\\\"\\s*:\\s*\\\\\\\")[^\\\\\"]*(\\\\\\\")", "$1[REDACTED]$2");
        return com.xhlcli.policy.AuditLog.sanitize(text);
    }
    private static JsonNode redactEmbedded(JsonNode node, int depth, UnaryOperator<String> redactor) {
        if (depth > 32) return TextNode.valueOf("[内容层级过深，已省略]");
        if (node.isObject()) {
            ObjectNode result = MAPPER.createObjectNode();
            node.properties().forEach(e -> {
                String key = e.getKey().toLowerCase(Locale.ROOT);
                if (Set.of("api_key", "api-key", "apikey", "authorization", "token", "password", "secret", "key").contains(key))
                    result.put(e.getKey(), "[REDACTED]");
                else if (Set.of("base64", "b64_json", "image_url", "image_data", "imagebase64", "image_base64").contains(key)) result.put(e.getKey(), "[image]");
                else result.set(e.getKey(), redactEmbedded(e.getValue(), depth + 1, redactor));
            }); return result;
        }
        if (node.isArray()) { ArrayNode result = MAPPER.createArrayNode(); node.forEach(child -> result.add(redactEmbedded(child, depth + 1, redactor))); return result; }
        if (node.isTextual()) {
            String text = node.asText();
            if (text.stripLeading().startsWith("{") || text.stripLeading().startsWith("[")) {
                try { return TextNode.valueOf(MAPPER.writeValueAsString(redactEmbedded(MAPPER.readTree(text), depth + 1, redactor))); }
                catch (com.fasterxml.jackson.core.JsonProcessingException malformed) { /* 普通文本在外层统一脱敏。 */ }
            }
            String applied = redactor == null ? text : redactor.apply(text);
            return TextNode.valueOf(PromptExporter.redactSensitive(applied, null)
                    .replaceAll("(?i)data:image/[^;\\s]+;base64,[A-Za-z0-9+/=_-]+", "[image]"));
        }
        return node;
    }
    private static String cap(String value) {
        if (value == null) return null;
        byte[] bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (bytes.length <= 65536) return value;
        int end = 65536;
        while (end > 0 && (bytes[end] & 0xc0) == 0x80) end--;
        return new String(bytes, 0, end, java.nio.charset.StandardCharsets.UTF_8);
    }
    JsonNode sanitize(JsonNode value, boolean bounded) {
        if (value.isTextual()) { String text = redact(value.asText()); return TextNode.valueOf(bounded ? cap(text) : text); }
        if (value.isObject()) {
            ObjectNode result = MAPPER.createObjectNode();
            value.properties().forEach(e -> result.set(e.getKey(), sanitize(e.getValue(), bounded)));
            return result;
        }
        if (value.isArray()) { ArrayNode array = MAPPER.createArrayNode(); value.forEach(v -> array.add(sanitize(v, bounded))); return array; }
        return value;
    }
    public static String workspaceKey(String directory) {
        if (directory == null) return null;
        try { return Path.of(directory).toRealPath().toString(); }
        catch (java.io.IOException | java.nio.file.InvalidPathException unavailable) {
            try { return Path.of(directory).toAbsolutePath().normalize().toString(); }
            catch (java.nio.file.InvalidPathException invalid) { return directory; }
        }
    }
    public void recordRun(TraceRun run) {
        validateRunId(run.runId());
        submit(() -> {
            if (connection == null) return;
            ObjectNode metadata = MAPPER.valueToTree(run);
            metadata.put("workspace", workspaceKey(run.workspace()));
            TraceRun safe = MAPPER.treeToValue(sanitize(metadata, true), TraceRun.class);
            try (PreparedStatement s = connection.prepareStatement("INSERT OR REPLACE INTO trace_runs VALUES (?,?,?,?,?,?,?,?)")) {
                s.setString(1, safe.runId()); s.setString(2, safe.workspace()); s.setString(3, safe.sessionId());
                s.setString(4, safe.turnId()); s.setString(5, safe.startedAt()); s.setString(6, safe.status());
                s.setString(7, safe.mode()); s.setString(8, MAPPER.writeValueAsString(safe)); s.executeUpdate();
            }
            if (!"RUNNING".equals(run.status())) cleanup(14, 200);
        }, true);
    }
    public void recordSpan(TraceSpan span, TracePayload payload) {
        validateRunId(span.runId());
        submit(() -> {
            if (connection == null) return;
            long line = 0;
            if (payload != null) {
                Path file = payloadFile(span.runId());
                ObjectNode safe = (ObjectNode) sanitize(MAPPER.valueToTree(payload), true);
                JsonNode original = MAPPER.valueToTree(payload);
                boolean truncated = payload.truncated() || !sanitize(original, false).equals(safe);
                safe.put("truncated", truncated);
                if (truncated) safe.put("originalChars", Math.max(payload.originalChars(), maxTextLength(original)));
                safe.put("spanId", span.spanId()); safe.put("runId", span.runId());
                long previous = lines.containsKey(span.runId()) ? lines.get(span.runId()) : countLines(file);
                if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                    try { Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))); }
                    catch (UnsupportedOperationException unsupported) { Files.createFile(file); }
                }
                try { Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------")); }
                catch (UnsupportedOperationException unsupported) { /* 非 POSIX 文件系统。 */ }
                Files.writeString(file, MAPPER.writeValueAsString(safe) + "\n", StandardOpenOption.APPEND, LinkOption.NOFOLLOW_LINKS);
                line = previous + 1; lines.put(span.runId(), line);
            }
            TraceSpan safe = MAPPER.treeToValue(sanitize(MAPPER.valueToTree(span), true), TraceSpan.class);
            safe = new TraceSpan(safe.spanId(), safe.runId(), safe.parentSpanId(), safe.sequence(), safe.iteration(), safe.kind(),
                    safe.name(), safe.status(), safe.startedAt(), safe.durationMs(), safe.ttftMs(), safe.inputTokens(), safe.outputTokens(),
                    safe.tokensKnown(), safe.summary(), line);
            try (PreparedStatement s = connection.prepareStatement("INSERT OR REPLACE INTO trace_spans VALUES (?,?,?,?)")) {
                s.setString(1, safe.spanId()); s.setString(2, safe.runId()); s.setLong(3, safe.sequence());
                s.setString(4, MAPPER.writeValueAsString(safe)); s.executeUpdate();
            }
        });
    }
    private int maxTextLength(JsonNode node) {
        if (node.isTextual()) return node.asText().length();
        int max = 0; for (JsonNode child : node) max = Math.max(max, maxTextLength(child)); return max;
    }
    private long countLines(Path file) throws java.io.IOException {
        if (!Files.exists(file)) return 0;
        try (var stream = Files.lines(file)) { return stream.count(); }
    }
    private Path payloadFile(String id) throws java.io.IOException {
        validateRunId(id);
        Path file = root.resolve("runs").resolve(id + ".jsonl");
        if (Files.isSymbolicLink(root.resolve("runs")) || Files.isSymbolicLink(file)) throw new java.io.IOException("轨迹正文不能是符号链接");
        return file;
    }
    @FunctionalInterface private interface Operation { void run() throws Exception; }
    private final class WriteTask implements Runnable {
        private final Operation operation;
        private final boolean critical;
        WriteTask(Operation operation, boolean critical) { this.operation = operation; this.critical = critical; }
        @Override public void run() {
            synchronized (databaseLock) { try { operation.run(); } catch (Exception failure) { warn(); } }
        }
    }
    private void submit(Operation task) { submit(task, false); }
    private synchronized void submit(Operation task, boolean critical) {
        if (closed) return;
        var pending = new WriteTask(task, critical);
        try { writer.execute(pending); }
        catch (RejectedExecutionException full) {
            // 队列拥塞时优先保留运行终态，正文丢失会由告警明确提示。
            if (critical) for (Runnable queued : writer.getQueue()) {
                if (queued instanceof WriteTask write && !write.critical && writer.getQueue().remove(queued)) {
                    try { writer.execute(pending); } catch (RejectedExecutionException stillFull) { warn(); }
                    warn(); return;
                }
            }
            warn();
        }
    }
    private void warn() {
        long now = System.nanoTime(), previous = warningAt.get();
        if ((previous == 0 || now - previous > TimeUnit.SECONDS.toNanos(30)) && warningAt.compareAndSet(previous, now))
            System.err.println("提示：执行轨迹暂时无法完整写入，任务继续执行。");
    }
    public boolean awaitFlush(Duration timeout) {
        if (Thread.currentThread().getName().equals("xhlcli-trace-writer")) return true;
        CountDownLatch barrier = new CountDownLatch(1);
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (this) {
            if (writer.isShutdown()) return writer.isTerminated();
            try {
                if (!writer.getQueue().offer(barrier::countDown, Math.max(0, timeout.toNanos()), TimeUnit.NANOSECONDS)) return false;
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return false; }
        }
        try { return barrier.await(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return false; }
    }
    public List<TraceRun> listRuns(String workspace, boolean failedOnly, String mode, int limit) {
        awaitFlush(FLUSH_TIMEOUT);
        synchronized (databaseLock) {
            if (connection == null) return List.of();
            String sql = "SELECT json FROM trace_runs WHERE (? IS NULL OR workspace=?) AND (?=0 OR status IN ('FAILED','LIMIT_REACHED')) AND (? IS NULL OR mode=?) ORDER BY started_at DESC, run_id DESC LIMIT ?";
            try (PreparedStatement s = connection.prepareStatement(sql)) {
                s.setString(1, workspaceKey(workspace)); s.setString(2, workspaceKey(workspace)); s.setInt(3, failedOnly ? 1 : 0);
                s.setString(4, mode == null ? null : mode.toUpperCase(Locale.ROOT)); s.setString(5, mode == null ? null : mode.toUpperCase(Locale.ROOT));
                s.setInt(6, Math.max(1, Math.min(limit, 10000)));
                List<TraceRun> runs = new ArrayList<>(); try (ResultSet rs = s.executeQuery()) {
                    while (rs.next()) runs.add(MAPPER.readValue(rs.getString(1), TraceRun.class));
                } return List.copyOf(runs);
            } catch (Exception failure) { warn(); return List.of(); }
        }
    }
    public Optional<TraceRun> getRun(String id) { return getRunDetail(id).map(TraceRunDetail::run); }
    public Optional<TraceRunDetail> getRunDetail(String id) {
        validateRunId(id); awaitFlush(FLUSH_TIMEOUT);
        synchronized (databaseLock) {
            if (connection == null) return Optional.empty();
            try (PreparedStatement s = connection.prepareStatement("SELECT json FROM trace_runs WHERE run_id=?")) {
                s.setString(1, id); TraceRun run;
                try (ResultSet rs = s.executeQuery()) { if (!rs.next()) return Optional.empty(); run = MAPPER.readValue(rs.getString(1), TraceRun.class); }
                List<TraceSpan> spans = new ArrayList<>();
                try (PreparedStatement q = connection.prepareStatement("SELECT json FROM trace_spans WHERE run_id=? ORDER BY sequence")) {
                    q.setString(1, id); try (ResultSet rs = q.executeQuery()) { while (rs.next()) spans.add(MAPPER.readValue(rs.getString(1), TraceSpan.class)); }
                }
                return Optional.of(new TraceRunDetail(run, List.copyOf(spans), steps(spans)));
            } catch (Exception failure) { warn(); return Optional.empty(); }
        }
    }
    public Optional<TraceRunDetail> getRunDetailByTurn(String sessionId, String turnId) {
        awaitFlush(FLUSH_TIMEOUT);
        String id;
        synchronized (databaseLock) {
            if (connection == null) return Optional.empty();
            try (PreparedStatement s = connection.prepareStatement("SELECT run_id FROM trace_runs WHERE session_id=? AND turn_id=? ORDER BY started_at DESC LIMIT 1")) {
                s.setString(1, sessionId); s.setString(2, turnId);
                try (ResultSet rs = s.executeQuery()) { if (!rs.next()) return Optional.empty(); id = rs.getString(1); }
            } catch (Exception failure) { warn(); return Optional.empty(); }
        }
        return getRunDetail(id);
    }
    public Optional<TraceRunDetail> getRunByTurn(String sessionId, String turnId) { return getRunDetailByTurn(sessionId, turnId); }
    public Optional<String> latestRunId(String workspace) { return listRuns(workspace, false, null, 1).stream().map(TraceRun::runId).findFirst(); }
    private static List<TraceStepSummary> steps(List<TraceSpan> spans) {
        Map<Integer,List<TraceSpan>> groups = new TreeMap<>();
        for (var span : spans) if (span.iteration() > 0) groups.computeIfAbsent(span.iteration(), ignored -> new ArrayList<>()).add(span);
        List<TraceStepSummary> result = new ArrayList<>();
        groups.forEach((number, group) -> {
            List<TraceSpan> llms = group.stream().filter(s -> s.kind().equals("LLM")).toList();
            String status = group.stream().anyMatch(s -> s.status().equals("ERROR")) ? "ERROR"
                    : group.stream().anyMatch(s -> s.status().equals("DENIED")) ? "DENIED"
                    : group.stream().anyMatch(s -> s.status().equals("CANCELED")) ? "CANCELED" : "OK";
            long duration = group.stream().filter(s -> s.kind().equals("ITERATION")).mapToLong(TraceSpan::durationMs).sum();
            if (duration == 0) duration = group.stream().filter(s -> s.kind().equals("LLM") || s.kind().equals("TOOL")).mapToLong(TraceSpan::durationMs).sum();
            result.add(new TraceStepSummary(number, "步骤 " + number, status, duration,
                    llms.stream().mapToLong(TraceSpan::ttftMs).filter(v -> v >= 0).findFirst().orElse(-1),
                    llms.stream().mapToInt(TraceSpan::inputTokens).sum(), llms.stream().mapToInt(TraceSpan::outputTokens).sum(),
                    !llms.isEmpty() && llms.stream().allMatch(TraceSpan::tokensKnown),
                    (int) group.stream().filter(s -> s.kind().equals("TOOL")).count(),
                    llms.isEmpty() ? "" : llms.getLast().summary(), List.copyOf(group)));
        }); return List.copyOf(result);
    }
    private Map<String,TracePayload> payloads(String runId) {
        Map<String,TracePayload> result = new HashMap<>();
        try {
            Path file = payloadFile(runId); if (!Files.exists(file)) return result;
            try (var stream = Files.lines(file)) {
                stream.forEach(line -> { try { TracePayload p = MAPPER.readValue(line, TracePayload.class); result.put(p.spanId(), p); }
                    catch (Exception malformed) { warn(); } });
            }
        } catch (Exception failure) { warn(); } return result;
    }
    public Optional<TraceStepDetail> getStepDetail(String id, int stepNumber, boolean includeRaw) {
        var detail = getRunDetail(id); if (detail.isEmpty()) return Optional.empty();
        var step = detail.get().steps().stream().filter(s -> s.stepNumber() == stepNumber).findFirst();
        if (step.isEmpty()) return Optional.empty();
        Map<String,TracePayload> payloads = payloads(id);
        var context = new TraceStepDetail.ContextView(0, 0, 0, 1, 0, "UNKNOWN", "", List.of());
        var decision = new TraceStepDetail.DecisionView(false, "", "", List.of());
        List<TraceStepDetail.ObservationView> observations = new ArrayList<>();
        for (var span : step.get().spans()) {
            TracePayload p = payloads.get(span.spanId()); if (p == null) continue;
            if (span.kind().equals("CONTEXT")) context = new TraceStepDetail.ContextView(p.messageCount(), p.estimatedTokens(), p.usageRatio(), p.calibrationFactor(), p.recalledMemoryCount(), p.compactionStatus(), p.compactionDetail(), list(p.messageDigests()), list(p.reflexionEpisodeIds()), p.reflexionTokens());
            if (span.kind().equals("LLM")) decision = new TraceStepDetail.DecisionView(p.hasReasoning(), p.reasoningContent(), p.assistantText(), list(p.toolCalls()));
            if (span.kind().equals("TOOL")) observations.add(new TraceStepDetail.ObservationView(span.spanId(), p.toolCallId(), p.toolName(), span.status(), span.durationMs(), p.approver(), p.policyReason(), p.argumentsJson(), p.outputSummary(), includeRaw ? p.rawOutput() : null, p.truncated(), p.originalChars()));
        }
        String currentParent = step.get().spans().stream()
                .filter(s -> s.kind().equals("ITERATION"))
                .findFirst()
                .map(TraceSpan::parentSpanId)
                .orElse(null);
        String nextIterationId = null;
        for (var span : detail.get().spans()) {
            if (span.kind().equals("ITERATION") && span.iteration() > stepNumber && Objects.equals(span.parentSpanId(), currentParent)) {
                nextIterationId = span.spanId();
                break;
            }
        }
        String next = "";
        if (nextIterationId != null) {
            for (var span : detail.get().spans()) {
                if (span.kind().equals("LLM") && Objects.equals(span.parentSpanId(), nextIterationId)) {
                    TracePayload p = payloads.get(span.spanId());
                    if (p != null) {
                        next = Objects.toString(p.assistantText(), "");
                        if (p.hasReasoning()) next += (next.isBlank() ? "" : "\n") + p.reasoningContent();
                        if (!list(p.toolCalls()).isEmpty()) next += (next.isBlank() ? "" : "\n") + "工具调用："
                                + p.toolCalls().stream().map(TracePayload.ToolCallDigest::name).collect(java.util.stream.Collectors.joining(", "));
                    }
                    break;
                }
            }
        }
        if (next.isBlank()) next = currentParent == null && !Objects.toString(detail.get().run().errorSummary(), "").isBlank()
                ? detail.get().run().errorSummary() : decision.assistantText();
        var s = step.get();
        return Optional.of(new TraceStepDetail(id, stepNumber, s.title(), s.status(), s.durationMs(), s.ttftMs(), s.inputTokens(), s.outputTokens(), s.tokensKnown(), context, decision, List.copyOf(observations), next));
    }
    private static <T> List<T> list(List<T> value) { return value == null ? List.of() : value; }
    public int cleanOlderThan(int days) {
        if (days < 0) throw new IllegalArgumentException("保留天数不能为负数");
        awaitFlush(FLUSH_TIMEOUT);
        synchronized (databaseLock) { try { return cleanup(days, Integer.MAX_VALUE); } catch (Exception failure) { warn(); return 0; } }
    }
    private int cleanup(int days, int maxRuns) throws Exception {
        if (connection == null) return 0;
        List<String> ids = new ArrayList<>();
        try (PreparedStatement s = connection.prepareStatement("SELECT run_id, started_at FROM trace_runs WHERE status<>'RUNNING' ORDER BY started_at DESC")) {
            try (ResultSet rs = s.executeQuery()) { int count = 0; String threshold = Instant.now().minus(Duration.ofDays(days)).toString();
                while (rs.next()) if (++count > maxRuns || rs.getString(2).compareTo(threshold) < 0) ids.add(rs.getString(1)); }
        }
        for (String id : ids) {
            Files.deleteIfExists(payloadFile(id));
            connection.setAutoCommit(false);
            try (PreparedStatement a = connection.prepareStatement("DELETE FROM trace_spans WHERE run_id=?");
                 PreparedStatement b = connection.prepareStatement("DELETE FROM trace_runs WHERE run_id=?")) {
                a.setString(1, id); a.executeUpdate(); b.setString(1, id); b.executeUpdate(); connection.commit();
            } catch (Exception failure) { connection.rollback(); throw failure; }
            finally { connection.setAutoCommit(true); }
            lines.remove(id);
        } return ids.size();
    }
    public TraceExporter.ExportResult exportRun(String id, Path workspace, String format) throws java.io.IOException {
        return new TraceExporter(this).exportRun(id, workspace, format);
    }
    @Override public void close() {
        awaitFlush(FLUSH_TIMEOUT);
        synchronized (this) { if (closed) return; closed = true; writer.shutdown(); }
        try { if (!writer.awaitTermination(5, TimeUnit.SECONDS)) { warn(); writer.shutdownNow(); } }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); warn(); }
        synchronized (databaseLock) { if (connection != null) try { connection.close(); } catch (SQLException failure) { warn(); } connection = null; }
    }
}
