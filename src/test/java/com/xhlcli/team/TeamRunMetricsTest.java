package com.xhlcli.team;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.llm.CancellationToken;
import com.xhlcli.llm.LlmClient;
import com.xhlcli.llm.LlmErrorType;
import com.xhlcli.llm.LlmException;
import com.xhlcli.model.ChatResponse;
import com.xhlcli.model.RunStatus;
import com.xhlcli.model.TokenUsage;
import com.xhlcli.model.ToolCall;
import com.xhlcli.model.ToolResult;
import com.xhlcli.model.ToolResultStatus;
import com.xhlcli.team.TeamRunMetrics.RoleMetrics;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.xhlcli.team.TeamReplanningTest.plan;
import static com.xhlcli.team.TeamReplanningTest.revised;
import static com.xhlcli.team.TeamReplanningTest.step;
import static org.junit.jupiter.api.Assertions.*;

class TeamRunMetricsTest {
    private static final TokenUsage KNOWN = new TokenUsage(10, 3, true);
    private static final String APPROVED = "{\"approved\":true,\"summary\":\"通过\",\"issues\":[]}";
    private static final String REJECTED = "{\"approved\":false,\"summary\":\"需要修改\",\"issues\":[\"方案有误\"]}";
    private static final PrintStream QUIET = new PrintStream(OutputStream.nullOutputStream());

    @Test
    void sumsKnownRolesAndIgnoresUnknownUsageFromRolesWithNoCalls() {
        var first = new RoleMetrics(1, KNOWN, 3);
        var second = new RoleMetrics(2, new TokenUsage(5, 6, true), 7);
        assertEquals(new RoleMetrics(3, new TokenUsage(15, 9, true), 10), first.combine(second));
        assertEquals(first, first.combine(RoleMetrics.empty()));
        var unknown = new RoleMetrics(1, TokenUsage.unknown(), 2);
        assertEquals(new RoleMetrics(2, TokenUsage.unknown(), 5), first.combine(unknown));
        assertEquals(KNOWN, metrics(first, new RoleMetrics(0, TokenUsage.unknown(), 0)).totalUsage());
        assertEquals(TokenUsage.unknown(), metrics(first, unknown).totalUsage());
        assertEquals(TokenUsage.unknown(), metrics(RoleMetrics.empty(), RoleMetrics.empty()).totalUsage());
    }

    @Test
    void subAgentAccountsForEachIterationAndResetsMetricsEvenIfAlreadyCancelled() {
        var calls = new AtomicInteger();
        var agent = new SubAgent("worker", TeamRole.WORKER, (messages, tools, listener, token) -> switch (calls.incrementAndGet()) {
            case 1, 3 -> new ChatResponse("", List.of(new ToolCall("read", "read_file", "{}")), KNOWN);
            case 2 -> new ChatResponse("已完成", KNOWN);
            default -> throw new LlmException(LlmErrorType.NETWORK, "连接失败", false, false);
        }, (call, token) -> new ToolResult(call.id(), call.name(), ToolResultStatus.SUCCESS, "已读取",
                new ObjectMapper().createObjectNode(), 0, false, 0, ""), List.of());
        var task = TeamMessage.task("test", "读取文件");
        assertEquals(TeamMessage.Type.RESULT, agent.execute(task, QUIET).type());
        assertEquals(2, agent.lastExecutionMetrics().calls());
        assertEquals(new TokenUsage(20, 6, true), agent.lastExecutionMetrics().usage());
        agent.clearHistory();
        assertEquals(2, agent.lastExecutionMetrics().calls());
        assertEquals(TeamMessage.Type.ERROR, agent.execute(task, QUIET).type());
        assertEquals(2, agent.lastExecutionMetrics().calls());
        assertEquals(TokenUsage.unknown(), agent.lastExecutionMetrics().usage());
        assertTrue(agent.lastExecutionMetrics().durationMs() >= 0);

        var cancellation = new CancellationToken();
        cancellation.cancel();
        assertEquals(TeamMessage.Type.ERROR, agent.execute(task, QUIET, cancellation).type());
        assertEquals(RoleMetrics.empty(), agent.lastExecutionMetrics());
    }

