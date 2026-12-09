package com.xhlcli.trace;

public record TraceStepSummary(
        int stepNumber,
        String title,
        String status,
        long durationMs,
        long ttftMs,
        int inputTokens,
        int outputTokens,
        boolean tokensKnown,
        int toolCount,
        String summary,
        java.util.List<TraceSpan> spans) {}
