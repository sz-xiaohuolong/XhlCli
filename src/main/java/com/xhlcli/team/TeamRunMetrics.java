package com.xhlcli.team;

import com.xhlcli.model.RunStatus;
import com.xhlcli.model.TokenUsage;

public record TeamRunMetrics(
        String runId, RunStatus status, int workerPoolSize, long wallClockMs,
        RoleMetrics planner, RoleMetrics worker, RoleMetrics reviewer,
        int totalSteps, int completedSteps, int failedSteps, int skippedSteps,
        int retryCount, int replanCount) {

    public record RoleMetrics(int calls, TokenUsage usage, long durationMs) {
        public static RoleMetrics empty() {
            return new RoleMetrics(0, new TokenUsage(0, 0, true), 0);
        }

        public RoleMetrics combine(RoleMetrics other) {
            TokenUsage combined = usage.known() && other.usage.known()
                    ? new TokenUsage(usage.inputTokens() + other.usage.inputTokens(),
                            usage.outputTokens() + other.usage.outputTokens(), true)
                    : TokenUsage.unknown();
            return new RoleMetrics(calls + other.calls(), combined, durationMs + other.durationMs());
        }
    }

    public int totalLlmCalls() {
        return planner.calls() + worker.calls() + reviewer.calls();
    }

    public TokenUsage totalUsage() {
        if (totalLlmCalls() == 0) return TokenUsage.unknown();
        RoleMetrics total = RoleMetrics.empty();
        for (RoleMetrics role : new RoleMetrics[]{planner, worker, reviewer}) {
            if (role.calls() > 0) total = total.combine(role);
        }
        return total.usage();
    }
}
