package com.xhlcli.team.eval;

import com.xhlcli.llm.DiagnosticSink;

/** 只观察重试事件，不保存任何供应商诊断正文或凭据。 */
final class EvalTransport {
    private static final ThreadLocal<Runnable> RETRY = new ThreadLocal<>();
    static final DiagnosticSink DIAGNOSTICS = (event, ignored) -> {
        Runnable observer = RETRY.get();
        if (observer != null && "request.retry".equals(event)) observer.run();
    };
    private EvalTransport() {}
    interface Scope extends AutoCloseable { @Override void close(); }
    static Scope observe(Runnable observer) {
        Runnable previous = RETRY.get();
        RETRY.set(observer);
        return () -> { if (previous == null) RETRY.remove(); else RETRY.set(previous); };
    }
}