    @Test
    void countsRetriesFromAbandonedPlanAndReplanningAsAdditionalPlannerCall() {
        var responses = List.of(plan(step("first", "原方案", "[]")), "尝试一次", REJECTED,
                "尝试两次", REJECTED, revised(step("new", "新方案", "[]")), "修改完成", APPROVED);
        var callIndex = new AtomicInteger();
        LlmClient client = (m, t, s, c) -> new ChatResponse(responses.get(callIndex.getAndIncrement()), KNOWN);
        var team = new TeamOrchestrator(client, null, List.of(), null, QUIET, 1, 0);
        var result = team.run("完成任务", event -> {}, new CancellationToken());
        var metrics = team.lastRunMetrics();
        assertEquals(RunStatus.COMPLETED, result.status());
        assertEquals(result.runId(), metrics.runId());
        assertEquals(1, metrics.workerPoolSize());
        assertEquals(1, metrics.retryCount());
        assertEquals(1, metrics.replanCount());
        assertEquals(1, metrics.totalSteps());
        assertEquals(1, metrics.completedSteps());
        assertEquals(0, metrics.failedSteps());
        assertEquals(2, metrics.planner().calls());
        assertEquals(3, metrics.worker().calls());
        assertEquals(3, metrics.reviewer().calls());
        assertEquals(8, result.iterations());
        assertEquals(new TokenUsage(80, 24, true), result.usage());
        assertTrue(result.finalAnswer().contains("总 Token 104"));
    }

    @Test
    void workerCapacityLimitsConcurrencyAndCountsEachLocalReviewer() {
        for (int size : List.of(1, 2)) {
            var started = new CountDownLatch(size);
            var running = new AtomicInteger();
            var peak = new AtomicInteger();
            LlmClient client = (messages, tools, sink, cancel) -> {
                String role = messages.getFirst().content();
                if (TeamPrompts.PLANNER_PROMPT.equals(role)) {
                    return new ChatResponse(plan(step("a", "任务一", "[]"), step("b", "任务二", "[]")), KNOWN);
                }
                if (TeamPrompts.REVIEWER_PROMPT.equals(role)) return new ChatResponse(APPROVED, TokenUsage.unknown());
                peak.accumulateAndGet(running.incrementAndGet(), Math::max);
                started.countDown();
                try {
                    assertTrue(started.await(3, TimeUnit.SECONDS));
                    return new ChatResponse("任务完成", KNOWN);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                } finally {
                    running.decrementAndGet();
                }
            };
            var team = new TeamOrchestrator(client, null, List.of(), null, QUIET, 2, size);
            var result = team.run("两个独立任务", event -> {}, new CancellationToken());
            var metrics = team.lastRunMetrics();
            assertEquals(size, peak.get());
            assertEquals(RunStatus.COMPLETED, result.status());
            assertEquals(2, metrics.completedSteps());
            assertEquals(2, metrics.reviewer().calls());
            assertEquals(2, metrics.worker().calls());
            assertTrue(metrics.wallClockMs() >= 0);
            assertEquals(5, result.iterations());
            assertEquals(TokenUsage.unknown(), result.usage());
        }
    }

    @Test
    void retainsUsageOnPlanningFailureAndCancellationThenRefreshesOnEmptyInput() {
        LlmClient client = (messages, tools, sink, token) -> {
            if (messages.getLast().content().contains("取消任务")) token.cancel();
            return new ChatResponse("无效计划", KNOWN);
        };
        var team = new TeamOrchestrator(client, null, List.of(), null, QUIET);
        assertEquals(2, team.getWorkers().size());
        var invalid = team.run("无效计划", event -> {}, new CancellationToken());
        assertEquals(RunStatus.FAILED, invalid.status());
        assertEquals(1, invalid.iterations());
        assertEquals(KNOWN, invalid.usage());
        var canceled = team.run("取消任务", event -> {}, new CancellationToken());
        assertEquals(RunStatus.CANCELED, canceled.status());
        assertEquals(1, canceled.iterations());
        assertEquals(KNOWN, canceled.usage());
        var empty = team.run(" ", event -> {}, new CancellationToken());
        assertEquals(empty.runId(), team.lastRunMetrics().runId());
        assertEquals(0, empty.iterations());
        assertEquals(TokenUsage.unknown(), empty.usage());
    }

    private static TeamRunMetrics metrics(RoleMetrics planner, RoleMetrics worker) {
        return new TeamRunMetrics("test", RunStatus.COMPLETED, 2, 0, planner, worker, RoleMetrics.empty(),
                0, 0, 0, 0, 0, 0);
    }
}
