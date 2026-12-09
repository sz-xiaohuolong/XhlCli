package com.xhlcli.trace;

public record TraceRun(
        String runId,
        String sessionId,
        String turnId,
        String mode,
        String model,
        String workspace,
        String goalSummary,
        String status,
        String startedAt,
        String finishedAt,
        long durationMs,
        int inputTokens,
        int outputTokens,
        boolean tokensKnown,
        int iterations,
        int toolCallCount,
        String errorSummary) {}
