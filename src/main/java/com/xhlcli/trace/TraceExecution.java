package com.xhlcli.trace;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import com.xhlcli.llm.*;
import com.xhlcli.model.*;
import com.xhlcli.tool.ToolExecutor;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.*;
import java.util.function.Supplier;

/** 引擎共用的采集适配；所有调用仍由原客户端与工具执行器完成。 */
public final class TraceExecution implements AutoCloseable {
    private final TraceRecorder recorder;
    private final String runId, mode, model, workspace, goal, startedAt = Instant.now().toString();
    private final long started = System.nanoTime();
    private final AtomicLong sequence = new AtomicLong();
    private final AtomicInteger iterations = new AtomicInteger(), tools = new AtomicInteger();
    private final AtomicInteger input = new AtomicInteger(), output = new AtomicInteger(), calls = new AtomicInteger();
    private final AtomicBoolean known = new AtomicBoolean(true);
    private final Map<String,Span> openIterations = new ConcurrentHashMap<>();
    private record ToolTrace(Span span, TraceContext.Approval approval) {}
    private final Map<String,ToolTrace> toolSpans = new ConcurrentHashMap<>();
    private final TraceContext.Scope rootScope;
    private boolean finished;
    private Supplier<ObjectNode> contextMetadata;

    private TraceExecution(TraceRecorder recorder, String runId, String mode, String model, Path workspace, String goal) {
        this.recorder = recorder; this.runId = runId; this.mode = mode; this.model = model;
        this.workspace = (workspace == null ? Path.of(".") : workspace).toAbsolutePath().normalize().toString();
        this.goal = goal;
        rootScope = recorder == TraceRecorder.NO_OP ? () -> {} : TraceContext.restore(new TraceContext.Snapshot(runId, null, 0, this, new TraceContext.Approval()));
        recordRun("RUNNING", TokenUsage.unknown(), 0, "");
    }
    public static TraceExecution start(TraceRecorder recorder, String runId, String mode, String model, Path workspace, String goal) {
        return new TraceExecution(recorder == null ? TraceRecorder.NO_OP : recorder, runId, mode, model, workspace, goal);
    }
    public static TraceExecution current() { var s = TraceContext.current(); return s == null ? null : s.execution(); }
    public void contextMetadata(Supplier<ObjectNode> supplier) { contextMetadata = supplier; }
    private void recordRun(String status, TokenUsage usage, int count, String error) {
        try {
            TraceRun run = new TraceRun(runId, recorder.sessionId(), recorder.turnId(), mode, model, workspace, goal,
                    status, startedAt, status.equals("RUNNING") ? null : Instant.now().toString(), elapsed(started),
                    usage.inputTokens(), usage.outputTokens(), usage.known(), count, tools.get(), error);
            recorder.recordRun(safe(run, TraceRun.class));
        } catch (RuntimeException ignored) { /* 录制失败不能改变执行终态。 */ }
    }
    public void finish(RunResult result) {
        if (finished) return; finished = true;
        String status = result.status().name();
        openIterations.values().forEach(s -> s.end(status.equals("CANCELED") ? "CANCELED" : status.equals("FAILED") ? "ERROR" : "OK", -1, TokenUsage.unknown(), "", null));
        openIterations.clear();
        TokenUsage usage = mode.equals("REACT")
                ? new TokenUsage(result.usage().inputTokens(), result.usage().outputTokens(), result.usage().known() && known.get())
                : new TokenUsage(input.get(), output.get(), calls.get() > 0 && known.get());
        recordRun(status, usage, iterations.get(), status.equals("FAILED") || status.equals("LIMIT_REACHED") ? result.reason() : "");
    }
    @Override public void close() {
        if (!finished) finish(new RunResult(runId, RunStatus.FAILED, "", "执行异常中断", 0, TokenUsage.unknown()));
        rootScope.close();
    }
    private static long elapsed(long start) { return Math.max(0, (System.nanoTime() - start) / 1_000_000); }
    public Span span(String kind, String name) {
        var current = TraceContext.current();
        return new Span(kind, name, current == null ? null : current.spanId(), current == null ? 0 : current.iteration());
    }
    public final class Span {
        public final String id = UUID.randomUUID().toString();
        final String kind, name, parent, time = Instant.now().toString();
        final int iteration;
        final long seq = sequence.incrementAndGet(), start = System.nanoTime();
        private final AtomicBoolean ended = new AtomicBoolean();
        Span(String kind, String name, String parent, int iteration) { this.kind = kind; this.name = name; this.parent = parent; this.iteration = iteration; }
        public TraceContext.Scope scope() { return TraceContext.withScope(runId, id, iteration); }
        public void end(String status, long ttft, TokenUsage usage, String summary, ObjectNode payload) {
            end(status, ttft, usage, summary, payload, false);
        }
        public void end(String status, long ttft, TokenUsage usage, String summary, ObjectNode payload, boolean forceOverride) {
            if (!forceOverride && !ended.compareAndSet(false, true)) return;
            ended.set(true);
            try {
                TraceSpan span = new TraceSpan(id, runId, parent, seq, iteration, kind, name, status, time,
                        elapsed(start), ttft, usage.inputTokens(), usage.outputTokens(), usage.known(), summary, 0);
                TracePayload body = null;
                if (payload != null) {
                    payload.put("spanId", id); payload.put("runId", runId); payload.put("iteration", iteration); payload.put("kind", kind);
                    body = safe(payload, TracePayload.class);
                }
                recorder.recordSpan(safe(span, TraceSpan.class), body);
            } catch (RuntimeException ignored) { /* 录制失败不能影响任务。 */ }
        }
    }
    private <T> T safe(Object value, Class<T> type) {
        try { return TraceStore.MAPPER.treeToValue(sanitize(TraceStore.MAPPER.valueToTree(value)), type); }
        catch (Exception failure) { throw new IllegalStateException("轨迹脱敏失败", failure); }
    }
    private JsonNode sanitize(JsonNode node) {
        if (node.isTextual()) return TextNode.valueOf(recorder.sanitize(node.asText()));
        if (node.isObject()) { ObjectNode result = TraceStore.MAPPER.createObjectNode(); node.properties().forEach(e -> result.set(e.getKey(), sanitize(e.getValue()))); return result; }
        if (node.isArray()) { ArrayNode result = TraceStore.MAPPER.createArrayNode(); node.forEach(v -> result.add(sanitize(v))); return result; }
        return node;
    }
    public static ObjectNode payload() { return TraceStore.MAPPER.createObjectNode(); }
    public static ChatResponse stream(LlmClient client, List<ChatMessage> messages,
                                      StreamListener listener, CancellationToken cancellation) throws LlmException {
        return stream(client, messages, List.of(), listener, cancellation);
    }
    public static ChatResponse stream(LlmClient client, List<ChatMessage> messages, List<ToolDefinition> definitions,
                                      StreamListener listener, CancellationToken cancellation) throws LlmException {
        TraceExecution trace = current();
        if (trace == null || trace.recorder == TraceRecorder.NO_OP) return client.stream(messages, definitions, listener, cancellation);
        var previous = TraceContext.current();
        Span old = previous.spanId() == null ? null : trace.openIterations.remove(previous.spanId());
        String parent = previous.spanId();
        if (old != null) { old.end("OK", -1, TokenUsage.unknown(), "", null); parent = old.parent; }
        int number = trace.iterations.incrementAndGet();
        Span iteration = trace.new Span("ITERATION", "步骤 " + number, parent, number);
        trace.openIterations.put(iteration.id, iteration);
        // 保留本轮作用域供随后执行的工具读取，由下一次请求或整个运行结束时关闭。
        TraceContext.restore(new TraceContext.Snapshot(trace.runId, iteration.id, number, trace, new TraceContext.Approval()));
        Span context = trace.span("CONTEXT", "输入上下文");
        ObjectNode body = payload();
        body.put("messageCount", messages.size()); body.put("estimatedTokens", com.xhlcli.context.TokenBudget.estimateTokens(messages));
        body.put("calibrationFactor", 1); body.put("compactionStatus", "UNKNOWN");
        ArrayNode digests = body.putArray("messageDigests");
        if (messages.size() <= 100) {
            for (ChatMessage message : messages) digests.add(formatMessageDigest(message, trace.recorder::sanitize));
        } else {
            int headCount = 0;
            while (headCount < Math.min(2, messages.size()) && messages.get(headCount).role() == ChatMessage.Role.SYSTEM) headCount++;
            if (headCount == 0) headCount = 1;
            int tailCount = 99 - headCount;
            int omitted = messages.size() - headCount - tailCount;
            for (int i = 0; i < headCount; i++) digests.add(formatMessageDigest(messages.get(i), trace.recorder::sanitize));
            digests.add("[已省略中间 " + omitted + " 条历史消息，保留开头 " + headCount + " 条与最近 " + tailCount + " 条上下文]");
            for (int i = messages.size() - tailCount; i < messages.size(); i++) digests.add(formatMessageDigest(messages.get(i), trace.recorder::sanitize));
        }
        if (trace.contextMetadata != null) { try { body.setAll(trace.contextMetadata.get()); } catch (RuntimeException ignored) { /* 不影响请求。 */ } }
        context.end("OK", -1, TokenUsage.unknown(), "消息数：" + messages.size(), body);
        Span llm = trace.span("LLM", client.modelName());
        AtomicLong ttft = new AtomicLong(-1);
        StringBuffer partialText = new StringBuffer();
        try (var scope = llm.scope()) {
            ChatResponse response = client.stream(messages, definitions, delta -> {
                if (delta != null && !delta.isEmpty()) { ttft.compareAndSet(-1, elapsed(llm.start)); partialText.append(delta); }
                listener.onTextDelta(delta);
            }, cancellation);
            trace.calls.incrementAndGet(); trace.input.addAndGet(response.usage().inputTokens()); trace.output.addAndGet(response.usage().outputTokens());
            if (!response.usage().known()) trace.known.set(false);
            ObjectNode decision = payload(); decision.put("hasReasoning", !response.reasoningContent().isBlank());
            decision.put("reasoningContent", response.reasoningContent()); decision.put("assistantText", response.content());
            var toolCalls = decision.putArray("toolCalls");
            response.toolCalls().forEach(c -> toolCalls.addObject().put("id", c.id()).put("name", c.name()).put("argumentsJson", c.argumentsJson()));
            llm.end(cancellation != null && cancellation.isCancelled() ? "CANCELED" : "OK", ttft.get(), response.usage(), response.content(), decision);
            return response;
        } catch (LlmException | RuntimeException failure) {
            trace.known.set(false);
            ObjectNode partial = payload(); partial.put("hasReasoning", false); partial.put("assistantText", partialText.toString()); partial.putArray("toolCalls");
            llm.end(cancellation != null && cancellation.isCancelled() ? "CANCELED" : "ERROR", ttft.get(), TokenUsage.unknown(), failure.getMessage(), partial);
            throw failure;
        }
    }
    public static ToolResult executeTool(ToolExecutor executor, ToolCall call, CancellationToken token) {
        TraceExecution trace = current();
        if (trace == null || trace.recorder == TraceRecorder.NO_OP) return executor.execute(call, token);
        trace.tools.incrementAndGet();
        var pending = trace.toolSpans.computeIfAbsent(toolKey(call), ignored -> new ToolTrace(trace.span("TOOL", call.name()), new TraceContext.Approval()));
        Span span = pending.span();
        try (var scope = TraceContext.restore(new TraceContext.Snapshot(trace.runId, span.id, span.iteration, trace, pending.approval()))) {
            var approval = pending.approval();
            ToolResult result = executor.execute(call, token);
            if (result == null) { span.end("ERROR", -1, TokenUsage.unknown(), "工具未返回结果", null); return null; }
            trace.endTool(span, approval, call, result, false); return result;
        } catch (RuntimeException failure) { span.end("ERROR", -1, TokenUsage.unknown(), failure.getMessage(), null); throw failure; }
    }
    private static String formatMessageDigest(ChatMessage message, java.util.function.UnaryOperator<String> redactor) {
        String safeContent = TraceStore.redactStructured(message.content(), redactor);
        StringBuilder sb = new StringBuilder(message.role().wireName()).append(": ").append(safeContent);
        if (message.hasImages()) sb.append(" [image] x").append(message.imagePartCount());
        if (!message.toolCalls().isEmpty()) {
            sb.append(" 工具调用：");
            for (int i = 0; i < message.toolCalls().size(); i++) {
                if (i > 0) sb.append(", ");
                ToolCall tc = message.toolCalls().get(i);
                sb.append(tc.name()).append("(").append(TraceStore.redactStructured(tc.argumentsJson(), redactor)).append(")");
            }
        }
        return sb.toString();
    }
    private static String toolKey(ToolCall call) {
        var context = TraceContext.current(); return (context == null ? 0 : context.iteration()) + ":" + call.id();
    }
    /** 线程池返回超时或取消后，立即封存调用方看到的结果，必要时覆盖提前结束的成功记录。 */
    public static void recordToolOutcome(ToolCall call, ToolResult result) {
        TraceExecution trace = current();
        if (trace == null || result == null || (result.status() != ToolResultStatus.TIMEOUT && result.status() != ToolResultStatus.CANCELLED)) return;
        var pending = trace.toolSpans.computeIfAbsent(toolKey(call), ignored -> new ToolTrace(trace.span("TOOL", call.name()), new TraceContext.Approval()));
        trace.endTool(pending.span(), pending.approval(), call, result, true);
    }
    private void endTool(Span span, TraceContext.Approval approval, ToolCall call, ToolResult result, boolean forceOverride) {
        ObjectNode body = payload(); body.put("toolCallId", call.id()); body.put("toolName", call.name());
        body.put("argumentsJson", approval.argumentsJson == null ? call.argumentsJson() : approval.argumentsJson); body.put("toolStatus", result.status().name());
        body.put("approver", approval.approver); body.put("policyReason", approval.reason);
        body.put("outputSummary", result.summary());
        boolean stopped = result.status() == ToolResultStatus.TIMEOUT || result.status() == ToolResultStatus.CANCELLED;
        body.put("rawOutput", stopped || approval.rawOutput == null ? result.observationJson(TraceStore.MAPPER) : approval.rawOutput);
        body.put("truncated", result.truncated()); body.put("originalChars", result.originalChars());
        String status = result.status() == ToolResultStatus.SUCCESS ? "OK" : result.status() == ToolResultStatus.CANCELLED ? "CANCELED"
                : !approval.reason.isBlank() && !approval.approver.equals("none") ? "DENIED" : "ERROR";
        span.end(status, -1, TokenUsage.unknown(), result.summary(), body, forceOverride);
    }
    public void endCurrentIteration(String status) {
        var current = TraceContext.current();
        if (current == null || current.spanId() == null) return;
        Span iteration = openIterations.remove(current.spanId());
        if (iteration != null) iteration.end(status, -1, TokenUsage.unknown(), "", null);
    }
    @FunctionalInterface public interface IoSupplier<T> { T get() throws java.io.IOException; }
    public static <T> T subagentIo(String name, IoSupplier<T> action) throws java.io.IOException {
        return subagentIo(name, null, action);
    }
    public static <T> T subagentIo(String name, CancellationToken token, IoSupplier<T> action) throws java.io.IOException {
        TraceExecution trace = current();
        if (trace == null || trace.recorder == TraceRecorder.NO_OP) return action.get();
        Span span = trace.span("SUBAGENT", name);
        try (var scope = span.scope()) {
            try {
                T result = action.get();
                String status = token != null && token.isCancelled() ? "CANCELED" : "OK";
                trace.endCurrentIteration(status); span.end(status, -1, TokenUsage.unknown(), "", null); return result;
            } catch (java.io.IOException | RuntimeException failure) {
                String status = token != null && token.isCancelled() ? "CANCELED" : "ERROR";
                trace.endCurrentIteration(status); span.end(status, -1, TokenUsage.unknown(), failure.getMessage(), null); throw failure;
            }
        }
    }
    public static <T> T subagent(String name, Supplier<T> action) { return subagent(name, null, action); }
    public static <T> T subagent(String name, CancellationToken token, Supplier<T> action) {
        TraceExecution trace = current(); if (trace == null || trace.recorder == TraceRecorder.NO_OP) return action.get();
        Span span = trace.span("SUBAGENT", name);
        try (var scope = span.scope()) {
            try {
                T value = action.get();
                boolean error = value instanceof com.xhlcli.team.TeamMessage m && m.type() == com.xhlcli.team.TeamMessage.Type.ERROR;
                String status = token != null && token.isCancelled() ? "CANCELED" : error ? "ERROR" : "OK";
                trace.endCurrentIteration(status); span.end(status, -1, TokenUsage.unknown(), "", null); return value;
            } catch (RuntimeException failure) {
                String status = token != null && token.isCancelled() ? "CANCELED" : "ERROR";
                trace.endCurrentIteration(status); span.end(status, -1, TokenUsage.unknown(), failure.getMessage(), null); throw failure;
            }
        }
    }
}
