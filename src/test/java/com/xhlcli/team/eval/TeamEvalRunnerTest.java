package com.xhlcli.team.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.config.ChatConfig;
import com.xhlcli.config.LogLevel;
import com.xhlcli.llm.CancellationToken;
import com.xhlcli.llm.DeepSeekClient;
import com.xhlcli.llm.OpenAiClient;
import com.xhlcli.llm.LlmClient;
import com.xhlcli.llm.LlmErrorType;
import com.xhlcli.llm.LlmException;
import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.ChatResponse;
import com.xhlcli.model.RunStatus;
import com.xhlcli.model.TokenUsage;
import com.xhlcli.model.ToolCall;
import com.xhlcli.model.ToolResultStatus;
import com.xhlcli.team.eval.EvalReport.Group;
import com.xhlcli.team.eval.EvalReport.Run;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TeamEvalRunnerTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir Path temp;

    @Test
    void exercisesAllTasksAndAllThreeAgentsAndWritesReports() throws Exception {
        var report = new TeamEvalRunner(Duration.ofSeconds(20)).runMock(MinimalEvalSuite.tasks(), "none");
        assertEquals(18, report.runs().size());
        assertTrue(report.runs().stream().allMatch(run -> run.objectivePassed() && run.runStatus() == RunStatus.COMPLETED));
        assertEquals(5100L, report.groups().get(Group.REACT_SINGLE).totalTokens());
        for (Group group : Group.values()) {
            var stats = report.groups().get(group);
            assertEquals(6, stats.objectivePassed());
            assertEquals(1.0, stats.completionRate());
            assertEquals(0, stats.pseudoCompletedCount());
            assertEquals(stats.totalLlmCalls() * 150, stats.totalTokens());
            assertEquals(stats.totalTokens() / 6.0, stats.tokensPerSuccessfulTask());
            if (group == Group.REACT_SINGLE) {
                assertNull(stats.planner());
            } else {
                assertEquals(6, stats.planner().calls());
                assertEquals(13, stats.reviewer().calls());
                assertTrue(stats.worker().calls() > 13);
            }
        }
        assertTrue(report.parallelBranchesSpeedup() > 1.0);
        assertNotNull(report.overallSpeedup());
        report.write(temp);
        var json = JSON.readTree(temp.resolve("report.json").toFile());
        assertEquals(18, json.path("runs").size());
        assertEquals(6, json.path("groups").path("TEAM_PARALLEL_2W").path("objectivePassed").asInt());
        assertTrue(Files.readString(temp.resolve("summary.md")).contains("客观通过"));
    }

    @Test
    void objectiveChecksRejectMissingWrongAndExtraFilesAndDuplicateJsonKeys() throws Exception {
        var task = TeamEvalMain.selectTasks("T2").getFirst();
        task.setup(temp);
        assertFalse(task.verify(temp).passed());
        Path spec = Files.createDirectories(temp.resolve("spec")).resolve("service.json");
        Path env = Files.createDirectories(temp.resolve("runtime")).resolve("service.env");
        Files.writeString(env, "SERVICE=ledger\nRETRIES=3\nTIMEOUT_MS=250\n");
        Files.writeString(spec, "{\"service\":\"ledger\",\"retries\":3,\"retries\":3,\"timeoutMs\":250}");
        assertFalse(task.verify(temp).passed());
        Files.writeString(spec, "{\"timeoutMs\":250,\"retries\":3,\"service\":\"ledger\"}");
        assertTrue(task.verify(temp).passed());
        Files.writeString(temp.resolve("extra.txt"), "额外文件");
        assertFalse(task.verify(temp).passed());
    }

    @Test
    void javaVerifierRunsIndependentCasesAndRejectsOutOfTemplateCode() throws Exception {
        var task = TeamEvalMain.selectTasks("T5").getFirst();
        task.setup(temp);
        assertFalse(task.verify(temp).passed());
        Path implementation = temp.resolve("Clamp.java");
        Files.writeString(temp.resolve("ClampTest.java"), EvalJavaCheck.fixedTest());
        Files.writeString(implementation, EvalJavaCheck.fixedSource().replace("Math.min(100, Math.max(0, value))",
                "value == 42 ? 42 : value > 100 ? 100 : 0"));
        assertFalse(task.verify(temp).passed());
        Files.writeString(implementation, EvalJavaCheck.fixedSource().replace("Math.min(100, Math.max(0, value))",
                "Integer.parseInt(\"0\")"));
        assertFalse(task.verify(temp).passed());
        Files.writeString(implementation, EvalJavaCheck.fixedSource());
        assertTrue(task.verify(temp).passed());
    }

    @Test
    void tempWorkspaceToolsRejectExternalPathsAndUnlistedCommands() throws Exception {
        Path workspace = Files.createDirectory(temp.resolve("workspace"));
        Files.writeString(temp.resolve("private.txt"), "测试数据");
        var nonJavaTools = EvalWorkspaceTools.create(workspace, false, JSON);
        assertEquals(6, nonJavaTools.definitions().size());
        assertTrue(nonJavaTools.definitions().stream().noneMatch(def -> "execute_command".equals(def.name())));
        var tools = EvalWorkspaceTools.create(workspace, true, JSON);
        assertEquals(7, tools.definitions().size());
        var token = new CancellationToken();
        assertEquals(ToolResultStatus.EXECUTION_ERROR,
                tools.executor().execute(new ToolCall("read", "read_file", "{\"path\":\"../private.txt\"}"), token).status());
        assertEquals(ToolResultStatus.EXECUTION_ERROR,
                tools.executor().execute(new ToolCall("shell", "execute_command", "{\"command\":\"pwd\"}"), token).status());
        assertEquals(ToolResultStatus.EXECUTION_ERROR,
                tools.executor().execute(new ToolCall("guard", "execute_command", "{\"command\":\"sudo pwd\"}"), token).status());
    }

    @Test
    void reportsUnknownTokensAndPseudoCompletionIndependently() {
        var known = new TokenUsage(80, 20, true);
        var runs = List.of(
                run(Group.REACT_SINGLE, RunStatus.COMPLETED, false, 1, known),
                run(Group.REACT_SINGLE, RunStatus.FAILED, true, 2, known),
                run(Group.TEAM_SERIAL_1W, RunStatus.COMPLETED, true, 40, TokenUsage.unknown()),
                run(Group.TEAM_PARALLEL_2W, RunStatus.COMPLETED, true, 10, known));
        var report = EvalReport.summarize("mock", "mock", "mock", "none", runs);
        var single = report.groups().get(Group.REACT_SINGLE);
        assertEquals(1, single.pseudoCompletedCount());
        assertEquals(0.5, single.completionRate());
        assertEquals(200.0, single.tokensPerSuccessfulTask());
        assertNull(report.groups().get(Group.TEAM_SERIAL_1W).totalTokens());
        assertNull(report.groups().get(Group.TEAM_SERIAL_1W).tokensPerSuccessfulTask());
        assertEquals(4.0, report.overallSpeedup());
        assertEquals(4.0, report.parallelBranchesSpeedup());
    }

    @Test
    void continuesAfterATimeoutAndProviderErrorsWithoutPersistingTheirText() throws Exception {
        String secret = "fixture-secret-do-not-persist";
        AtomicInteger calls = new AtomicInteger();
        LlmClient failure = (messages, tools, sink, token) -> {
            if (calls.incrementAndGet() == 1) {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            throw new LlmException(LlmErrorType.NETWORK, "Authorization: Bearer " + secret, false, false);
        };
        var report = new TeamEvalRunner(Duration.ofSeconds(1)).run(TeamEvalMain.selectTasks("T1,T3"), failure, "none");
        assertEquals(6, report.runs().size());
        assertTrue(report.runs().getFirst().timedOut());
        assertEquals(RunStatus.CANCELED, report.runs().getFirst().runStatus());
        assertTrue(report.runs().stream().noneMatch(Run::objectivePassed));
        assertEquals(6, calls.get());
        report.write(temp);
        for (String name : List.of("report.json", "summary.md")) {
            String content = Files.readString(temp.resolve(name));
            assertFalse(content.contains(secret));
            assertFalse(content.contains("Authorization"));
        }
    }

    @Test
    void realClientInjectsStreamUsageAndAppliesReasoningWithoutExternalNetwork() throws Exception {
        for (String provider : List.of("deepseek", "openai")) {
            boolean deepseek = provider.equals("deepseek");
            String model = deepseek ? "deepseek-v4-flash" : "gpt-5.2";
            var env = Map.of("DEEPSEEK_MODEL", provider + ":" + model,
                    "DEEPSEEK_API_KEY", "fixture-deepseek-key", "OPENAI_API_KEY", "fixture-openai-key");
            try (var client = RealEvalClient.load(env, temp, temp, "none")) {
                assertEquals(provider, client.providerName());
                assertEquals(model, client.modelName());
            }

            for (String reasoning : List.of("none", "default")) {
                var requestBody = new AtomicReference<com.fasterxml.jackson.databind.JsonNode>();
                var http = new OkHttpClient.Builder().addInterceptor(RealEvalClient.requestOptions(provider, model, reasoning))
                        .addInterceptor(chain -> {
                            Buffer buffer = new Buffer();
                            chain.request().body().writeTo(buffer);
                            requestBody.set(JSON.readTree(buffer.readUtf8()));
                            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                                    .code(200).message("OK").body(ResponseBody.create("""
                                            data: {"choices":[{"delta":{"content":"完成"}}]}

                                            data: {"choices":[],"usage":{"prompt_tokens":11,"completion_tokens":7}}

                                            data: [DONE]

                                            """, MediaType.get("text/event-stream"))).build();
                        }).build();
                var config = new ChatConfig("fixture-key", model, URI.create("http://localhost"),
                        Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(2), LogLevel.WARN, Map.of());
                try (var client = RealEvalClient.compatible(deepseek ? DeepSeekClient.class : OpenAiClient.class, config, http)) {
                    var response = client.stream(List.of(ChatMessage.user("测试")), delta -> {}, new CancellationToken());
                    assertEquals(new TokenUsage(11, 7, true), response.usage());
                }
                var body = requestBody.get();
                assertTrue(body.path("stream_options").path("include_usage").asBoolean());
                if (reasoning.equals("default")) {
                    assertFalse(body.has("thinking"));
                    assertFalse(body.has("reasoning_effort"));
                } else if (deepseek) {
                    assertEquals("disabled", body.path("thinking").path("type").asText());
                } else {
                    assertEquals("none", body.path("reasoning_effort").asText());
                }
            }
        }
    }

    private static Run run(Group group, RunStatus status, boolean passed, long wall, TokenUsage usage) {
        return new Run("T3", "测试", EvalTask.Category.PARALLEL_BRANCHES, group, status, false, passed,
                "测试", wall, 1, usage, null);
    }
}
