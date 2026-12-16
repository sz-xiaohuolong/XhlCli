package com.xhlcli.reflexion;

import com.xhlcli.model.RunStatus;
import java.util.List;
import java.util.Set;
import static com.xhlcli.reflexion.EvaluationVerdict.Outcome.*;

public final class DeterministicTrajectoryEvaluator implements TrajectoryEvaluator {
    @Override public EvaluationVerdict evaluate(ReflexionTrajectory t) {
        if (t.status() == RunStatus.CANCELED || Set.of("INVALID_INPUT", "MODEL_UNSUPPORTED_TOOLS", "USER_CANCELED").contains(t.stopReason()))
            return verdict(SKIPPED, 1, false, List.of(), "用户取消或本轮不适用");
        var failures = t.toolAttempts().stream().filter(ReflexionTrajectory.ToolAttempt::failed).toList();
        boolean terminalFailure = t.status() == RunStatus.FAILED || t.status() == RunStatus.LIMIT_REACHED || t.stopReason().equals("TIMEOUT");
        // 审批拒绝造成的轮次或重复停止也跳过；独立超时、内部故障仍需反思。
        if ((!terminalFailure || Set.of("HITL_DENIED", "APPROVAL_DENIED", "REPETITION", "MAX_ITERATIONS").contains(t.stopReason()))
                && !failures.isEmpty() && failures.stream().allMatch(ReflexionTrajectory.ToolAttempt::deniedByHitl))
            return verdict(SKIPPED, 1, false, List.of(), "仅有人工审批拒绝");
        var relevant = failures.stream().filter(a -> !a.deniedByHitl()).toList();
        var signals = relevant.stream().map(a -> a.toolName() + ": " + a.errorCode()
                + (a.exitCode() == null ? "" : " exitCode=" + a.exitCode()) + " " + a.resultSummary()).toList();
        if (terminalFailure) return verdict(FAILED, 0, true, signals.isEmpty() ? List.of(t.stopReason()) : signals, "执行未完成：" + t.stopReason());
        if (t.status() == RunStatus.COMPLETED && !relevant.isEmpty()) {
            // 按工具追踪恢复情况，其他工具成功不能掩盖此前工具的未恢复失败。
            boolean unresolved = relevant.stream().anyMatch(f -> {
                int last = -1;
                for (int i = 0; i < t.toolAttempts().size(); i++) if (t.toolAttempts().get(i).toolName().equals(f.toolName())) last = i;
                return last >= 0 && t.toolAttempts().get(last).failed();
            });
            if (unresolved) return verdict(PARTIAL_FAILURE, .4, true, signals, "工具失败尚未复验通过");
            if (relevant.size() >= 2) return verdict(RECOVERED_WITH_DETOUR, .7, true, signals, "多次踩坑后恢复");
        }
        return verdict(SUCCESS, 1, false, List.of(), "正常完成");
    }
    private static EvaluationVerdict verdict(EvaluationVerdict.Outcome outcome, double score, boolean reflect, List<String> signals, String summary) {
        return new EvaluationVerdict(outcome, score, reflect, signals, summary);
    }
}
