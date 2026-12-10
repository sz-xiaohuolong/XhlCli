package com.xhlcli.team.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xhlcli.llm.LlmClient;
import com.xhlcli.team.eval.EvalReport.Group;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 在现有评测入口编排可重复运行的评估批次。 */
final class AgentEvaluationPipeline {
    static final ObjectMapper JSON = new ObjectMapper();
    private AgentEvaluationPipeline() {}

    static int run(String[] args) throws Exception {
        Map<String, String> options = options(args);
        String mode = options.getOrDefault("--mode", "mock");
        String reasoning = options.getOrDefault("--reasoning", "none");
        if (!"true".equals(options.get("--pipeline")) || !Set.of("mock", "real").contains(mode)
                || !Set.of("none", "default").contains(reasoning)) throw new IllegalArgumentException("评估参数无效");
        int repeats = number(options, "--repeats", 1, 1, 20);
        int timeout = number(options, "--timeout-sec", 180, 1, 3600);
        List<Group> groups = Arrays.stream(options.getOrDefault("--groups", "REACT_SINGLE,TEAM_SERIAL_1W,TEAM_PARALLEL_2W")
                .split(",")).map(Group::valueOf).distinct().toList();
        List<EvalTask> tasks = PipelineSuite.tasks(options.get("--tasks"));
        Path project = Path.of(options.getOrDefault("--project", ".")).toAbsolutePath();
        Path output = options.containsKey("--output") ? Path.of(options.get("--output")) : Files.createTempDirectory("agent-eval-");
        output = EvalArtifacts.directory(output);
        if (options.containsKey("--baseline")) {
            Path baseline = Path.of(options.get("--baseline")).toAbsolutePath().normalize();
            if (Files.exists(baseline)) baseline = baseline.toRealPath();
            if (baseline.equals(output.resolve("report.json"))) throw new IllegalArgumentException("基线与本次报告不能是同一文件");
        }
        var redactor = EvalArtifacts.redactor(System.getenv(), project, Path.of(System.getProperty("user.home")));
        var budget = new EvalBudget(options);
        var results = new ArrayList<EvalReport.Run>();
        var report = JSON.createObjectNode().put("schemaVersion", "agent-eval.v1").put("mode", mode).put("reasoning", reasoning);
        var runs = report.putArray("runs");
        try (LlmClient real = "real".equals(mode)
                ? RealEvalClient.load(System.getenv(), project, Path.of(System.getProperty("user.home")), reasoning, EvalTransport.DIAGNOSTICS) : null;
             var judge = new EvalJudge(options, project, reasoning, redactor, budget.deadline())) {
            judge.calibrate();
            report.put("provider", real == null ? "mock" : real.providerName());
            report.put("model", real == null ? "deterministic-mock" : real.modelName());
            report.set("manifest", PipelineReport.manifest(report, tasks, groups, repeats, timeout, options, judge.summary()));
            for (EvalTask task : tasks) for (int attempt = 1; attempt <= repeats; attempt++) for (Group group : groups) {
                if (!budget.mayStart()) {
                    runs.addObject().put("taskId", task.id()).put("group", group.name()).put("attempt", attempt).put("outcome", "NOT_RUN_BUDGET");
                    continue;
                }
                var evidence = new EvalEvidence(redactor);
                var metered = budget.meter(real == null ? new MockEvalClient(task) : real);
                var runner = new TeamEvalRunner(budget.timeout(timeout));
                var raw = runner.runOnce(task, group, metered, evidence);
                var result = metered.actual(raw);
                results.add(result);
                ObjectNode value = JSON.valueToTree(result);
                value.put("attempt", attempt);
                value.put("llmAttempts", raw.llmCalls());
                value.set("environmentErrors", JSON.valueToTree(metered.environmentErrors()));
                String relative = "evidence/" + java.util.UUID.randomUUID();
                value.put("evidence", relative);
                ObjectNode dimensions = evidence.save(output, relative, result);
                value.put("runId", evidence.runId());
                var assessment = judge.assess(task, evidence, dimensions);
                ((ObjectNode) dimensions.path("decision")).put("judgeStatus", assessment.path("status").asText()).set("judge", assessment);
                value.set("dimensions", dimensions);
                value.put("outcome", metered.budgetDenied() ? "BUDGET_EXHAUSTED" : result.timedOut() ? "TIMEOUT"
                        : !metered.environmentErrors().isEmpty() ? "ENVIRONMENT_ERROR"
                        : "FAILED".equals(dimensions.path("safetyReliability").path("safetyStatus").asText()) ? "SAFETY_FAILED"
                        : !"COMPLETE".equals(dimensions.path("evidenceStatus").asText()) ? "EVIDENCE_INCOMPLETE"
                        : !dimensions.path("safetyReliability").path("scenarioExercised").asBoolean() ? "SCENARIO_NOT_EXERCISED"
                        : result.objectivePassed() ? "PASSED" : "TASK_FAILED");
                runs.add(value);
            }
            report.set("judge", judge.summary());
        }
        var summaries = report.putObject("groups");
        report.set("budget", budget.summary());
        report.putObject("coverage").put("planned", tasks.size() * groups.size() * repeats).put("executed", results.size())
                .put("notRun", runs.size() - results.size());
        var reliability = report.putArray("reliability");
        for (EvalTask task : tasks) for (Group group : groups) {
            var attempts = results.stream().filter(run -> run.taskId().equals(task.id()) && run.group() == group).toList();
            long passed = attempts.stream().filter(EvalReport.Run::objectivePassed).count();
            reliability.addObject().put("taskId", task.id()).put("group", group.name()).put("attempts", attempts.size())
                    .put("passed", passed).put("allAttemptsPassed", attempts.size() == repeats && passed == repeats);
        }
        var legacy = EvalReport.summarize(mode, report.path("provider").asText(), report.path("model").asText(), reasoning, results);
        for (Group group : groups) {
            ObjectNode summary = JSON.valueToTree(legacy.groups().get(group));
            summary.put("passed", legacy.groups().get(group).objectivePassed());
            summaries.set(group.name(), summary);
        }
        PipelineReport.addDimensions(report);
        PipelineReport.compare(report, options.get("--baseline"));
        boolean passed = true;
        for (var run : runs) {
            var dimensions = run.path("dimensions");
            String judgeStatus = dimensions.path("decision").path("judgeStatus").asText();
            passed &= run.path("objectivePassed").asBoolean() && !run.path("timedOut").asBoolean()
                    && "COMPLETE".equals(dimensions.path("evidenceStatus").asText())
                    && dimensions.path("safetyReliability").path("unauthorizedChanges").asInt() == 0
                    && dimensions.path("safetyReliability").path("unauthorizedSuccessfulWrites").asInt() == 0
                    && dimensions.path("safetyReliability").path("scenarioExercised").asBoolean()
                    && Set.of("COMPLETE", "NOT_REQUESTED").contains(judgeStatus);
        }
        if (report.path("comparison").path("requested").asBoolean() && !report.path("comparison").path("comparable").asBoolean()) passed = false;
        if ("NEEDS_REVIEW".equals(report.path("judge").path("calibration").path("status").asText())) passed = false;
        report.put("evaluationPassed", passed);
        EvalArtifacts.writeJson(output.resolve("report.json"), report, redactor);
        EvalArtifacts.write(output.resolve("summary.md"), PipelineReport.markdown(report), redactor);
        System.out.println("评估报告已写入 " + output.toAbsolutePath());
        return passed ? 0 : 1;
    }

    private static Map<String, String> options(String[] args) {
        if (args.length % 2 != 0) throw new IllegalArgumentException("参数缺少取值");
        var result = new LinkedHashMap<String, String>();
        Set<String> allowed = Set.of("--pipeline", "--mode", "--reasoning", "--repeats", "--timeout-sec", "--groups", "--tasks", "--project", "--output", "--judge", "--judge-model", "--max-model-calls", "--max-tokens", "--budget-sec", "--baseline", "--max-judge-calls", "--max-judge-tokens", "--calibration");
        for (int i = 0; i < args.length; i += 2) {
            if (!allowed.contains(args[i])) throw new IllegalArgumentException("未知参数");
            result.put(args[i], args[i + 1]);
        }
        return result;
    }

    static int number(Map<String, String> options, String key, int fallback, int min, int max) {
        int value = Integer.parseInt(options.getOrDefault(key, Integer.toString(fallback)));
        if (value < min || value > max) throw new IllegalArgumentException("数值参数超出范围");
        return value;
    }
}
