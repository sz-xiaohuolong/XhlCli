package com.xhlcli.trace;

public record TraceSpan(
        String spanId,
        String runId,
        String parentSpanId,
        long sequence,
        int iteration,
        String kind,
        String name,
        String status,
        String startedAt,
        long durationMs,
        long ttftMs,
        int inputTokens,
        int outputTokens,
        boolean tokensKnown,
        String summary,
        long payloadLine) {}
