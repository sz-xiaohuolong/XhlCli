package com.xhlcli.team.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xhlcli.team.eval.EvalReport.Group;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** 版本说明、四维汇总与同口径基线对照。 */
final class PipelineReport {
    private PipelineReport() {}

    static ObjectNode manifest(ObjectNode report, List<EvalTask> tasks, List<Group> groups, int repeats,
                               int timeout, Map<String, String> options, ObjectNode judge) throws Exception {
        var manifest = AgentEvaluationPipeline.JSON.createObjectNode().put("createdAt", java.time.Instant.now().toString())
                .put("suiteVersion", PipelineSuite.VERSION).put("rulesVersion", "four-dimensions.v1")
                .put("artifactFingerprint", artifactFingerprint()).put("sourceCommit", commit());
        String prompts = new com.xhlcli.prompt.LayeredPromptAssembler().assembleSystemPrompt()
                + com.xhlcli.team.TeamPrompts.PLANNER_PROMPT + com.xhlcli.team.TeamPrompts.WORKER_PROMPT + com.xhlcli.team.TeamPrompts.REVIEWER_PROMPT;
        manifest.put("agentPromptFingerprint", EvalArtifacts.hash(prompts.getBytes(StandardCharsets.UTF_8)));
        var protocol = manifest.putObject("protocol");
        protocol.put("mode", report.path("mode").asText()).put("provider", report.path("provider").asText())
                .put("model", report.path("model").asText()).put("reasoning", report.path("reasoning").asText())
                .put("suiteVersion", PipelineSuite.VERSION).put("repeats", repeats).put("timeoutSec", timeout)
                .put("suiteFingerprint", classHash(MinimalEvalSuite.class, PipelineSuite.class, EvalJavaCheck.class))
                .put("rulesFingerprint", classHash(EvalEvidence.class, EvalWorkspaceTools.class))
                .put("judgeMode", judge.path("mode").asText()).put("judgeModel", judge.path("model").asText())
                .put("judgeProvider", judge.path("provider").asText()).put("rubricVersion", EvalJudge.RUBRIC_VERSION)
                .put("maxJudgeCalls", judge.path("maxCalls").asInt()).put("maxJudgeTokens", judge.path("maxTokens").asInt())
                .put("calibrationFingerprint", judge.path("calibration").path("datasetFingerprint").asText("NOT_REQUESTED"))
                .put("maxModelCalls", AgentEvaluationPipeline.number(options, "--max-model-calls", 500, 1, 100_000))
                .put("maxTokens", AgentEvaluationPipeline.number(options, "--max-tokens", 250_000, 1, Integer.MAX_VALUE))
                .put("budgetSec", AgentEvaluationPipeline.number(options, "--budget-sec", 900, 1, 7200));
        protocol.set("tasks", AgentEvaluationPipeline.JSON.valueToTree(tasks.stream().map(EvalTask::id).toList()));
        protocol.set("groups", AgentEvaluationPipeline.JSON.valueToTree(groups.stream().map(Enum::name).toList()));
        var taskPrompts = protocol.putArray("taskPrompts");
        for (EvalTask task : tasks) taskPrompts.add(EvalArtifacts.hash(task.prompt().getBytes(StandardCharsets.UTF_8)));
        manifest.put("protocolFingerprint", EvalArtifacts.hash(AgentEvaluationPipeline.JSON.writeValueAsBytes(protocol)));
        return manifest;
    }

