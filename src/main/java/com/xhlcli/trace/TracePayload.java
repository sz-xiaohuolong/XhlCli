package com.xhlcli.trace;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TracePayload(String spanId, String runId, int iteration, String kind,
        int messageCount, int estimatedTokens, double usageRatio, double calibrationFactor,
        int recalledMemoryCount, String compactionStatus, String compactionDetail, List<String> messageDigests,
        boolean hasReasoning, String reasoningContent, String assistantText, List<ToolCallDigest> toolCalls,
        String toolCallId, String toolName, String argumentsJson, String toolStatus, String approver,
        String policyReason, String outputSummary, String rawOutput, boolean truncated, int originalChars,
        List<String> reflexionEpisodeIds, int reflexionTokens) {
    public TracePayload { reflexionEpisodeIds = reflexionEpisodeIds == null ? List.of() : List.copyOf(reflexionEpisodeIds); }
    public record ToolCallDigest(String id, String name, String argumentsJson) {}
}
