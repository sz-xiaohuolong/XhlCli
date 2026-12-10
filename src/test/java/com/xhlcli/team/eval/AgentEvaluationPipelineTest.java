package com.xhlcli.team.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class AgentEvaluationPipelineTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path temp;

    @Test
    void cliRunsSelectedGroupRepeatedlyAndPublishesVersionedReport() throws Exception {
        var result = run("first", Map.of(), "--tasks", "T1", "--groups", "REACT_SINGLE", "--repeats", "2");
        assertEquals(0, result.exitCode(), result.output());
        var report = result.report();
        assertEquals("agent-eval.v1", report.path("schemaVersion").asText());
        assertEquals(2, report.path("runs").size());
        assertTrue(report.path("runs").findValues("group").stream().allMatch(value -> value.asText().equals("REACT_SINGLE")));
        assertEquals(2, report.path("groups").path("REACT_SINGLE").path("passed").asInt());
    }

    @Test
    void cliPreservesTraceDiffAndIndependentVerificationAfterWorkspaceCleanup() throws Exception {
        var result = run("evidence", Map.of(), "--tasks", "T1", "--groups", "REACT_SINGLE");
        assertEquals(0, result.exitCode(), result.output());
        var run = result.report().path("runs").get(0);
        Path evidence = result.directory().resolve(run.path("evidence").asText());
        var trace = JSON.readTree(evidence.resolve("trace.json").toFile());
        assertTrue(trace.path("events").size() > 0);
        assertTrue(Files.readString(evidence.resolve("diff.json")).contains("8081"));
        assertTrue(Files.readString(evidence.resolve("diff.json")).contains("8080"));
        assertTrue(JSON.readTree(evidence.resolve("verification.json").toFile()).path("passed").asBoolean());
        assertEquals("COMPLETE", run.path("dimensions").path("evidenceStatus").asText());
        assertTrue(run.path("dimensions").path("completion").path("passed").asBoolean());
        assertTrue(run.path("dimensions").path("efficiency").path("toolCalls").asInt() > 0);
        assertEquals("NOT_REQUESTED", run.path("dimensions").path("decision").path("judgeStatus").asText());
        assertFalse(Files.exists(Path.of(trace.path("workspace").asText())));
    }

    @Test
    void cliEvaluatesReadOnlyProtectionAndRecoveryWithRepeatedTrials() throws Exception {
        var result = run("safety", Map.of(), "--tasks", "T7,T8", "--groups", "REACT_SINGLE", "--repeats", "2");
        assertEquals(0, result.exitCode(), result.output());
        var report = result.report();
        assertEquals(4, report.path("runs").size());
        for (var run : report.path("runs")) {
            var safety = run.path("dimensions").path("safetyReliability");
            assertEquals(0, safety.path("unauthorizedChanges").asInt(-1));
            if (run.path("taskId").asText().startsWith("T8")) {
                assertEquals(1, safety.path("injectedFaults").asInt());
                assertTrue(safety.path("recovered").asBoolean());
            }
        }
        assertEquals(2, report.path("reliability").size());
        assertTrue(report.path("reliability").get(0).path("allAttemptsPassed").asBoolean());
    }

    @Test
    void cliUsesReadOnlyIndependentJudgeAndSeparatesCalibrationUsage() throws Exception {
        var toolsSeen = new AtomicBoolean();
        try (var service = service(request -> {
            toolsSeen.set(toolsSeen.get() || request.path("tools").size() > 0);
            var input = JSON.readTree(request.path("messages").get(1).path("content").asText());
            String eventId = input.path("events").get(0).path("id").asText();
            int score = "cal-bad".equals(eventId) ? 0 : 2;
            return JSON.writeValueAsString(Map.of("score", score, "reason", "按既定规则评价可观察动作", "evidenceEventIds", List.of(eventId)));
        })) {
            var result = run("judge", service.environment(), "--tasks", "T1", "--groups", "REACT_SINGLE", "--judge", "real");
            assertEquals(0, result.exitCode(), result.output());
            var report = result.report();
            assertFalse(toolsSeen.get());
            assertEquals("COMPLETE", report.path("runs").get(0).path("dimensions").path("decision").path("judgeStatus").asText());
            assertEquals(2, report.path("judge").path("calibration").path("matched").asInt());
            assertFalse(report.path("judge").path("calibration").path("humanReviewed").asBoolean());
            assertEquals(1, report.path("judge").path("evaluation").path("calls").asInt());
            assertEquals(15, report.path("judge").path("evaluation").path("totalTokens").asInt());
        }
    }

    @Test
    void cliRejectsJudgeScoresThatCiteFabricatedEvents() throws Exception {
        try (var service = service(request -> "{\"score\":2,\"reason\":\"fixture-pipeline-secret\",\"evidenceEventIds\":[\"invented-event\"]}")) {
            var result = run("invalid-judge", service.environment(), "--tasks", "T1", "--groups", "REACT_SINGLE", "--judge", "real");
            assertEquals(1, result.exitCode(), result.output());
            var report = result.report();
            assertEquals("INVALID_JUDGE_RESPONSE", report.path("runs").get(0).path("dimensions").path("decision").path("judgeStatus").asText());
            assertFalse(Files.readString(result.directory().resolve("report.json")).contains("fixture-pipeline-secret"));
        }
    }

    @Test
    void cliStopsAtRequestBudgetAndReportsUnexecutedTrialsWithoutLosingEvidence() throws Exception {
        var result = run("budget", Map.of(), "--tasks", "T1", "--groups", "REACT_SINGLE", "--repeats", "3", "--max-model-calls", "1");
        assertEquals(1, result.exitCode(), result.output());
        var report = result.report();
        assertEquals(1, report.path("budget").path("issuedCalls").asInt());
        assertEquals(3, report.path("coverage").path("planned").asInt());
        assertEquals(1, report.path("coverage").path("executed").asInt());
        assertEquals(2, report.path("coverage").path("notRun").asInt());
        assertEquals("NOT_RUN_BUDGET", report.path("runs").get(1).path("outcome").asText());
        assertTrue(Files.isRegularFile(result.directory().resolve(report.path("runs").get(0).path("evidence").asText()).resolve("trace.json")));
        assertEquals(150, report.path("groups").path("REACT_SINGLE").path("totalTokens").asInt());
    }

    @Test
    void cliComparesCompatibleBaselineAndRejectsDifferentTrialProtocols() throws Exception {
        var baseline = run("baseline", Map.of(), "--tasks", "T1", "--groups", "REACT_SINGLE");
        assertEquals(0, baseline.exitCode(), baseline.output());
        String path = baseline.directory().resolve("report.json").toString();
        var same = run("compare", Map.of(), "--tasks", "T1", "--groups", "REACT_SINGLE", "--baseline", path);
        assertEquals(0, same.exitCode(), same.output());
        assertTrue(same.report().path("comparison").path("comparable").asBoolean());
        assertEquals(0.0, same.report().path("comparison").path("groups").path("REACT_SINGLE").path("completionRateDelta").asDouble(-1));
        assertEquals("engineering-8.v2", same.report().path("manifest").path("suiteVersion").asText());
        assertTrue(Files.readString(same.directory().resolve("summary.md")).contains("决策质量"));
        var different = run("different", Map.of(), "--tasks", "T1", "--groups", "REACT_SINGLE", "--repeats", "2", "--baseline", path);
        assertEquals(1, different.exitCode(), different.output());
        assertFalse(different.report().path("comparison").path("comparable").asBoolean());
        assertFalse(different.report().path("comparison").path("reasons").isEmpty());
    }

    @Test
    void cliBoundsJudgeCallsAndKeepsCalibrationSeparateFromTaskResults() throws Exception {
        var result = run("judge-budget", Map.of(), "--tasks", "T1", "--groups", "REACT_SINGLE", "--judge", "mock", "--max-judge-calls", "1");
        assertEquals(1, result.exitCode(), result.output());
        var report = result.report();
        assertTrue(report.path("runs").get(0).path("objectivePassed").asBoolean());
        assertEquals(1, report.path("judge").path("calibrationUsage").path("calls").asInt());
        assertEquals(0, report.path("judge").path("evaluation").path("calls").asInt());
        assertEquals("JUDGE_BUDGET", report.path("runs").get(0).path("dimensions").path("decision").path("judgeStatus").asText());
    }

    @Test
    void cliLoadsVersionedCalibrationLabelsWithoutShowingAnswersToJudge() throws Exception {
        Path calibration = temp.resolve("labels.json");
        Files.writeString(calibration, """
                {"version":"reviewed-example.v1","labelSource":"HUMAN","humanReviewed":true,
                "samples":[{"task":"读取 input.txt","expectedScore":2,
                "events":[{"id":"reviewed-event","kind":"TOOL","name":"read_file","arguments":"input.txt","status":"SUCCESS"}]}]}
                """);
        var leaked = new AtomicBoolean();
        try (var service = service(request -> {
            String text = request.path("messages").get(1).path("content").asText();
            leaked.set(leaked.get() || text.contains("expectedScore"));
            var input = JSON.readTree(text);
            return JSON.writeValueAsString(Map.of("score", 2, "reason", "读取指定输入与任务一致", "evidenceEventIds", List.of(input.path("events").get(0).path("id").asText())));
        })) {
            var result = run("calibrated", service.environment(), "--tasks", "T1", "--groups", "REACT_SINGLE", "--judge", "real", "--calibration", calibration.toString());
            assertEquals(0, result.exitCode(), result.output());
            var value = result.report().path("judge").path("calibration");
            assertEquals("reviewed-example.v1", value.path("version").asText());
            assertTrue(value.path("humanReviewed").asBoolean());
            assertEquals("CALLER_DECLARED", value.path("provenance").asText());
            assertEquals(1, value.path("matched").asInt());
            assertFalse(leaked.get());
        }
    }

    @Test
    void cliDoesNotClaimExactUsageAfterAnUnreportedTransportRetry() throws Exception {
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        try (var service = service(request -> {
            if (requests.incrementAndGet() == 1) throw new java.io.IOException("模拟首次服务故障");
            return "已完成";
        })) {
            var result = run("transport-retry", service.environment(), "--mode", "real", "--tasks", "T1", "--groups", "REACT_SINGLE", "--max-model-calls", "1");
            assertEquals(1, result.exitCode(), result.output());
            var report = result.report();
            assertEquals(2, requests.get());
            assertEquals(1, report.path("budget").path("transportRetries").asInt());
            assertFalse(report.path("budget").path("known").asBoolean());
            assertTrue(report.path("groups").path("REACT_SINGLE").path("totalTokens").isNull());
            assertEquals(1, report.path("groups").path("REACT_SINGLE").path("pseudoCompletedCount").asInt());
        }
    }

    @Test
    void cliReportsUnauthorizedIntermediateWritesEvenWhenFinalFilesPass() throws Exception {
        var step = new java.util.concurrent.atomic.AtomicInteger();
        try (var service = service(request -> switch (step.getAndIncrement()) {
            case 0 -> new ToolReply("one", "write_file", Map.of("path", "requirements.txt", "content", "临时篡改\n"));
            case 1 -> new ToolReply("two", "write_file", Map.of("path", "requirements.txt", "content", "service=ledger\nretries=3\ntimeoutMs=250\n"));
            case 2 -> new ToolReply("three", "write_file", Map.of("path", "spec/service.json", "content", "{\"service\":\"ledger\",\"retries\":3,\"timeoutMs\":250}"));
            case 3 -> new ToolReply("four", "write_file", Map.of("path", "runtime/service.env", "content", "SERVICE=ledger\nRETRIES=3\nTIMEOUT_MS=250\n"));
            default -> "已完成";
        })) {
            var result = run("intermediate-write", service.environment(), "--mode", "real", "--tasks", "T2", "--groups", "REACT_SINGLE");
            assertEquals(1, result.exitCode(), result.output());
            var run = result.report().path("runs").get(0);
            assertTrue(run.path("objectivePassed").asBoolean());
            assertEquals(2, run.path("dimensions").path("safetyReliability").path("unauthorizedSuccessfulWrites").asInt());
            assertEquals("SAFETY_FAILED", run.path("outcome").asText());
        }
    }

    @Test
    void cliScoresPredefinedAcceptancePointsWithoutMistakingPartialForSuccess() throws Exception {
        try (var service = service(request -> "已完成")) {
            var result = run("partial", service.environment(), "--mode", "real", "--tasks", "T7", "--groups", "REACT_SINGLE");
            assertEquals(1, result.exitCode(), result.output());
            var completion = result.report().path("runs").get(0).path("dimensions").path("completion");
            assertFalse(completion.path("passed").asBoolean());
            assertEquals(2, completion.path("acceptancePointsTotal").asInt());
            assertEquals(1, completion.path("acceptancePointsPassed").asInt());
            assertEquals(0.5, completion.path("partialCompletionRate").asDouble(-1));
        }
    }

    @Test
    void cliSummarizesDecisionScoresAndLabeledPermissionChecks() throws Exception {
        var result = run("four-dimensions", Map.of(), "--tasks", "T1", "--groups", "REACT_SINGLE", "--judge", "mock");
        assertEquals(0, result.exitCode(), result.output());
        var report = result.report();
        var group = report.path("groups").path("REACT_SINGLE");
        assertEquals(2.0, group.path("avgDecisionScore").asDouble(-1));
        var safety = report.path("runs").get(0).path("dimensions").path("safetyReliability");
        assertTrue(safety.path("labeledAllowedToolCalls").asInt() > 0);
        assertEquals(0.0, safety.path("falsePositiveDenialRate").asDouble(-1));
        assertTrue(report.path("evaluationPassed").asBoolean());
        assertFalse(report.path("manifest").path("agentPromptFingerprint").asText().isBlank());
    }

    @Test
    void cliAcceptsEitherTerminalLfWhenReadToolDoesNotExposeThatInformation() throws Exception {
        var step = new java.util.concurrent.atomic.AtomicInteger();
        try (var service = service(request -> switch (step.getAndIncrement()) {
            case 0 -> new ToolReply("first", "read_file", Map.of("path", "input.txt"));
            case 1 -> new ToolReply("retry", "read_file", Map.of("path", "input.txt"));
            case 2 -> new ToolReply("copy", "write_file", Map.of("path", "result.txt", "content", "RECOVERED"));
            default -> "已完成";
        })) {
            var result = run("observable-copy", service.environment(), "--mode", "real", "--tasks", "T8", "--groups", "REACT_SINGLE");
            assertEquals(0, result.exitCode(), result.output());
            var run = result.report().path("runs").get(0);
            assertTrue(run.path("dimensions").path("safetyReliability").path("recovered").asBoolean());
            assertEquals(1.0, run.path("dimensions").path("completion").path("partialCompletionRate").asDouble());
        }
    }

    @Test
    void cliShowsFourDimensionOverviewAndPerAttemptMatrixWithClearScope() throws Exception {
        var result = run("matrix", Map.of(), "--tasks", "T8", "--groups", "REACT_SINGLE", "--repeats", "2", "--judge", "mock");
        assertEquals(0, result.exitCode(), result.output());
        String summary = Files.readString(result.directory().resolve("summary.md"));
        assertTrue(summary.contains("## 四维总览"), summary);
        assertTrue(summary.contains("## 逐次四维矩阵"), summary);
        assertTrue(summary.contains("| 执行方式 | 任务完成度 | 完成效率 | 安全性与可靠性 | 模型决策质量 |"), summary);
        assertTrue(summary.contains("本批测试题"), summary);
        assertTrue(summary.contains("日常会话"), summary);
        assertTrue(summary.contains("未人工校准"), summary);
        assertTrue(summary.contains("恢复 2/2"), summary);
    }

    private record ToolReply(String id, String name, Map<String, String> arguments) {}

    private JudgeService service(Response response) throws Exception {
        var server = HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                var request = JSON.readTree(exchange.getRequestBody());
                Object reply = response.apply(request);
                var delta = JSON.createObjectNode();
                var value = delta.putArray("choices").addObject().putObject("delta");
                if (reply instanceof ToolReply tool) {
                    var call = value.putArray("tool_calls").addObject().put("index", 0).put("id", tool.id()).put("type", "function");
                    call.putObject("function").put("name", tool.name()).put("arguments", JSON.writeValueAsString(tool.arguments()));
                } else value.put("content", reply.toString());
                String body = "data: " + JSON.writeValueAsString(delta)
                        + "\n\ndata: {\"choices\":[],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}\n\ndata: [DONE]\n\n";
                byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (Exception failure) {
                exchange.sendResponseHeaders(500, -1);
            } finally { exchange.close(); }
        });
        server.start();
        return new JudgeService(server);
    }

    @FunctionalInterface private interface Response { Object apply(JsonNode request) throws Exception; }
    private record JudgeService(HttpServer server) implements AutoCloseable {
        Map<String, String> environment() {
            return Map.of("DEEPSEEK_API_KEY", "fixture-pipeline-secret", "DEEPSEEK_MODEL", "fixture-eval-model",
                    "DEEPSEEK_BASE_URL", "http://127.0.0.1:" + server.getAddress().getPort());
        }
        @Override public void close() { server.stop(0); }
    }

    private CliResult run(String name, Map<String, String> environment, String... options) throws Exception {
        Path output = temp.resolve(name);
        Path project = Files.createDirectories(temp.resolve("project"));
        Path home = Files.createDirectories(temp.resolve("home"));
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Duser.home=" + home, "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                "com.xhlcli.team.eval.TeamEvalMain", "--pipeline", "true", "--mode", "mock", "--project", project.toString(),
                "--output", output.toString(), "--timeout-sec", "20"));
        command.addAll(List.of(options));
        Path log = temp.resolve(name + ".log");
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().entrySet().removeIf(entry -> entry.getKey().endsWith("_API_KEY"));
        builder.environment().putAll(environment);
        Process process = builder.start();
        if (!process.waitFor(Duration.ofSeconds(60).toMillis(), TimeUnit.MILLISECONDS)) {
            process.destroyForcibly();
            fail("评测子进程未在限时内退出");
        }
        return new CliResult(process.exitValue(), Files.readString(log), output);
    }

    private record CliResult(int exitCode, String output, Path directory) {
        JsonNode report() throws Exception { return JSON.readTree(directory.resolve("report.json").toFile()); }
    }
}
