package com.xhlcli.trace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.agent.*;
import com.xhlcli.llm.*;
import com.xhlcli.model.*;
import com.xhlcli.policy.AuditLog;
import com.xhlcli.team.TeamOrchestrator;
import com.xhlcli.tool.*;
import com.xhlcli.tool.demo.EchoTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class TraceEngineIntegrationTest {
    @TempDir Path temp;
    private final ObjectMapper mapper = new ObjectMapper();
    private ReactAgent react(LlmClient client, ToolExecutor executor, List<ToolDefinition> definitions, int limit) {
        var agent = new ReactAgent(ChatMessage.system("测试系统规则"), client, executor, definitions,
                new RunLimits(limit, Duration.ofSeconds(20)), new TimeoutScheduler() {
                    public Registration schedule(Duration duration, Runnable action) { return () -> {}; }
                    public void close() {}
                }, mapper, Clock.systemUTC(), () -> "react-" + UUID.randomUUID());
        agent.setProjectDirectory(temp); return agent;
    }
    private static LlmClient responses(ChatResponse... responses) {
        AtomicInteger position = new AtomicInteger();
        return (messages, tools, listener, token) -> {
            ChatResponse response = responses[position.getAndIncrement()];
            if (!response.content().isEmpty()) listener.onTextDelta(response.content());
            return response;
        };
    }
    @Test void serialAndParallelToolsCorrelateAuditAndShowNextReaction() throws Exception {
        for (boolean parallel : List.of(false, true)) {
            var registry = new ToolRegistry(List.of(new EchoTool())); var audit = new AuditLog(temp.resolve("audit-" + parallel));
            var executor = new DefaultToolExecutor(registry, new ToolSchemaValidator(mapper), new ToolResultBudget(8000, mapper),
                    mapper, System::nanoTime, null, null, audit);
            ToolDefinition original = registry.definitions().getFirst();
            var definition = new ToolDefinition(original.name(), original.description(), original.parameters(),
                    new ToolMetadata(ToolMetadata.RiskLevel.LOW, true, true, parallel, ""));
            var calls = List.of(new ToolCall("a", "echo_text", "{\"text\":\"第一段\"}"), new ToolCall("b", "echo_text", "{\"text\":\"第二段\"}"));
            var client = responses(new ChatResponse("先读取两段内容", calls, new TokenUsage(10, 3, true), "需要比较两份输出"),
                    new ChatResponse("根据返回结果完成比较", new TokenUsage(20, 4, true)));
            try (var store = new TraceStore(temp.resolve("trace-" + parallel), value -> value)) {
                var agent = react(client, executor, List.of(definition), 5); agent.setTraceRecorder(new DefaultTraceRecorder(store));
                var result = agent.run("比较两份输出", e -> {}, new CancellationToken());
                assertEquals(RunStatus.COMPLETED, result.status()); assertEquals(result.runId(), agent.lastRunId());
                var detail = store.getRunDetail(result.runId()).orElseThrow();
                assertEquals("COMPLETED", detail.run().status()); assertEquals(2, detail.steps().size());
                assertEquals(30, detail.run().inputTokens()); assertEquals(7, detail.run().outputTokens());
                assertEquals(2, detail.run().toolCallCount()); assertTrue(detail.run().tokensKnown());
                assertTrue(detail.spans().stream().anyMatch(s -> s.kind().equals("CONTEXT")));
                assertTrue(detail.spans().stream().filter(s -> s.kind().equals("LLM")).allMatch(s -> s.ttftMs() >= 0));
                var step = store.getStepDetail(result.runId(), 1, true).orElseThrow();
                assertTrue(step.decision().hasReasoning()); assertEquals("需要比较两份输出", step.decision().reasoningContent());
                assertEquals(2, step.observations().size()); assertTrue(step.nextReaction().contains("根据返回结果完成比较"));
                assertTrue(step.context().messageDigests().stream().anyMatch(text -> text.contains("测试系统规则")));
                var auditEntries = audit.readRecent(10); assertEquals(2, auditEntries.size());
                for (var entry : auditEntries) {
                    assertEquals(result.runId(), entry.runId()); assertNotNull(entry.spanId());
                    assertTrue(detail.spans().stream().anyMatch(s -> s.kind().equals("TOOL") && s.spanId().equals(entry.spanId())));
                }
                assertFalse(store.getStepDetail(result.runId(), 2, false).orElseThrow().decision().hasReasoning());
                assertNull(TraceContext.current());
            }
        }
    }
    @Test void recordsPolicyDenialAndRawOutputBeforeToolBudget() throws Exception {
        ToolDefinition definition = new ToolDefinition("execute_command", "测试命令", mapper.readTree("{\"type\":\"object\",\"properties\":{\"command\":{\"type\":\"string\"}}}"), ToolMetadata.conservative());
        Tool tool = new Tool() {
            public ToolDefinition definition() { return definition; }
            public ToolOutput execute(com.fasterxml.jackson.databind.JsonNode arguments, CancellationToken token) { return new ToolOutput("完整输出".repeat(1000), mapper.createObjectNode(), ""); }
        };
        var registry = new ToolRegistry(List.of(tool));
        var executor = new DefaultToolExecutor(registry, new ToolSchemaValidator(mapper), new ToolResultBudget(500, mapper), mapper, System::nanoTime);
        var client = responses(new ChatResponse("", List.of(new ToolCall("a", "execute_command", "{\"command\":\"rm -rf /\"}")), TokenUsage.unknown()),
                new ChatResponse("", List.of(new ToolCall("b", "execute_command", "{\"command\":\"echo ok\"}")), TokenUsage.unknown()),
                new ChatResponse("结束", TokenUsage.unknown()));
        try (var store = new TraceStore(temp.resolve("trace"), value -> value)) {
            var agent = react(client, executor, registry.definitions(), 5); agent.setTraceRecorder(new DefaultTraceRecorder(store));
            var result = agent.run("测试", e -> {}, new CancellationToken());
            var denied = store.getStepDetail(result.runId(), 1, true).orElseThrow().observations().getFirst();
            assertEquals("DENIED", denied.status()); assertEquals("policy", denied.approver()); assertFalse(denied.policyReason().isBlank());
            var output = store.getStepDetail(result.runId(), 2, true).orElseThrow().observations().getFirst();
            assertTrue(output.rawOutput().length() > 500); assertTrue(output.truncated()); assertTrue(output.originalChars() > 500);
        }
    }
    @Test void canceledFailedAndLimitRunsPersistHonestStatus() throws Exception {
        try (var store = new TraceStore(temp.resolve("trace"), value -> value)) {
            var recorder = new DefaultTraceRecorder(store);
            var cancel = new CancellationToken(); cancel.cancel();
            var agent = react(responses(new ChatResponse("回答", TokenUsage.unknown())), (c,t) -> null, List.of(), 2); agent.setTraceRecorder(recorder);
            var canceled = agent.run("测试", e -> {}, cancel); assertEquals("CANCELED", store.getRun(canceled.runId()).orElseThrow().status());
            var failureAgent = react((m,t,l,c) -> { throw new LlmException(LlmErrorType.AUTHENTICATION, "测试错误", false, false); }, (c,t) -> null, List.of(), 2);
            failureAgent.setTraceRecorder(recorder);
            var failed = failureAgent.run("失败测试", e -> {}, new CancellationToken()); assertEquals("FAILED", store.getRun(failed.runId()).orElseThrow().status());
            assertFalse(store.getRun(failed.runId()).orElseThrow().tokensKnown());
            assertTrue(store.getRunDetail(failed.runId()).orElseThrow().spans().stream().anyMatch(s -> s.kind().equals("LLM") && s.status().equals("ERROR")));
            var definition = new EchoTool().definition();
            var limitAgent = react(responses(new ChatResponse("", List.of(new ToolCall("a","echo_text","{\"text\":\"测试\"}")), TokenUsage.unknown())),
                    (call,token) -> new ToolResult(call.id(), call.name(), ToolResultStatus.SUCCESS, "完成", mapper.createObjectNode(), 0, false, 0, ""), List.of(definition), 1);
            limitAgent.setTraceRecorder(recorder); var limit = limitAgent.run("测试上限", e -> {}, new CancellationToken());
            assertEquals("LIMIT_REACHED", store.getRun(limit.runId()).orElseThrow().status());
            assertEquals("MAX_ITERATIONS", store.getStepDetail(limit.runId(),1,false).orElseThrow().nextReaction());
        }
    }
    @Test void missingStreamTextLeavesTtftUnknownAndImagesAreMetadataOnly() throws Exception {
        try (var store = new TraceStore(temp.resolve("trace"), value -> value)) {
            var agent = react((m,t,l,c) -> new ChatResponse("完成", TokenUsage.unknown()), (c,t) -> null, List.of(), 2);
            agent.setTraceRecorder(new DefaultTraceRecorder(store));
            var result = agent.runMessage(ChatMessage.user("检查附件", List.of(ContentPart.imageBase64("YWJj".repeat(100), "image/png"))), e -> {}, new CancellationToken());
            var detail = store.getRunDetail(result.runId()).orElseThrow();
            assertFalse(detail.run().tokensKnown()); assertTrue(detail.spans().stream().filter(s -> s.kind().equals("LLM")).allMatch(s -> s.ttftMs() == -1));
            String persisted = Files.readString(temp.resolve("trace/runs/" + result.runId() + ".jsonl"));
            assertFalse(persisted.contains("YWJj")); assertTrue(persisted.contains("[image]"));
            assertTrue(TraceFormatter.formatStepDetail(store.getStepDetail(result.runId(), 1, false).orElseThrow()).contains("未返回显式思考"));
        }
    }
    @Test void planAndTeamNestChildLlmSpansUnderSubagents() throws Exception {
        try (var store = new TraceStore(temp.resolve("trace"), value -> value)) {
            var recorder = new DefaultTraceRecorder(store); var quiet = new PrintStream(new ByteArrayOutputStream());
            var plan = new PlanExecuteAgent(responses(new ChatResponse("完成计划步骤", new TokenUsage(5, 2, true))), null, List.of(), null, null, null, quiet);
            plan.setProjectDirectory(temp); plan.setTraceRecorder(recorder);
            var planResult = plan.run("查看 Java", e -> {}, new CancellationToken());
            assertEquals(RunStatus.COMPLETED, planResult.status());
            var detail = store.getRunDetail(planResult.runId()).orElseThrow(); assertEquals("PLAN", detail.run().mode()); assertNested(detail);
            String json = "{\"steps\":[{\"id\":\"s1\",\"description\":\"分析\",\"type\":\"ANALYSIS\",\"dependencies\":[]}]}";
            var team = new TeamOrchestrator(responses(new ChatResponse(json, new TokenUsage(5, 1, true)),
                    new ChatResponse("分析结果", new TokenUsage(6, 2, true)), new ChatResponse("{\"approved\":true,\"summary\":\"通过\",\"issues\":[],\"suggestions\":[]}", new TokenUsage(7, 3, true))), null, List.of(), null, quiet);
            team.setProjectDirectory(temp); team.setTraceRecorder(recorder);
            var teamResult = team.run("完成分析", e -> {}, new CancellationToken());
            assertEquals(RunStatus.COMPLETED, teamResult.status());
            var teamDetail = store.getRunDetail(teamResult.runId()).orElseThrow(); assertEquals("TEAM", teamDetail.run().mode());
            assertEquals(3, teamDetail.spans().stream().filter(s -> s.kind().equals("SUBAGENT")).count()); assertNested(teamDetail);
            assertEquals(18, teamDetail.run().inputTokens()); assertTrue(teamDetail.run().tokensKnown());
        }
    }
    @Test void parallelPlanAndTeamWorkersPreserveParentScopes() throws Exception {
        try (var store = new TraceStore(temp.resolve("trace"), value -> value)) {
            var quiet = new PrintStream(new ByteArrayOutputStream()); var recorder = new DefaultTraceRecorder(store);
            var definition = new EchoTool().definition();
            for (boolean teamMode : List.of(false, true)) {
                AtomicInteger callId = new AtomicInteger(); var threads = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
                var rendezvous = new java.util.concurrent.CountDownLatch(2);
                ToolExecutor executor = (call, token) -> {
                    assertNotNull(TraceContext.current()); assertNotNull(TraceContext.current().spanId());
                    threads.add(Thread.currentThread().getName() + "-" + Thread.currentThread().threadId()); rendezvous.countDown();
                    try { assertTrue(rendezvous.await(3, java.util.concurrent.TimeUnit.SECONDS)); }
                    catch (InterruptedException interrupted) { throw new IllegalStateException(interrupted); }
                    return new ToolResult(call.id(), call.name(), ToolResultStatus.SUCCESS, "工具结果", mapper.createObjectNode(), 1, false, 0, "");
                };
                LlmClient client = (messages, tools, listener, token) -> {
                    String system = messages.getFirst().content(); String answer;
                    if (system.contains("Plan Builder")) answer = "{\"summary\":\"两项分析\",\"tasks\":[{\"id\":\"a\",\"description\":\"分析甲\",\"type\":\"ANALYSIS\",\"dependencies\":[]},{\"id\":\"b\",\"description\":\"分析乙\",\"type\":\"ANALYSIS\",\"dependencies\":[]}]}";
                    else if (system.contains("Task Planning Specialist")) answer = "{\"steps\":[{\"id\":\"a\",\"description\":\"分析甲\",\"type\":\"ANALYSIS\",\"dependencies\":[]},{\"id\":\"b\",\"description\":\"分析乙\",\"type\":\"ANALYSIS\",\"dependencies\":[]}]}";
                    else if (system.contains("Quality Review Specialist")) answer = "{\"approved\":true,\"summary\":\"通过\",\"issues\":[],\"suggestions\":[]}";
                    else if (messages.stream().noneMatch(m -> m.role() == ChatMessage.Role.TOOL))
                        return new ChatResponse("调用工具", List.of(new ToolCall("call-" + callId.incrementAndGet(), "echo_text", "{\"text\":\"输入\"}")), new TokenUsage(3,1,true));
                    else answer = "分析完成";
                    listener.onTextDelta(answer); return new ChatResponse(answer, new TokenUsage(3,1,true));
                };
                RunResult result;
                if (teamMode) {
                    var agent = new TeamOrchestrator(client, executor, List.of(definition), null, quiet);
                    agent.setProjectDirectory(temp); agent.setTraceRecorder(recorder); result = agent.run("并行分析", e -> {}, new CancellationToken());
                } else {
                    var agent = new PlanExecuteAgent(client, executor, List.of(definition), null, null, null, quiet);
                    agent.setProjectDirectory(temp); agent.setTraceRecorder(recorder); result = agent.run("先分析两项然后返回结果", e -> {}, new CancellationToken());
                }
                assertEquals(RunStatus.COMPLETED, result.status(), result.reason()); assertEquals(2, threads.size());
                var detail = store.getRunDetail(result.runId()).orElseThrow(); assertNested(detail);
                assertEquals(2, detail.run().toolCallCount());
                for (var tool : detail.spans().stream().filter(span -> span.kind().equals("TOOL")).toList())
                    assertTrue(detail.spans().stream().anyMatch(span -> span.spanId().equals(tool.parentSpanId()) && span.kind().equals("ITERATION")));
                assertNull(TraceContext.current());
            }
        }
    }
    @Test void timeoutRecordsObservedFailureBeforeLateWorkerSuccess() throws Exception {
        var release = new java.util.concurrent.CountDownLatch(1);
        var finished = new java.util.concurrent.CountDownLatch(1);
        try (var store = new TraceStore(temp.resolve("trace"), text -> text)) {
            AtomicInteger calls = new AtomicInteger();
            LlmClient client = (m, t, l, c) -> {
                if (calls.getAndIncrement() == 0) return new ChatResponse("", List.of(new ToolCall("slow", "echo_text", "{\"text\":\"输入\"}")), TokenUsage.unknown());
                return new ChatResponse("工具超时，停止执行", TokenUsage.unknown());
            };
            ToolExecutor executor = (call, token) -> {
                try { release.await(2, java.util.concurrent.TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                finally { finished.countDown(); }
                return new ToolResult(call.id(), call.name(), ToolResultStatus.SUCCESS, "迟到的成功", mapper.createObjectNode(), 100, false, 0, "");
            };
            var agent = react(client, executor, List.of(new EchoTool().definition()), 5);
            agent.setConcurrencyLimits(1, Duration.ofMillis(30)); agent.setTraceRecorder(new DefaultTraceRecorder(store));
            var result = agent.run("超时测试", e -> {}, new CancellationToken());
            release.countDown(); assertTrue(finished.await(2, java.util.concurrent.TimeUnit.SECONDS));
            var observation = store.getStepDetail(result.runId(), 1, true).orElseThrow().observations().getFirst();
            assertEquals("ERROR", observation.status()); assertTrue(observation.summary().contains("timed out"));
        } finally { release.countDown(); }
    }
    @Test void failedStreamKeepsPartialTextAndMarksTotalTokensUnknown() throws Exception {
        try (var store = new TraceStore(temp.resolve("trace"), text -> text)) {
            AtomicInteger requests = new AtomicInteger();
            LlmClient client = (m,t,l,c) -> {
                if (requests.getAndIncrement() == 0) return new ChatResponse("先调用工具", List.of(new ToolCall("a", "echo_text", "{\"text\":\"输入\"}")), new TokenUsage(10,1,true));
                l.onTextDelta("不完整输出"); throw new LlmException(LlmErrorType.AUTHENTICATION, "认证失败", false, true);
            };
            var agent = react(client, (call, token) -> new ToolResult(call.id(), call.name(), ToolResultStatus.SUCCESS, "结果", mapper.createObjectNode(), 0, false, 0, ""), List.of(new EchoTool().definition()), 5);
            agent.setTraceRecorder(new DefaultTraceRecorder(store)); var result = agent.run("测试", e -> {}, new CancellationToken());
            var run = store.getRun(result.runId()).orElseThrow(); assertEquals("FAILED", run.status()); assertFalse(run.tokensKnown()); assertEquals(10, run.inputTokens());
            assertEquals("不完整输出", store.getStepDetail(result.runId(), 2, false).orElseThrow().decision().assistantText());
            assertTrue(store.getStepDetail(result.runId(), 1, false).orElseThrow().nextReaction().contains("不完整输出"));
        }
    }
    @Test void legacyAuditConstructorAndFutureFieldsRemainReadable() throws Exception {
        var legacy = new AuditLog.AuditEntry("time", "tool", "{}", "allow", null, "none", 0);
        assertNull(legacy.runId()); assertNull(legacy.spanId());
        var json = mapper.valueToTree(legacy); ((com.fasterxml.jackson.databind.node.ObjectNode) json).put("futureField", "兼容");
        assertEquals(legacy, mapper.treeToValue(json, AuditLog.AuditEntry.class));
        assertEquals("run", legacy.withTrace("run", "span").runId());
    }
    @Test void schedulerTimeoutOverridesPrematureToolSuccessAndSubagentNextReactionStaysIsolated() throws Exception {
        try (var store = new TraceStore(temp.resolve("trace"), text -> text)) {
            var recorder = new DefaultTraceRecorder(store);
            // 1. 模拟工具返回成功但调度器最终以 TIMEOUT 返回给模型
            try (var exec = TraceExecution.start(recorder, "override-run", "REACT", "model", temp, "超时覆盖测试")) {
                TraceExecution.stream((m, t, l, c) -> new ChatResponse("", List.of(new ToolCall("c1", "echo_text", "{}")), TokenUsage.unknown()),
                        List.of(ChatMessage.user("执行")), List.of(), d -> {}, new CancellationToken());
                ToolCall call = new ToolCall("c1", "echo_text", "{}");
                TraceExecution.executeTool((c, tok) -> new ToolResult(c.id(), c.name(), ToolResultStatus.SUCCESS, "提前成功", mapper.createObjectNode(), 1, false, 0, ""), call, new CancellationToken());
                TraceExecution.recordToolOutcome(call, new ToolResult(call.id(), call.name(), ToolResultStatus.TIMEOUT, "Tool execution timed out.", mapper.createObjectNode(), 50, false, 0, ""));
                exec.finish(new RunResult("override-run", RunStatus.COMPLETED, "完成", "", 1, TokenUsage.unknown()));
            }
            var obs = store.getStepDetail("override-run", 1, true).orElseThrow().observations().getFirst();
            assertEquals("ERROR", obs.status());
            assertTrue(obs.summary().contains("timed out"));

            // 2. 模拟同级独立子 Agent A 与 B：A 的 nextReaction 不得串到 B 的回答
            try (var exec = TraceExecution.start(recorder, "sub-isolated", "TEAM", "model", temp, "子代理隔离测试")) {
                TraceExecution.subagent("worker-A", () -> {
                    try {
                        TraceExecution.stream((m, t, l, c) -> new ChatResponse("A 的独立结论", new TokenUsage(2, 1, true)),
                                List.of(ChatMessage.user("A 任务")), List.of(), d -> {}, new CancellationToken());
                    } catch (Exception e) { throw new RuntimeException(e); }
                    return "ok";
                });
                TraceExecution.subagent("worker-B", () -> {
                    try {
                        TraceExecution.stream((m, t, l, c) -> new ChatResponse("B 的独立结论", new TokenUsage(2, 1, true)),
                                List.of(ChatMessage.user("B 任务")), List.of(), d -> {}, new CancellationToken());
                    } catch (Exception e) { throw new RuntimeException(e); }
                    return "ok";
                });
                exec.finish(new RunResult("sub-isolated", RunStatus.COMPLETED, "全部完成", "", 2, new TokenUsage(4, 2, true)));
            }
            var stepA = store.getStepDetail("sub-isolated", 1, false).orElseThrow();
            assertEquals("A 的独立结论", stepA.nextReaction());
            assertFalse(stepA.nextReaction().contains("B 的独立结论"));
        }
    }
    private static void assertNested(TraceRunDetail detail) {
        Map<String,TraceSpan> spans = new HashMap<>(); detail.spans().forEach(s -> spans.put(s.spanId(), s));
        assertTrue(detail.spans().stream().anyMatch(s -> s.kind().equals("SUBAGENT")));
        for (var llm : detail.spans().stream().filter(s -> s.kind().equals("LLM")).toList()) {
            var iteration = spans.get(llm.parentSpanId()); assertNotNull(iteration);
            var parent = spans.get(iteration.parentSpanId()); assertNotNull(parent); assertEquals("SUBAGENT", parent.kind());
        }
    }
}
