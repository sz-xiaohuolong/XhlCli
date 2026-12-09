package com.xhlcli.trace;

import java.util.function.UnaryOperator;

public interface TraceRecorder {
    TraceRecorder NO_OP = new TraceRecorder() {};
    default void recordRun(TraceRun run) {}
    default void recordSpan(TraceSpan span, TracePayload payload) {}
    default String sessionId() { return null; }
    default String turnId() { return null; }
    default String sanitize(String text) { return text; }
    default TraceRecorder scoped(String sessionId, String turnId, UnaryOperator<String> redactor) {
        TraceRecorder delegate = this;
        return new TraceRecorder() {
            public void recordRun(TraceRun run) { delegate.recordRun(run); }
            public void recordSpan(TraceSpan span, TracePayload payload) { delegate.recordSpan(span, payload); }
            public String sessionId() { return sessionId; }
            public String turnId() { return turnId; }
            public String sanitize(String text) { return delegate.sanitize(redactor.apply(text)); }
        };
    }
}