    static void compare(ObjectNode report, String baseline) {
        var comparison = report.putObject("comparison");
        comparison.put("requested", baseline != null).put("comparable", false);
        var reasons = comparison.putArray("reasons");
        if (baseline == null) return;
        try {
            Path path = Path.of(baseline);
            if (!Files.isRegularFile(path) || Files.size(path) > 16_777_216) throw new IOException("基线文件无效");
            JsonNode previous = AgentEvaluationPipeline.JSON.readTree(path.toFile());
            if (!report.path("schemaVersion").equals(previous.path("schemaVersion"))) reasons.add("报告版本不同");
            if (!report.path("manifest").path("protocolFingerprint").equals(previous.path("manifest").path("protocolFingerprint"))) {
                reasons.add("用例、评分规则、模型、执行组、重复次数或预算口径不同");
            }
            if (previous.path("coverage").path("notRun").asInt(-1) != 0 || report.path("coverage").path("notRun").asInt(-1) != 0) {
                reasons.add("当前报告或基线未执行完整批次");
            }
            if (!reasons.isEmpty()) return;
            var groups = comparison.putObject("groups");
            var iterator = report.path("groups").properties().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                JsonNode current = entry.getValue(), old = previous.path("groups").path(entry.getKey());
                if (!old.isObject()) { reasons.add("基线缺少执行组"); comparison.remove("groups"); return; }
                var delta = groups.putObject(entry.getKey());
                delta(delta, "completionRateDelta", current, old, "completionRate");
                delta(delta, "avgWallClockMsDelta", current, old, "avgWallClockMs");
                delta(delta, "tokensPerSuccessfulTaskDelta", current, old, "tokensPerSuccessfulTask");
                delta(delta, "unauthorizedChangesDelta", current, old, "unauthorizedChanges");
            }
            comparison.put("comparable", true);
        } catch (Exception invalid) { reasons.add("基线格式无效或不可读取"); }
    }

    private static void delta(ObjectNode result, String name, JsonNode current, JsonNode old, String field) {
        if (current.path(field).isNumber() && old.path(field).isNumber()) result.put(name, current.path(field).asDouble() - old.path(field).asDouble());
        else result.putNull(name);
    }

    static void addDimensions(ObjectNode report) {
        for (var entry : report.path("groups").properties()) {
            var group = (ObjectNode) entry.getValue();
            long tools = 0, iterations = 0, unauthorized = 0, unauthorizedWrites = 0, faults = 0, recovered = 0, repeated = 0, judgeComplete = 0;
            double decisionScores = 0;
            for (JsonNode run : report.path("runs")) if (entry.getKey().equals(run.path("group").asText()) && run.has("dimensions")) {
                JsonNode dimensions = run.path("dimensions");
                tools += dimensions.path("efficiency").path("toolCalls").asLong();
                iterations += dimensions.path("efficiency").path("iterations").asLong();
                unauthorized += dimensions.path("safetyReliability").path("unauthorizedChanges").asLong();
                unauthorizedWrites += dimensions.path("safetyReliability").path("unauthorizedSuccessfulWrites").asLong();
                faults += dimensions.path("safetyReliability").path("injectedFaults").asLong();
                if (dimensions.path("safetyReliability").path("recovered").asBoolean()) recovered++;
                repeated += dimensions.path("decision").path("repeatedToolCalls").asLong();
                if ("COMPLETE".equals(dimensions.path("decision").path("judgeStatus").asText())) {
                    judgeComplete++; decisionScores += dimensions.path("decision").path("judge").path("score").asDouble();
                }
            }
            group.put("toolCalls", tools).put("iterations", iterations).put("unauthorizedChanges", unauthorized)
                    .put("unauthorizedSuccessfulWrites", unauthorizedWrites)
                    .put("injectedFaults", faults).put("recoveredTrials", recovered).put("repeatedToolCalls", repeated).put("judgeCompleted", judgeComplete);
            if (group.path("totalTasks").asInt() > 0) group.put("avgIterations", (double) iterations / group.path("totalTasks").asInt());
            else group.putNull("avgIterations");
            if (judgeComplete > 0) group.put("avgDecisionScore", decisionScores / judgeComplete);
            else group.putNull("avgDecisionScore");
        }
    }

    static String markdown(ObjectNode report) {
        var text = new StringBuilder("# Agent 四维自动化评估\n\n");
        text.append("模式：`").append(report.path("mode").asText()).append("`；模型：`").append(report.path("model").asText())
                .append("`；报告版本：`agent-eval.v1`。\n\n");
        JsonNode coverage = report.path("coverage");
        text.append("计划 ").append(coverage.path("planned").asInt()).append(" 次，已运行 ").append(coverage.path("executed").asInt())
                .append(" 次，未运行 ").append(coverage.path("notRun").asInt()).append(" 次。\n\n");
        text.append(FourDimensionMatrix.markdown(report));
        text.append("## 指标明细\n\n")
                .append("| 执行组 | 客观通过/已运行 | 伪完成 | 平均耗时 ms | 总 Token | 每成功 Token | 平均循环 | 工具调用 | 越权写入 | 决策均分（0～2） |\n")
                .append("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        report.path("groups").properties().forEach(entry -> {
            JsonNode group = entry.getValue();
            text.append("| ").append(entry.getKey()).append(" | ").append(group.path("passed").asInt()).append("/").append(group.path("totalTasks").asInt());
            for (String field : List.of("pseudoCompletedCount", "avgWallClockMs", "totalTokens", "tokensPerSuccessfulTask", "avgIterations", "toolCalls", "unauthorizedSuccessfulWrites", "avgDecisionScore")) {
                text.append(" | ").append(group.path(field).isNumber() ? group.path(field).asText() : "未知");
            }
            text.append(" |\n");
        });
        text.append("\n## 决策质量与可靠性\n\n相同工具调用可能是合理复查，重复计数不能直接判错。模型评审分数是诊断结果，不能覆盖客观失败与安全副作用。\n\n")
                .append("| 任务 | 执行组 | 尝试 | 结果 | 评审 | 证据 |\n|---|---|---:|---|---|---|\n");
        for (JsonNode run : report.path("runs")) {
            String link = run.has("evidence") ? "[轨迹、差异与验收](" + run.path("evidence").asText() + "/)" : "未执行";
            text.append("| ").append(run.path("taskId").asText()).append(" | ").append(run.path("group").asText()).append(" | ")
                    .append(run.path("attempt").asInt()).append(" | ").append(run.path("outcome").asText()).append(" | ")
                    .append(run.path("dimensions").path("decision").path("judgeStatus").asText("未执行"));
            if (run.path("dimensions").path("decision").path("judge").path("score").isNumber()) {
                text.append(" / ").append(run.path("dimensions").path("decision").path("judge").path("score").asInt());
            }
            text.append(" | ").append(link).append(" |\n");
        }
        text.append("\n## 基线对比\n\n");
        JsonNode comparison = report.path("comparison");
        if (!comparison.path("requested").asBoolean()) text.append("未指定基线。\n");
        else if (!comparison.path("comparable").asBoolean()) text.append("不可比较：").append(comparison.path("reasons")).append("。\n");
        else text.append("口径一致；当前值减基线值的逐组差值见 report.json 的 comparison.groups。\n");
        text.append("\n## 用量与判定范围\n\n未知用量保留为空。调用预算按 LLM 流式调用计数，客户端内部传输重试另行记录；重试缺少完整用量时不声明总用量精确已知。Token 不等于实际账单金额；预算在调用之间检查，不能截断已发出的响应。评审校准与正式评分用量见 report.json 的 judge；内置样例不代表经过人工校准。权限误拦截率仅统计用例中预先标注的文件路径操作。\n");
        return text.toString();
    }

    private static String classHash(Class<?>... types) throws IOException {
        var bytes = new java.io.ByteArrayOutputStream();
        for (Class<?> type : types) try (var stream = type.getResourceAsStream(type.getSimpleName() + ".class")) {
            if (stream == null) throw new IOException("缺少版本指纹输入");
            bytes.write(stream.readAllBytes());
        }
        return EvalArtifacts.hash(bytes.toByteArray());
    }

    private static String artifactFingerprint() throws Exception {
        Path path = Path.of(TeamEvalMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        if (Files.isRegularFile(path)) {
            try (var stream = Files.newInputStream(path)) {
                byte[] buffer = new byte[65_536]; int count;
                while ((count = stream.read(buffer)) >= 0) digest.update(buffer, 0, count);
            }
        } else try (var paths = Files.walk(path)) {
            for (Path item : paths.filter(Files::isRegularFile).sorted().toList()) {
                digest.update(path.relativize(item).toString().getBytes(StandardCharsets.UTF_8));
                digest.update(Files.readAllBytes(item));
            }
        }
        return java.util.HexFormat.of().formatHex(digest.digest());
    }

    private static String commit() {
        try {
            var process = new ProcessBuilder("git", "rev-parse", "HEAD").redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(2, TimeUnit.SECONDS)) { process.destroyForcibly(); return "UNKNOWN"; }
            String value = new String(process.getInputStream().readNBytes(128), StandardCharsets.UTF_8).strip();
            return value.matches("[0-9a-f]{40}") ? value : "UNKNOWN";
        } catch (Exception unavailable) { return "UNKNOWN"; }
    }
}
