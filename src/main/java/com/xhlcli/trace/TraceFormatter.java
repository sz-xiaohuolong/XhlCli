package com.xhlcli.trace;

import java.util.*;

/** 分层展示事实；没有显式推理时不补写模型的思考。 */
public final class TraceFormatter {
    public static String formatList(List<TraceRun> runs) {
        if (runs.isEmpty()) return "暂无执行轨迹。";
        StringBuilder out = new StringBuilder("执行轨迹\n");
        for (var run : runs) out.append(run.runId()).append(" | ").append(run.mode()).append(" | ").append(run.status())
                .append(" | ").append(run.durationMs()).append(" ms | ").append(usage(run.inputTokens(), run.outputTokens(), run.tokensKnown()))
                .append(" | ").append(shortText(run.goalSummary(), 100)).append('\n');
        return out.toString();
    }
    public static String formatRunTimeline(TraceRunDetail detail) {
        var run = detail.run();
        StringBuilder out = new StringBuilder("执行轨迹 " + run.runId() + "\n" + run.mode() + " · " + run.status()
                + " · " + run.durationMs() + " ms · " + usage(run.inputTokens(), run.outputTokens(), run.tokensKnown()) + "\n");
        for (var step : detail.steps()) out.append("步骤 ").append(step.stepNumber()).append(" · ").append(step.status())
                .append(" · ").append(step.durationMs()).append(" ms · TTFT ").append(step.ttftMs() < 0 ? "未知" : step.ttftMs() + " ms")
                .append(" · 工具 ").append(step.toolCount()).append('\n');
        Map<String,TraceSpan> index = new HashMap<>(); detail.spans().forEach(s -> index.put(s.spanId(), s));
        for (var span : detail.spans()) {
            int depth = 0; String parent = span.parentSpanId(); Set<String> seen = new HashSet<>();
            while (parent != null && seen.add(parent) && index.containsKey(parent) && depth < 12) { depth++; parent = index.get(parent).parentSpanId(); }
            out.append("  ".repeat(depth)).append(span.kind()).append(" ").append(span.name()).append(" · ")
                    .append(span.status()).append(" · ").append(span.durationMs()).append(" ms\n");
        }
        if (run.errorSummary() != null && !run.errorSummary().isBlank()) out.append("原因：").append(run.errorSummary()).append('\n');
        return out.toString();
    }
    public static String formatStepDetail(TraceStepDetail step) { return formatStepDetail(step, false, false); }
    public static String formatStepDetail(TraceStepDetail step, boolean raw, boolean prompt) {
        StringBuilder out = new StringBuilder(step.title() + " · " + step.status() + " · " + step.durationMs() + " ms\n\n");
        var c = step.context(); var d = step.decision();
        out.append("1. 输入上下文\n消息 ").append(c.messageCount()).append(" 条，估算 ").append(c.estimatedTokens())
                .append(" Token，占用 ").append(String.format(Locale.ROOT, "%.1f%%", c.usageRatio()*100))
                .append("，校准系数 ").append(c.calibrationFactor()).append("，召回记忆 ").append(c.recalledMemoryCount())
                .append(" 条\n压缩：").append(c.compactionStatus()).append(" ").append(Objects.toString(c.compactionDetail(), "")).append('\n');
        if (prompt) c.messageDigests().forEach(text -> out.append(text).append('\n'));
        else out.append("输入正文已折叠，使用 --prompt 查看有界脱敏摘要。\n");
        out.append("\n2. 模型输出与决策\n");
        if (!d.hasReasoning()) out.append("该模型未返回显式思考内容，以下展示输入上下文、模型输出与工具调用参数\n");
        else out.append(d.reasoningContent()).append('\n');
        out.append(Objects.toString(d.assistantText(), "")).append('\n');
        d.toolCalls().forEach(call -> out.append(call.name()).append(" ").append(call.argumentsJson()).append('\n'));
        out.append("\n3. 工具执行与返回\n");
        for (var observation : step.observations()) {
            out.append(observation.toolName()).append(" · ").append(observation.status()).append(" · ").append(observation.durationMs())
                    .append(" ms · 审批：").append(observation.approver()).append('\n')
                    .append("参数：").append(observation.argumentsJson()).append('\n')
                    .append("策略原因：").append(Objects.toString(observation.policyReason(), "")).append('\n')
                    .append(raw ? Objects.toString(observation.rawOutput(), "") : shortText(observation.summary(), 500)).append('\n');
            if (!raw) out.append("原始输出已折叠，使用 --raw 查看。\n");
            if (observation.truncated()) out.append("存档已截断；原始长度 ").append(observation.originalChars()).append(" 字符。\n");
        }
        out.append("\n4. 下一步动作\n").append(Objects.toString(step.nextReaction(), "")); return out.toString();
    }
    private static String usage(int input, int output, boolean known) { return known ? "Token " + input + "/" + output : "Token 未知"; }
    private static String shortText(String text, int max) { if (text == null) return ""; return text.length() <= max ? text : text.substring(0, max) + "…"; }
}
