package com.xhlcli.trace;

/** 显式捕获线程上下文，作用域退出时恢复原值，避免线程池复用造成串号。 */
public final class TraceContext {
    private static final ThreadLocal<Snapshot> LOCAL = new ThreadLocal<>();
    private TraceContext() {}
    public record Snapshot(String runId, String spanId, int iteration, TraceExecution execution,
                           Approval approval) {
        public Snapshot(String runId, String spanId, int iteration) {
            this(runId, spanId, iteration, null, new Approval());
        }
    }
    public static final class Approval {
        public String approver = "none";
        public String reason = "";
        public String rawOutput;
        public String argumentsJson;
    }
    public static Snapshot current() { return LOCAL.get(); }
    public static Snapshot capture() { return current(); }
    public static Scope restore(Snapshot snapshot) {
        Snapshot previous = LOCAL.get();
        if (snapshot == null) LOCAL.remove(); else LOCAL.set(snapshot);
        return () -> { if (previous == null) LOCAL.remove(); else LOCAL.set(previous); };
    }
    public static Scope withScope(String runId, String spanId, int iteration) {
        Snapshot prior = current();
        return restore(new Snapshot(runId, spanId, iteration, prior == null ? null : prior.execution(), new Approval()));
    }
    @FunctionalInterface public interface Scope extends AutoCloseable { @Override void close(); }
    public static void approval(String approver, String reason) {
        Snapshot value = current();
        if (value != null) { value.approval().approver = approver; value.approval().reason = reason; }
    }
}
