package com.xhlcli.reflexion;

public record ReflexionStats(long submitted, long skipped, long reflected, long failed, long injected,
                             int pending, long dropped, String lastSummary) {}
