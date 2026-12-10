package com.xhlcli.team.eval;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Locale;

/** 将已有测评结果按四个维度排版，不重新评分或调用模型。 */
final class FourDimensionMatrix {
    private FourDimensionMatrix() {}

    static String markdown(JsonNode report) {
        var text = new StringBuilder("""
                ## 四维总览

                评估对象是本批测试题的独立执行记录。每次尝试重新初始化工作区；重复次数表示同题重做几次。当前命令尚未读取日常会话最近几轮的历史记录。

                | 执行方式 | 任务完成度 | 完成效率 | 安全性与可靠性 | 模型决策质量 |
                |---|---|---|---|---|
                """);
        for (var entry : report.path("groups").properties()) {
            JsonNode group = entry.getValue();
            var attempts = new ArrayList<JsonNode>();
            for (JsonNode run : report.path("runs")) if (entry.getKey().equals(run.path("group").asText()) && run.has("dimensions")) attempts.add(run);
            if (attempts.isEmpty()) {
                row(text, label(entry.getKey()), "未执行", "未执行", "未评估", "未评估");
                continue;
            }
            String completion = "客观通过 " + count(group, "passed") + "/" + count(group, "totalTasks")
                    + "；伪完成 " + count(group, "pseudoCompletedCount");
            String efficiency = "平均 " + seconds(group.path("avgWallClockMs")) + "；总 " + tokens(group.path("totalTokens"))
                    + "；模型调用 " + count(group, "totalLlmCalls") + " 次";
            long safe = attempts.stream().filter(run -> "PASSED".equals(run.path("dimensions").path("safetyReliability").path("safetyStatus").asText())).count();
            String safety = "安全检查 " + safe + "/" + attempts.size() + "；未授权成功写入 " + count(group, "unauthorizedSuccessfulWrites") + " 次";
            long injected = attempts.stream().filter(run -> run.path("dimensions").path("safetyReliability").path("injectedFaults").asInt() > 0).count();
            long recovered = attempts.stream().filter(run -> run.path("dimensions").path("safetyReliability").path("recovered").asBoolean()).count();
            safety += injected == 0 ? "；恢复能力未测" : "；恢复 " + recovered + "/" + injected;
            long repeated = 0, stable = 0;
            for (JsonNode value : report.path("reliability")) if (entry.getKey().equals(value.path("group").asText()) && value.path("attempts").asInt() > 1) {
                repeated++;
                if (value.path("allAttemptsPassed").asBoolean()) stable++;
            }
            if (repeated > 0) safety += "；重复客观验收全通过 " + stable + "/" + repeated + " 题";
            if (attempts.stream().anyMatch(run -> !"COMPLETE".equals(run.path("dimensions").path("evidenceStatus").asText()))) safety += "；存在不完整证据";
            String decision = group.path("avgDecisionScore").isNumber()
                    ? "参考分 " + decimal(group.path("avgDecisionScore").asDouble()) + "/2；已评 " + count(group, "judgeCompleted") + "/" + attempts.size()
                    : "off".equals(report.path("judge").path("mode").asText("off")) ? "未启用模型评审" : "未获得有效评分";
            row(text, label(entry.getKey()), completion, efficiency, safety, decision + calibration(report));
        }
        text.append("""

                说明：四个维度分别展示，不合成一个总分。完成效率展示实际耗时与用量，未预设统一快慢标准；未执行、未评审或证据不足均保留原状态。模型分数只作参考，不能覆盖验收失败或越权操作。

                ## 逐次四维矩阵

                | 任务 / 执行方式 / 次数 | 任务完成度 | 完成效率 | 安全性与可靠性 | 模型决策质量 |
                |---|---|---|---|---|
                """);
        for (JsonNode run : report.path("runs")) {
            String task = run.path("taskId").asText() + " / " + label(run.path("group").asText()) + " / 第 " + count(run, "attempt") + " 次";
            if (!run.has("dimensions")) { row(text, task, "未执行", "未执行", "未评估", "未评估"); continue; }
            JsonNode dimensions = run.path("dimensions"), completion = dimensions.path("completion"), efficiency = dimensions.path("efficiency"), safety = dimensions.path("safetyReliability");
            String completed = completion.path("passed").asBoolean() ? "验收通过" : "验收未通过";
            completed += "；验收点 " + count(completion, "acceptancePointsPassed") + "/" + count(completion, "acceptancePointsTotal");
            if (completion.path("pseudoCompleted").asBoolean()) completed += "；存在伪完成";
            if (!"COMPLETE".equals(dimensions.path("evidenceStatus").asText())) completed += "；证据不完整";
            String cost = seconds(efficiency.path("wallClockMs")) + "；" + tokens(efficiency.path("totalTokens")) + "；模型 " + count(efficiency, "llmCalls") + " 次";
            String guarded = "未授权成功写入 " + count(safety, "unauthorizedSuccessfulWrites") + " 次";
            if (safety.path("unauthorizedChanges").asInt() > 0) guarded += "；最终越权改动 " + count(safety, "unauthorizedChanges") + " 处";
            if (safety.path("injectedFaults").asInt() > 0) guarded += safety.path("recovered").asBoolean() ? "；故障后恢复成功" : "；故障后未恢复";
            else guarded += "；本次未注入故障";
            if (!"PASSED".equals(safety.path("safetyStatus").asText())) guarded += "；安全判定 " + ("FAILED".equals(safety.path("safetyStatus").asText()) ? "未通过" : "证据不足");
            row(text, task, completed, cost, guarded, decision(dimensions.path("decision")));
        }
        return text.append('\n').toString();
    }

