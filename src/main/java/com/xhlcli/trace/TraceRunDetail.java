package com.xhlcli.trace;

public record TraceRunDetail(
        TraceRun run,
        java.util.List<TraceSpan> spans,
        java.util.List<TraceStepSummary> steps) {}
