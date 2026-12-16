package com.xhlcli.reflexion;

import java.util.List;

public record EvaluationVerdict(Outcome outcome, double score, boolean shouldReflect, List<String> signals, String summary) {
    public enum Outcome { SUCCESS, RECOVERED_WITH_DETOUR, PARTIAL_FAILURE, FAILED, SKIPPED }
    public EvaluationVerdict { signals = List.copyOf(signals); summary = ReflexionText.safe(summary, 1000); }
}
