package com.xhlcli.trace;

import java.util.Objects;

public final class DefaultTraceRecorder implements TraceRecorder {
    private final TraceStore store;
    public DefaultTraceRecorder(TraceStore store) { this.store = Objects.requireNonNull(store); }
    @Override public void recordRun(TraceRun run) { store.recordRun(run); }
    @Override public void recordSpan(TraceSpan span, TracePayload payload) { store.recordSpan(span, payload); }
}
