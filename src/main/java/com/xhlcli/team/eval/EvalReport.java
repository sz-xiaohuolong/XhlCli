package com.xhlcli.team.eval;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.model.RunStatus;
import com.xhlcli.model.TokenUsage;
import com.xhlcli.team.TeamRunMetrics;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

public record EvalReport(String mode, String provider, String model, String reasoning, List<Run> runs,
                         Map<Group, GroupSummary> groups, Double overallSpeedup, Double parallelBranchesSpeedup) {
    public enum Group { REACT_SINGLE, TEAM_SERIAL_1W, TEAM_PARALLEL_2W }

    public record Run(String taskId, String title, EvalTask.Category category, Group group, RunStatus runStatus,
                      boolean timedOut, boolean objectivePassed, String detail, long wallClockMs, int llmCalls,
                      TokenUsage usage, TeamRunMetrics teamMetrics) {
        @JsonProperty("totalTokens")
        public Long totalTokens() {
            return usage.known() ? (long) usage.inputTokens() + usage.outputTokens() : null;
        }
    }

    public record RoleSummary(long calls, long durationMs, Long inputTokens, Long outputTokens, Long totalTokens) {}

    public record GroupSummary(int totalTasks, int objectivePassed, double completionRate, int pseudoCompletedCount,
                               long totalLlmCalls, Long totalInputTokens, Long totalOutputTokens, Long totalTokens,
                               Double avgTokens, Double tokensPerSuccessfulTask,
                               long totalWallClockMs, double avgWallClockMs,
                               RoleSummary planner, RoleSummary worker, RoleSummary reviewer) {}

    public EvalReport {
        runs = List.copyOf(runs);
        var orderedGroups = new EnumMap<Group, GroupSummary>(Group.class);
        orderedGroups.putAll(groups);
        groups = java.util.Collections.unmodifiableMap(orderedGroups);
    }

    public static EvalReport summarize(String mode, String provider, String model, String reasoning, List<Run> runs) {
        var groups = new EnumMap<Group, GroupSummary>(Group.class);
        for (Group group : Group.values()) {
            groups.put(group, summarizeGroup(runs.stream().filter(run -> run.group() == group).toList()));
        }
        return new EvalReport(mode, provider, model, reasoning, runs, groups, speedup(runs),
                speedup(runs.stream().filter(run -> run.category() == EvalTask.Category.PARALLEL_BRANCHES).toList()));
    }

    private static GroupSummary summarizeGroup(List<Run> runs) {
        int total = runs.size();
        int passed = (int) runs.stream().filter(Run::objectivePassed).count();
        int pseudo = (int) runs.stream().filter(run -> run.runStatus() == RunStatus.COMPLETED && !run.objectivePassed()).count();
        boolean known = total > 0 && runs.stream().allMatch(run -> run.usage().known());
        Long input = known ? runs.stream().mapToLong(run -> run.usage().inputTokens()).sum() : null;
        Long output = known ? runs.stream().mapToLong(run -> run.usage().outputTokens()).sum() : null;
        Long tokens = known ? input + output : null;
        long wall = runs.stream().mapToLong(Run::wallClockMs).sum();
        var teamRuns = runs.stream().map(Run::teamMetrics).filter(java.util.Objects::nonNull).toList();
        return new GroupSummary(total, passed, total == 0 ? 0 : (double) passed / total, pseudo,
                runs.stream().mapToLong(Run::llmCalls).sum(), input, output, tokens,
                known ? (double) tokens / total : null, known && passed > 0 ? (double) tokens / passed : null,
                wall, total == 0 ? 0 : (double) wall / total,
                summarizeRole(teamRuns, TeamRunMetrics::planner), summarizeRole(teamRuns, TeamRunMetrics::worker),
                summarizeRole(teamRuns, TeamRunMetrics::reviewer));
    }

    private static RoleSummary summarizeRole(List<TeamRunMetrics> runs,
                                             Function<TeamRunMetrics, TeamRunMetrics.RoleMetrics> role) {
        var metrics = runs.stream().map(role).toList();
        if (metrics.isEmpty()) return null;
        long calls = metrics.stream().mapToLong(TeamRunMetrics.RoleMetrics::calls).sum();
        long duration = metrics.stream().mapToLong(TeamRunMetrics.RoleMetrics::durationMs).sum();
        if (metrics.stream().anyMatch(metric -> metric.calls() > 0 && !metric.usage().known())) {
            return new RoleSummary(calls, duration, null, null, null);
        }
        long input = metrics.stream().mapToLong(metric -> metric.usage().inputTokens()).sum();
        long output = metrics.stream().mapToLong(metric -> metric.usage().outputTokens()).sum();
        return new RoleSummary(calls, duration, input, output, input + output);
    }

    private static Double speedup(List<Run> runs) {
        long serial = runs.stream().filter(run -> run.group() == Group.TEAM_SERIAL_1W).mapToLong(Run::wallClockMs).sum();
        long parallel = runs.stream().filter(run -> run.group() == Group.TEAM_PARALLEL_2W).mapToLong(Run::wallClockMs).sum();
        return parallel > 0 && runs.stream().anyMatch(run -> run.group() == Group.TEAM_SERIAL_1W)
                ? (double) serial / parallel : null;
    }

    public void write(Path output) throws IOException {
        Files.createDirectories(output);
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(output.resolve("report.json").toFile(), this);
        Files.writeString(output.resolve("summary.md"), markdown());
    }

    private String markdown() {
        StringBuilder summary = new StringBuilder("# 多 Agent 最小评测\n\n");
        summary.append("模式 `").append(mode).append("`，服务 `").append(provider)
                .append("`，模型 `").append(model).append("`，推理配置 `").append(reasoning).append("`。\n\n");
        summary.append("""
                | 对照组 | 客观通过 | 自报完成但客观未通过 | 调用数 | 总 Token | 每题平均 Token | 每次成功 Token | 总耗时（ms） | 每题平均耗时（ms） |
                | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
                """);
        groups.forEach((group, value) -> summary.append(String.format(Locale.ROOT,
                "| %s | %d/%d（%.1f%%） | %d | %d | %s | %s | %s | %d | %s |%n",
                group, value.objectivePassed(), value.totalTasks(), 100 * value.completionRate(),
                value.pseudoCompletedCount(), value.totalLlmCalls(), display(value.totalTokens()),
                display(value.avgTokens()), display(value.tokensPerSuccessfulTask()), value.totalWallClockMs(),
                display(value.avgWallClockMs()))));
        summary.append("\n串行 Team 总耗时除以并行 Team 总耗时。全题集 ")
                .append(display(overallSpeedup)).append(" 倍，并行题 ").append(display(parallelBranchesSpeedup)).append(" 倍。\n");
        summary.append("""

                ## Team 各角色用量

                | 对照组 | 角色 | 调用数 | 输入 Token | 输出 Token | 总 Token | 模型调用累计耗时（ms） |
                | --- | --- | ---: | ---: | ---: | ---: | ---: |
                """);
        groups.forEach((group, value) -> {
            appendRole(summary, group, "Planner", value.planner());
            appendRole(summary, group, "Worker", value.worker());
            appendRole(summary, group, "Reviewer", value.reviewer());
        });
        summary.append("""

                ## 逐次结果

                | 任务 | 对照组 | 运行状态 | 客观验证 | LLM 调用 | Token | 耗时（ms） | 验证说明 |
                | --- | --- | --- | --- | ---: | ---: | ---: | --- |
                """);
        for (Run run : runs) {
            summary.append("| %s | %s | %s | %s | %d | %s | %d | %s |%n".formatted(
                    run.taskId(), run.group(), run.timedOut() ? run.runStatus() + "（超时）" : run.runStatus(),
                    run.objectivePassed() ? "通过" : "失败", run.llmCalls(), display(run.totalTokens()),
                    run.wallClockMs(), run.detail()));
        }
        return summary.toString();
    }

    private static void appendRole(StringBuilder summary, Group group, String role, RoleSummary value) {
        if (value == null) return;
        summary.append("| %s | %s | %d | %s | %s | %s | %d |%n".formatted(group, role, value.calls(),
                display(value.inputTokens()), display(value.outputTokens()), display(value.totalTokens()), value.durationMs()));
    }

    private static String display(Number value) {
        if (value == null) return "未知";
        if (value instanceof Double) return String.format(Locale.ROOT, "%.2f", value);
        return value.toString();
    }
}
