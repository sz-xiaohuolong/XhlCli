package com.xhlcli.team.eval;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class TeamEvalMain {
    private TeamEvalMain() {}

    public static void main(String[] args) {
        if (Arrays.asList(args).contains("--help") || Arrays.asList(args).contains("-h")) {
            System.out.println("""
                    用法：TeamEvalMain --mode mock|real [--tasks T1,T3] [--output 目录]
                          [--project 项目目录] [--reasoning none|default] [--timeout-sec 秒数]
                    默认：全部 6 题，当前项目目录，推理 none，每组每题限时 180 秒。
                    四维流水线：增加 --pipeline true，默认全部 8 题，兼容以上参数。
                      --groups REACT_SINGLE,TEAM_SERIAL_1W,TEAM_PARALLEL_2W  --repeats 1
                      --judge off|mock|real  --judge-model provider:model  --calibration 标注集.json
                      --max-model-calls 500  --max-tokens 250000  --budget-sec 900
                      --max-judge-calls 100  --max-judge-tokens 50000  --baseline report.json
                    真实模式与真实评审会消耗模型额度；调用预算按 LLM 调用计数，传输重试单列。
                    """);
            return;
        }
        // 评测仅输出结构化结果，禁止输出供应商响应及 Agent 调试内容。
        Logger.getLogger("").setLevel(Level.OFF);
        try {
            System.exit(run(args));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            System.err.println("评测已中断。");
            System.exit(130);
        } catch (Exception failure) {
            System.err.println("评测未启动或未能写入报告，请检查参数、模型配置及输出目录。");
            System.exit(2);
        }
    }

    private static int run(String[] args) throws Exception {
        if (Arrays.asList(args).contains("--pipeline")) return AgentEvaluationPipeline.run(args);
        String mode = "mock";
        String reasoning = "none";
        String filter = null;
        Path project = Path.of("").toAbsolutePath();
        Path output = null;
        int timeout = 180;
        if (args.length % 2 != 0) throw new IllegalArgumentException("参数缺少取值");
        for (int i = 0; i < args.length; i += 2) {
            String value = args[i + 1];
            switch (args[i]) {
                case "--mode" -> mode = value;
                case "--tasks" -> filter = value;
                case "--output" -> output = Path.of(value);
                case "--project" -> project = Path.of(value).toAbsolutePath();
                case "--reasoning" -> reasoning = value;
                case "--timeout-sec" -> timeout = Integer.parseInt(value);
                default -> throw new IllegalArgumentException("未知参数");
            }
        }
        if (!Set.of("mock", "real").contains(mode) || !Set.of("none", "default").contains(reasoning)) {
            throw new IllegalArgumentException("模式或推理参数不合法");
        }

        List<EvalTask> tasks = selectTasks(filter);
        var runner = new TeamEvalRunner(Duration.ofSeconds(timeout));
        EvalReport report;
        if ("mock".equals(mode)) {
            report = runner.runMock(tasks, reasoning);
        } else {
            Path home = Path.of(System.getProperty("user.home"));
            try (var client = RealEvalClient.load(System.getenv(), project, home, reasoning)) {
                report = runner.run(tasks, client, reasoning);
            }
        }
        if (output == null) output = Files.createTempDirectory("team-eval-report-");
        report.write(output);
        System.out.println("评测报告已写入 " + output.toAbsolutePath());
        report.groups().forEach((group, summary) ->
                System.out.printf("%s 客观通过 %d/%d%n", group, summary.objectivePassed(), summary.totalTasks()));
        return report.runs().stream().allMatch(EvalReport.Run::objectivePassed) ? 0 : 1;
    }

    static List<EvalTask> selectTasks(String filter) {
        List<EvalTask> all = MinimalEvalSuite.tasks();
        if (filter == null) return all;

        var selected = new LinkedHashSet<EvalTask>();
        for (String token : filter.split(",", -1)) {
            String id = token.strip().toUpperCase(java.util.Locale.ROOT);
            selected.add(all.stream().filter(task -> task.id().equals(id) || task.id().startsWith(id + "_"))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("未知任务编号")));
        }
        return List.copyOf(selected);
    }
}