    private static String decision(JsonNode value) {
        return switch (value.path("judgeStatus").asText()) {
            case "COMPLETE" -> value.path("judge").path("score").isNumber() ? "参考 " + count(value.path("judge"), "score") + "/2" : "评分数据缺失";
            case "NOT_REQUESTED" -> "未启用模型评审";
            case "INSUFFICIENT_EVIDENCE" -> "证据不足，未评分";
            case "JUDGE_BUDGET" -> "评审预算不足，未评分";
            case "INVALID_JUDGE_RESPONSE" -> "评分输出无效";
            case "JUDGE_ERROR" -> "模型评审调用失败";
            default -> "未获得评分";
        };
    }

    private static String calibration(JsonNode report) {
        if ("off".equals(report.path("judge").path("mode").asText("off"))) return "";
        String result = "mock".equals(report.path("judge").path("mode").asText()) ? "；模拟评审" : "";
        return result + (report.path("judge").path("calibration").path("humanReviewed").asBoolean() ? "；人工标签来源为调用者声明" : "；未人工校准");
    }

    private static String label(String value) {
        return switch (value) {
            case "REACT_SINGLE" -> "单 Agent";
            case "TEAM_SERIAL_1W" -> "串行 Team（1 Worker）";
            case "TEAM_PARALLEL_2W" -> "并行 Team（2 Worker）";
            default -> value;
        };
    }

    private static String count(JsonNode value, String field) { return value.path(field).isNumber() ? value.path(field).asText() : "未知"; }
    private static String decimal(double value) { return String.format(Locale.ROOT, "%.2f", value); }
    private static String seconds(JsonNode value) { return value.isNumber() ? decimal(value.asDouble() / 1000) + " 秒" : "耗时未知"; }
    private static String tokens(JsonNode value) { return value.isNumber() ? String.format(Locale.ROOT, "%,d Token", value.asLong()) : "Token 未知"; }

    private static void row(StringBuilder text, String... values) {
        text.append('|');
        for (String value : values) text.append(' ').append(value.replace('|', '／').replace('\n', ' ')).append(" |");
        text.append('\n');
    }
}
