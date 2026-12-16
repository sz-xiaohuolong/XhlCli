package com.xhlcli.reflexion;

import com.xhlcli.model.*;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

/** 不含原始大文件的脱敏执行快照。 */
public record ReflexionTrajectory(String runId, String workspace, String goal, RunStatus status,
        String stopReason, int iterations, List<ToolAttempt> toolAttempts, String finalAnswerSummary, Instant finishedAt) {
    public ReflexionTrajectory {
        runId = ReflexionText.safe(runId, 128); workspace = ReflexionText.safe(workspace, 4096);
        goal = ReflexionText.safe(goal, 1000); stopReason = ReflexionText.safe(stopReason, 200);
        toolAttempts = List.copyOf(toolAttempts.subList(Math.max(0, toolAttempts.size() - 20), toolAttempts.size()));
        finalAnswerSummary = ReflexionText.safe(finalAnswerSummary, 1000);
    }
    public record ToolAttempt(String toolName, String argumentsSummary, boolean success, boolean deniedByHitl,
                              String errorCode, Integer exitCode, String resultSummary) {
        private static final Pattern EXIT = Pattern.compile("(?i)exit(?:[ _]code)?\\s*[:=]?\\s*(-?\\d+)");
        public ToolAttempt {
            toolName = ReflexionText.safe(toolName, 128); argumentsSummary = ReflexionText.safe(argumentsSummary, 400);
            errorCode = ReflexionText.safe(errorCode, 100); resultSummary = ReflexionText.safe(resultSummary, 600);
        }
        public boolean failed() { return !success || (exitCode != null && exitCode != 0); }
        public static ToolAttempt from(ToolCall call, ToolResult result) {
            if (result == null) return new ToolAttempt(call.name(), call.argumentsJson(), false, false, "INTERNAL_ERROR", null, "工具未返回结果");
            var data = result.data();
            Integer exit = data.path("exitCode").canConvertToInt() ? data.path("exitCode").intValue() : null;
            if (exit == null && call.name().equals("execute_command")) {
                var match = EXIT.matcher(result.summary());
                if (match.find()) try { exit = Integer.valueOf(match.group(1)); }
                catch (NumberFormatException invalid) { exit = null; }
            }
            String code = data.path("errorCode").asText(result.status().name());
            boolean denied = code.equals("HITL_DENIED") || code.equals("APPROVAL_DENIED")
                    || result.summary().startsWith("[HITL] 操作已被用户拒绝") || result.summary().startsWith("[HITL] 操作已被跳过");
            return new ToolAttempt(call.name(), call.argumentsJson(), result.status() == ToolResultStatus.SUCCESS,
                    denied, code, exit, result.summary());
        }
    }
}
