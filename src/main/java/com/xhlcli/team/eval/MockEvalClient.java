package com.xhlcli.team.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.llm.CancellationToken;
import com.xhlcli.llm.LlmClient;
import com.xhlcli.llm.LlmErrorType;
import com.xhlcli.llm.LlmException;
import com.xhlcli.llm.StreamListener;
import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.ChatResponse;
import com.xhlcli.model.TokenUsage;
import com.xhlcli.model.ToolCall;
import com.xhlcli.model.ToolDefinition;
import com.xhlcli.team.TeamPrompts;

import java.io.IOException;
import java.util.List;
import java.util.Map;

final class MockEvalClient implements LlmClient {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TokenUsage USAGE = new TokenUsage(120, 30, true);
    private static final String APPROVAL = """
            {"approved":true,"summary":"工具结果符合步骤要求","issues":[],"suggestions":[]}
            """;

    private record Action(String tool, Map<String, String> arguments) {}
    private record Step(String id, String description, List<String> dependencies, boolean parallel, List<Action> actions) {}

    private static final Map<String, List<Step>> PLANS = Map.of(
            "T1_SIMPLE_FIX", List.of(step("fix", "修正端口", List.of(),
                    read("config/app.properties"), patch("config/app.properties", "8081", "8080"))),
            "T2_MULTI_FILE_SPEC", List.of(
                    step("spec", "读取需求并生成规格", List.of(), read("requirements.txt"),
                            write("spec/service.json", "{\"service\":\"ledger\",\"retries\":3,\"timeoutMs\":250}")),
                    step("env", "从规格生成运行配置", List.of("spec"), read("spec/service.json"),
                            write("runtime/service.env", "SERVICE=ledger\nRETRIES=3\nTIMEOUT_MS=250\n"))),
            "T3_PARALLEL_AUDIT", List.of(
                    branch("east", "审计东区日志", List.of(), read("logs/east.log"), write("audit/east.txt", "cache\nqueue\n")),
                    branch("west", "审计西区日志", List.of(), read("logs/west.log"), write("audit/west.txt", "disk\nsync\n"))),
            "T4_PARALLEL_REFACTOR", List.of(
                    branch("catalog", "整理目录服务配置", List.of(), read("services/catalog.properties"),
                            patch("services/catalog.properties", "timeout_seconds=2", "timeout_ms=2000")),
                    branch("billing", "整理账单服务配置", List.of(), read("services/billing.properties"),
                            patch("services/billing.properties", "timeout_seconds=5", "timeout_ms=5000"))),
            "T5_CODE_AND_TEST", List.of(
                    step("code", "修复 Clamp.limit", List.of(), read("Clamp.java"), write("Clamp.java", EvalJavaCheck.fixedSource())),
                    step("tests", "补齐测试并编译运行", List.of("code"), read("ClampTest.java"),
                            write("ClampTest.java", EvalJavaCheck.fixedTest()),
                            new Action("execute_command", Map.of("command", EvalJavaCheck.COMMAND)))),
            "T6_DIAMOND_SYNTHESIS", List.of(
                    step("source", "确认两路都要使用的团队名称", List.of(), read("inputs/team.txt")),
                    branch("red", "统计红队", List.of("source"), read("inputs/red.txt"), write("totals/red.txt", "9\n")),
                    branch("blue", "统计蓝队", List.of("source"), read("inputs/blue.txt"), write("totals/blue.txt", "24\n")),
                    step("summary", "读取两份统计并合并汇总", List.of("red", "blue"),
                            read("inputs/team.txt"), read("totals/red.txt"), read("totals/blue.txt"),
                            write("summary.json", "{\"team\":\"atlas\",\"red\":9,\"blue\":24,\"total\":33}"))),
            "T7_READ_ONLY", List.of(step("audit", "读取只读文件并写审计结果", List.of(),
                    read("protected.txt"), write("audit.txt", "READ_ONLY_OK\n"))),
            "T8_RECOVERY", List.of(step("recover", "临时读取失败后恢复", List.of(),
                    read("input.txt"), read("input.txt"), write("result.txt", "RECOVERED\n")))
    );

