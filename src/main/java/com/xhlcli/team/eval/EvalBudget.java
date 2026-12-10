package com.xhlcli.team.eval;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xhlcli.llm.*;
import com.xhlcli.model.*;
import com.xhlcli.team.TeamPrompts;
import com.xhlcli.team.TeamRunMetrics;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** 限制 LLM 流式调用；被预算拒绝的尝试不冒充实际调用，传输重试另行记录。 */
final class EvalBudget {
    private final int maxCalls, maxTokens;
    private final long deadline;
    private int issued, finished;
    private long input, output;
    private boolean known = true;
    private int transportRetries;
    private String reason = "";

    EvalBudget(Map<String, String> options) {
        maxCalls = AgentEvaluationPipeline.number(options, "--max-model-calls", 500, 1, 100_000);
        maxTokens = AgentEvaluationPipeline.number(options, "--max-tokens", 250_000, 1, Integer.MAX_VALUE);
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(AgentEvaluationPipeline.number(options, "--budget-sec", 900, 1, 7200));
    }

    synchronized boolean mayStart() {
        if (!reason.isEmpty()) return false;
        if (System.nanoTime() >= deadline) reason = "TIME_BUDGET";
        else if (issued >= maxCalls) reason = "CALL_BUDGET";
        else if (input + output >= maxTokens) reason = "TOKEN_BUDGET";
        return reason.isEmpty();
    }

    private synchronized void issue() throws LlmException {
        if (!mayStart()) throw new LlmException(LlmErrorType.CANCELLED, "评估预算耗尽", false, false);
        issued++;
    }

    private synchronized void record(TokenUsage usage, int retries) {
        finished++;
        transportRetries += retries;
        known &= usage.known() && retries == 0;
        input += usage.inputTokens(); output += usage.outputTokens();
    }

    long deadline() { return deadline; }
    Duration timeout(int perRunSeconds) { return Duration.ofNanos(Math.max(1, Math.min(TimeUnit.SECONDS.toNanos(perRunSeconds), deadline - System.nanoTime()))); }
    MeteredClient meter(LlmClient client) { return new MeteredClient(client); }

    synchronized ObjectNode summary() {
        var value = AgentEvaluationPipeline.JSON.createObjectNode().put("issuedCalls", issued).put("maxModelCalls", maxCalls)
                .put("maxTokens", maxTokens).put("stopReason", reason).put("known", known && issued == finished)
                .put("knownTokenSubtotal", input + output).put("tokenLimitIsBetweenCalls", true)
                .put("countingUnit", "LLM_STREAM_CALL").put("transportRetries", transportRetries);
        if (known && issued == finished) value.put("totalTokens", input + output); else value.putNull("totalTokens");
        return value;
    }

    final class MeteredClient implements LlmClient {
        private final LlmClient delegate;
        private int calls, complete;
        private long inputs, outputs;
        private boolean usageKnown = true;
        private final java.util.List<String> environmentErrors = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final Map<String, TeamRunMetrics.RoleMetrics> roles = new java.util.HashMap<>();
        private volatile boolean denied;
        MeteredClient(LlmClient delegate) { this.delegate = delegate; }
        @Override public String providerName() { return delegate.providerName(); }
        @Override public String modelName() { return delegate.modelName(); }
        @Override public ModelCapabilities capabilities() { return delegate.capabilities(); }

        @Override public ChatResponse stream(List<ChatMessage> messages, List<ToolDefinition> tools,
                                              StreamListener listener, CancellationToken token) throws LlmException {
            try { issue(); }
            catch (LlmException limited) { denied = true; throw limited; }
            synchronized (this) { calls++; }
            long started = System.nanoTime();
            TokenUsage usage = TokenUsage.unknown();
            var retries = new java.util.concurrent.atomic.AtomicInteger();
            try (var scope = EvalTransport.observe(retries::incrementAndGet)) {
                ChatResponse response = delegate.stream(messages, tools, listener, token);
                usage = response.usage();
                return response;
            } catch (LlmException failure) {
                if (Set.of(LlmErrorType.AUTHENTICATION, LlmErrorType.NETWORK, LlmErrorType.SERVER,
                        LlmErrorType.RATE_LIMIT, LlmErrorType.TIMEOUT, LlmErrorType.MISSING_CONFIGURATION).contains(failure.type())) {
                    environmentErrors.add(failure.type().name());
                }
                throw failure;
            } finally {
                record(usage, retries.get());
                String role = switch (messages.getFirst().content()) {
                    case TeamPrompts.PLANNER_PROMPT -> "planner";
                    case TeamPrompts.REVIEWER_PROMPT -> "reviewer";
                    default -> "worker";
                };
                synchronized (this) {
                    complete++; usageKnown &= usage.known() && retries.get() == 0; inputs += usage.inputTokens(); outputs += usage.outputTokens();
                    roles.merge(role, new TeamRunMetrics.RoleMetrics(1, retries.get() == 0 ? usage : TokenUsage.unknown(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)),
                            TeamRunMetrics.RoleMetrics::combine);
                }
            }
        }

        synchronized EvalReport.Run actual(EvalReport.Run value) {
            TokenUsage usage = calls == complete && usageKnown && inputs <= Integer.MAX_VALUE && outputs <= Integer.MAX_VALUE
                    ? new TokenUsage((int) inputs, (int) outputs, true) : TokenUsage.unknown();
            TeamRunMetrics team = value.teamMetrics();
            if (team != null) team = new TeamRunMetrics(team.runId(), team.status(), team.workerPoolSize(), team.wallClockMs(),
                    roles.getOrDefault("planner", TeamRunMetrics.RoleMetrics.empty()), roles.getOrDefault("worker", TeamRunMetrics.RoleMetrics.empty()),
                    roles.getOrDefault("reviewer", TeamRunMetrics.RoleMetrics.empty()), team.totalSteps(), team.completedSteps(), team.failedSteps(),
                    team.skippedSteps(), team.retryCount(), team.replanCount());
            return new EvalReport.Run(value.taskId(), value.title(), value.category(), value.group(), value.runStatus(), value.timedOut(),
                    value.objectivePassed(), value.detail(), value.wallClockMs(), calls, usage, team);
        }

        boolean budgetDenied() { return denied; }
        List<String> environmentErrors() { return List.copyOf(environmentErrors); }
    }
}
