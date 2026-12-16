package com.xhlcli.trace;

import java.util.List;

public record TraceStepDetail(String runId, int stepNumber, String title, String status, long durationMs,
        long ttftMs, int inputTokens, int outputTokens, boolean tokensKnown, ContextView context,
        DecisionView decision, List<ObservationView> observations, String nextReaction) {
    public record ContextView(int messageCount, int estimatedTokens, double usageRatio, double calibrationFactor,
            int recalledMemoryCount, String compactionStatus, String compactionDetail, List<String> messageDigests,
            List<String> reflexionEpisodeIds, int reflexionTokens) {
        public ContextView(int messageCount, int estimatedTokens, double usageRatio, double calibrationFactor,
                int recalledMemoryCount, String compactionStatus, String compactionDetail, List<String> messageDigests) {
            this(messageCount, estimatedTokens, usageRatio, calibrationFactor, recalledMemoryCount,
                    compactionStatus, compactionDetail, messageDigests, List.of(), 0);
        }
    }
    public record DecisionView(boolean hasReasoning, String reasoningContent, String assistantText,
            List<TracePayload.ToolCallDigest> toolCalls) {}
    public record ObservationView(String spanId, String toolCallId, String toolName, String status, long durationMs,
            String approver, String policyReason, String argumentsJson, String summary, String rawOutput,
            boolean truncated, int originalChars) {}
}