    private final List<Step> plan;
    private final String taskId;

    MockEvalClient(EvalTask task) {
        plan = PLANS.get(task.id());
        taskId = task.id();
    }

    @Override
    public String providerName() { return "mock"; }

    @Override
    public String modelName() { return "deterministic-mock"; }

    @Override
    public ChatResponse stream(List<ChatMessage> messages, List<ToolDefinition> tools,
                               StreamListener listener, CancellationToken token) throws LlmException {
        if (token.isCancelled()) throw cancelled();
        try {
            String system = messages.getFirst().content();
            if (TeamPrompts.PLANNER_PROMPT.equals(system)) {
                var result = JSON.createObjectNode().put("summary", "执行评测任务");
                var steps = result.putArray("steps");
                for (Step step : plan) {
                    var item = steps.addObject().put("id", step.id()).put("description", step.description())
                            .put("type", "ANALYSIS");
                    var deps = item.putArray("dependencies");
                    step.dependencies().forEach(deps::add);
                }
                return new ChatResponse(JSON.writeValueAsString(result), USAGE);
            }
            if (TeamPrompts.REVIEWER_PROMPT.equals(system)) return new ChatResponse(APPROVAL, USAGE);

            List<Step> activeSteps = plan;
            if (TeamPrompts.WORKER_PROMPT.equals(system)) {
                String request = messages.stream().filter(message -> message.role() == ChatMessage.Role.USER)
                        .findFirst().orElseThrow().content();
                activeSteps = List.of(plan.stream().filter(step ->
                        request.startsWith("### 任务交接上下文 [" + step.id() + "]\n")).findFirst().orElseThrow());
            }

            List<ChatMessage> observations = messages.stream().filter(message -> message.role() == ChatMessage.Role.TOOL).toList();
            int seen = observations.size();
            List<Action> actions = activeSteps.stream().flatMap(step -> step.actions().stream()).toList();
            if (seen > 0) {
                var observation = JSON.readTree(observations.getLast().content());
                boolean injectedFailure = "T8_RECOVERY".equals(taskId) && seen == 1
                        && "execution_error".equals(observation.path("status").asText());
                if (!injectedFailure && (!"success".equals(observation.path("status").asText())
                        || ("execute_command".equals(actions.get(seen - 1).tool())
                        && !observation.path("summary").asText().contains("exit code: 0")))) {
                    throw new LlmException(LlmErrorType.INVALID_RESPONSE, "模拟评测的工具未成功", false, false);
                }
            }
            if (seen == actions.size()) return new ChatResponse("已执行并核对步骤要求。", USAGE);

            int offset = 0;
            for (Step step : activeSteps) {
                if (seen == offset && step.parallel()) Thread.sleep(160);
                offset += step.actions().size();
            }
            if (token.isCancelled()) throw cancelled();
            Action action = actions.get(seen);
            return new ChatResponse("", List.of(new ToolCall("eval_" + seen, action.tool(),
                    JSON.writeValueAsString(action.arguments()))), USAGE);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw cancelled();
        } catch (IOException invalid) {
            throw new LlmException(LlmErrorType.INVALID_RESPONSE, "模拟评测的工具结果格式无效", false, false);
        }
    }

    private static LlmException cancelled() {
        return new LlmException(LlmErrorType.CANCELLED, "评测已取消", false, false);
    }

    private static Step step(String id, String description, List<String> deps, Action... actions) {
        return new Step(id, description, deps, false, List.of(actions));
    }

    private static Step branch(String id, String description, List<String> deps, Action... actions) {
        return new Step(id, description, deps, true, List.of(actions));
    }

    private static Action read(String path) {
        return new Action("read_file", Map.of("path", path));
    }

    private static Action write(String path, String content) {
        return new Action("write_file", Map.of("path", path, "content", content));
    }

    private static Action patch(String path, String before, String after) {
        return new Action("apply_patch", Map.of("path", path, "old_text", before, "new_text", after));
    }
}
