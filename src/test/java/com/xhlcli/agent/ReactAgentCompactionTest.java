package com.xhlcli.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.context.ContextAssembler;
import com.xhlcli.context.ContextCompactionPolicy;
import com.xhlcli.context.ContextOptimizationReport;
import com.xhlcli.context.ContextOptimizer;
import com.xhlcli.context.ConversationTurnGrouper;
import com.xhlcli.context.TokenBudget;
import com.xhlcli.llm.CancellationToken;
import com.xhlcli.llm.LlmClient;
import com.xhlcli.memory.ConversationHistoryCompactor;
import com.xhlcli.memory.MemoryManager;
import com.xhlcli.memory.MemoryRecallSettings;
import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.ChatResponse;
import com.xhlcli.model.ContentPart;
import com.xhlcli.model.RunStatus;
import com.xhlcli.model.TokenUsage;
import com.xhlcli.model.ToolCall;
import com.xhlcli.model.ToolResult;
import com.xhlcli.model.ToolResultStatus;
import com.xhlcli.tool.ToolExecutor;
import com.xhlcli.tool.ToolResultBudget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.xhlcli.context.ContextCompactionReport.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class ReactAgentCompactionTest {
    @TempDir Path workspace;
    private final ObjectMapper mapper = new ObjectMapper();
    private final ChatMessage rules = ChatMessage.system("原始系统规则");

    @Test
    void historyRemainsAppendOnlyThroughoutTheHysteresisBand() {
        var history = new ArrayList<>(List.of(rules, ChatMessage.user("检查构建")));
        tool(history, "build", "execute_command", "{}", "构建日志".repeat(365));
        history.add(ChatMessage.assistant("历史结果"));
        var requests = new ArrayList<List<ChatMessage>>();
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var budget = new TokenBudget(1020, 0, 0, 0);
            var agent = agent(answering(requests), scheduler, budget, null);
            agent.setCompactionPolicy(new ContextCompactionPolicy(.80, .50, 1, 600, 24000));
            agent.setCompactor(new ConversationHistoryCompactor((m, t, l, c) -> {
                fail("低于触发水位不应生成摘要");
                return null;
            }));
            agent.restoreHistory(history);

            for (String question : List.of("继续检查", "还有什么问题")) {
                var before = agent.history();
                assertEquals(RunStatus.COMPLETED, agent.run(question, event -> {}, new CancellationToken()).status());
                var sent = requests.getLast();
                double ratio = budget.usageRatio(sent, List.of());
                assertTrue(ratio >= .50 && ratio < .80);
                for (int i = 0; i < before.size(); i++) {
                    assertSame(before.get(i), agent.history().get(i));
                    assertSame(before.get(i), sent.get(i));
                }
                assertEquals(NOT_NEEDED, agent.lastCompactionReport().status());
            }
        }
    }

    @Test
    void exactHighWatermarkFoldsDownToLowWithRecallAndDoesNotCallSummary() throws Exception {
        String followUp = "继续检查 Redis";
        var history = new ArrayList<>(List.of(rules, ChatMessage.user("目标是验证 Redis")));
        tool(history, "old", "execute_command", "{\"command\":\"mvn test\"}", "历史输出".repeat(530));
        history.add(ChatMessage.assistant("构建已完成"));
        history.add(ChatMessage.user("Redis 检查项"));
        // 将实际估算设为 4 的倍数，使请求恰好落在 80%。
        while (withInputTokens(history, followUp) % 4 != 0) {
            ChatMessage tail = history.removeLast();
            history.add(ChatMessage.user(tail.content() + "补"));
        }
        var budget = new TokenBudget(withInputTokens(history, followUp) * 5 / 4, 0, 0, 0);
        var requests = new ArrayList<List<ChatMessage>>();
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent(answering(requests), scheduler, budget, null);
            enableRecall(agent);
            agent.setCompactionPolicy(new ContextCompactionPolicy(.8, .5, 2, 600, 24000));
            agent.setCompactor(new ConversationHistoryCompactor((m, t, l, c) -> {
                fail("折叠已达低水位时无需生成摘要");
                return null;
            }));
            agent.restoreHistory(history);
            assertEquals(RunStatus.COMPLETED, agent.run(followUp, event -> {}, new CancellationToken()).status());

            var report = agent.lastCompactionReport();
            assertEquals(FOLDED_ONLY, report.status());
            assertEquals(.8, report.usageRatioBefore(), 1e-9);
            assertTrue(report.usageRatioAfter() <= .5);
            assertEquals(1, report.foldedToolCount());
            assertEquals(0, report.summarizedGroups());
            assertEquals(1, requests.size());
            assertTrue(mapper.readTree(agent.history().get(3).content()).at("/data/folded").asBoolean());
            assertSame(history.get(2), agent.history().get(2));
            assertTrue(requests.getFirst().stream().anyMatch(m -> m.content().contains("Redis 持久化配置已审核")));
            assertTrue(agent.history().stream().noneMatch(m -> m.content().contains("Redis 持久化配置已审核")));
        }
    }

    @Test
    void requestOptimizerCanResolveOverBudgetHistoryBeforeAnyPersistentFolding() {
        var history = new ArrayList<>(List.of(rules, ChatMessage.user("检查构建")));
        tool(history, "old", "execute_command", "{}", "很长的构建日志".repeat(650));
        var requests = new ArrayList<List<ChatMessage>>();
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var budget = new TokenBudget(650, 0, 0, 0);
            var agent = agent(answering(requests), scheduler, budget, null);
            agent.setCompactionPolicy(new ContextCompactionPolicy(.8, .5, 1, 600, 24000));
            agent.restoreHistory(history);
            agent.setContextOptimizer((messages, model, cancel) -> {
                assertTrue(budget.remainingInputTokens(messages, List.of()) < 0);
                var optimized = new ArrayList<>(messages);
                optimized.set(3, ChatMessage.tool("old", "压缩副本"));
                return new ContextOptimizer.Result(optimized, new ContextOptimizationReport(
                        ContextOptimizationReport.Status.COMPRESSED, TokenBudget.estimateTokens(messages),
                        TokenBudget.estimateTokens(optimized), 1, 1, ""));
            });
            assertEquals(RunStatus.COMPLETED, agent.run("继续", event -> {}, new CancellationToken()).status());
            assertEquals("压缩副本", requests.getFirst().get(3).content());
            assertSame(history.get(3), agent.history().get(3));
            assertEquals(NOT_NEEDED, agent.lastCompactionReport().status());
        }
    }

    @Test
    void reappliesRequestOptimizerAfterAHistoryChange() {
        var history = new ArrayList<>(List.of(rules, ChatMessage.user("检查构建")));
        tool(history, "old", "execute_command", "{}", "很长的构建日志".repeat(400));
        var requests = new ArrayList<List<ChatMessage>>();
        var calls = new AtomicInteger();
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent(answering(requests), scheduler,
                    new TokenBudget(withInputTokens(history, "继续") + 30, 0, 0, 0), null);
            agent.setCompactionPolicy(new ContextCompactionPolicy(.8, .5, 1, 600, 24000));
            agent.restoreHistory(history);
            agent.setContextOptimizer((messages, model, cancel) -> {
                int invocation = calls.incrementAndGet();
                assertEquals(invocation == 2, messages.get(3).content().contains("\"folded\":true"));
                int tokens = TokenBudget.estimateTokens(messages);
                return new ContextOptimizer.Result(messages, new ContextOptimizationReport(
                        ContextOptimizationReport.Status.FALLBACK, tokens, tokens, 1, 0, "测试回退"));
            });
            assertEquals(RunStatus.COMPLETED, agent.run("继续", event -> {}, new CancellationToken()).status());
            assertEquals(2, calls.get());
            assertEquals(FOLDED_ONLY, agent.lastCompactionReport().status());
            assertTrue(requests.getFirst().get(3).content().contains("\"folded\":true"));
        }
    }

    @Test
    void checksTheLowWatermarkAfterCombiningFoldsAndRequestOptimization() throws Exception {
        var history = new ArrayList<>(List.of(rules, ChatMessage.user("检查构建")));
        tool(history, "old", "execute_command", "{}", "早期日志".repeat(550));
        var longObservation = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(history.get(3).content());
        String originalSummary = "详细构建摘要".repeat(240);
        longObservation.put("summary", originalSummary);
        history.set(3, ChatMessage.tool("old", longObservation.toString()));
        var requests = new ArrayList<List<ChatMessage>>();
        var calls = new AtomicInteger();
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent(answering(requests), scheduler, new TokenBudget(1130, 0, 0, 0), null);
            agent.setCompactionPolicy(new ContextCompactionPolicy(.8, .5, 1, 600, 24000));
            agent.restoreHistory(history);
            agent.setCompactor(new ConversationHistoryCompactor((m, t, l, c) -> {
                fail("折叠和请求优化合并后已经低于目标水位");
                return null;
            }));
            agent.setContextOptimizer((messages, model, cancel) -> {
                calls.incrementAndGet();
                var optimized = new ArrayList<>(messages);
                optimized.set(3, ChatMessage.tool("old", messages.get(3).content().replace(originalSummary, "简洁摘要")));
                return new ContextOptimizer.Result(optimized, new ContextOptimizationReport(
                        ContextOptimizationReport.Status.COMPRESSED, TokenBudget.estimateTokens(messages),
                        TokenBudget.estimateTokens(optimized), 1, 1, ""));
            });
            assertEquals(RunStatus.COMPLETED, agent.run("继续", event -> {}, new CancellationToken()).status());
            assertEquals(2, calls.get());
            assertEquals(FOLDED_ONLY, agent.lastCompactionReport().status());
            assertTrue(agent.lastCompactionReport().usageRatioAfter() <= .5);
            assertTrue(agent.history().get(3).content().contains(originalSummary));
            assertFalse(requests.getFirst().get(3).content().contains(originalSummary));
        }
    }

    @Test
    void foldsFirstAndSummarizesWhenRecallPathStillExceedsLowWatermark() {
        String followUp = "继续检查 Redis，不得修改配置。";
        var history = longHistory();
        var requests = new ArrayList<List<ChatMessage>>();
        AtomicReference<List<ChatMessage>> summaryRequest = new AtomicReference<>();
        var budget = new TokenBudget(withInputTokens(history, followUp) + 50, 0, 0, 0);
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent(answering(requests), scheduler, budget, null);
            enableRecall(agent);
            agent.setCompactionPolicy(new ContextCompactionPolicy(.8, .5, 3, 600, 24000));
            agent.setCompactor(new ConversationHistoryCompactor((m, t, l, c) -> {
                summaryRequest.set(m);
                return new ChatResponse("旧工作已完成", TokenUsage.unknown());
            }));
            agent.restoreHistory(history);
            assertEquals(RunStatus.COMPLETED, agent.run(followUp, event -> {}, new CancellationToken()).status());

            var report = agent.lastCompactionReport();
            assertEquals(COMPACTED, report.status());
            assertEquals(1, report.foldedToolCount());
            assertEquals(3, report.summarizedGroups());
            assertTrue(report.usageRatioAfter() <= .5);
            assertTrue(summaryRequest.get().getLast().content().contains("\"folded\":true"));
            var request = requests.getFirst();
            assertTrue(request.stream().anyMatch(m -> m.content().contains("Redis 持久化配置已审核")));
            assertTrue(budget.remainingInputTokens(request, List.of()) >= 0);
            var summary = agent.history().get(1);
            assertEquals(ChatMessage.Role.USER, summary.role());
            assertTrue(summary.content().contains("检查 Redis"));
            assertTrue(summary.content().contains("不得修改配置"));
            for (int i = 0; i < 3; i++) assertSame(history.get(5 + i), agent.history().get(2 + i));
        }
    }

    @Test
    void automaticFallbackKeepsFoldsButExplicitFailureKeepsEntireCommittedSnapshot() {
        var history = longHistory();
        String followUp = "继续处理";
        var budget = new TokenBudget(withInputTokens(history, followUp) + 50, 0, 0, 0);
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent(answering(new ArrayList<>()), scheduler, budget, null);
            agent.setCompactionPolicy(new ContextCompactionPolicy(.8, .5, 2, 600, 24000));
            agent.setCompactor(new ConversationHistoryCompactor((m, t, l, c) -> {
                throw new IllegalStateException("Bearer synthetic-private-token");
            }));
            agent.restoreHistory(history);
            var snapshot = agent.history();
            var manual = agent.compactHistoryNow(new CancellationToken());
            assertEquals(FAILED_PRESERVED, manual.status());
            assertSame(snapshot, agent.history());
            assertEquals(manual.beforeTokens(), manual.afterTokens());
            assertFalse(manual.detail().contains("synthetic-private-token"));

            agent.setCompactionPolicy(new ContextCompactionPolicy(.8, .5, 3, 600, 24000));
            assertEquals(RunStatus.COMPLETED, agent.run(followUp, event -> {}, new CancellationToken()).status());
            var automatic = agent.lastCompactionReport();
            assertEquals(PARTIAL_FALLBACK, automatic.status());
            assertEquals(1, automatic.foldedToolCount());
            assertEquals(0, automatic.summarizedGroups());
            assertTrue(automatic.afterTokens() < automatic.beforeTokens());
            assertTrue(agent.history().get(4).content().contains("\"folded\":true"));
        }
    }

    @Test
    void calibratesWithRawTokensForTheActualRequestIncludingRecalledMemory() {
        var budget = new TokenBudget(16000, 0, 0, 0);
        LlmClient client = (messages, tools, listener, token) -> {
            assertTrue(messages.stream().anyMatch(m -> m.content().contains("Redis 持久化配置已审核")));
            int raw = budget.estimateRequestInputTokens(messages, tools);
            return new ChatResponse("完成", new TokenUsage(raw * 2, 99, true));
        };
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent(client, scheduler, budget, null);
            enableRecall(agent);
            assertEquals(RunStatus.COMPLETED, agent.run("Redis", event -> {}, new CancellationToken()).status());
            assertEquals(1.3, budget.calibrationFactor(), 1e-9);
            agent.setClient(client);
            assertEquals(1.0, budget.calibrationFactor());
            assertEquals(client.capabilities().maxContextWindow(), budget.getContextWindow());
        }
    }

    @Test
    void rejectsRequestWhenCalibratedEstimateExceedsTheLimitButRawEstimateFits() {
        var budget = new TokenBudget(500, 0, 0, 0);
        String question = "检查上下文。" + "正文".repeat(250);
        var messages = List.of(rules, ChatMessage.user(question));
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent((m, t, l, c) -> fail("校准后超预算时不能请求模型"), scheduler, budget, null);
            enableRecall(agent);
            agent.restoreCalibration(2.5);
            assertEquals(2.5, agent.calibrationFactor());
            assertTrue(budget.remainingInputTokens(messages, List.of()) > 0);
            assertTrue(budget.remainingCalibratedInputTokens(messages, List.of()) < 0);
            assertEquals("CONTEXT_BUDGET", agent.run(question, event -> {}, new CancellationToken()).reason());
            assertEquals(List.of(rules), agent.history());
        }
    }

    @Test
    void trimsRecallToTheStricterCalibratedBudgetBeforeSending() {
        String input = "Redis " + "详情".repeat(220);
        var base = List.of(rules, ChatMessage.user(input));
        int baseTokens = TokenBudget.estimateTokens(base);
        var budget = new TokenBudget(2 * baseTokens + 18, 0, 0, 0);
        var requests = new ArrayList<List<ChatMessage>>();
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent(answering(requests), scheduler, budget, null);
            enableRecall(agent);
            agent.restoreCalibration(2.0);
            assertTrue(budget.remainingInputTokens(base, List.of()) > 100);
            assertEquals(18, budget.remainingCalibratedInputTokens(base, List.of()));
            assertEquals(RunStatus.COMPLETED, agent.run(input, event -> {}, new CancellationToken()).status());
            assertEquals(base, requests.getFirst());
            assertTrue(agent.lastMemoryRecall().budgetLimited());
            assertTrue(agent.lastMemoryRecall().selected().isEmpty());
        }
    }

    @Test
    void pinsShortIntentAndConstraintsWithoutFencedCodeOrStackFrames() {
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var budget = new TokenBudget(40_000, 0, 0, 0);
            var agent = agent(answering(new ArrayList<>()), scheduler, budget, null);
            agent.setCompactionPolicy(new ContextCompactionPolicy(.8, .5, 1, 600, 24000));
            agent.setCompactor(new ConversationHistoryCompactor((m, t, l, c) ->
                    new ChatResponse("已记录故障现象", TokenUsage.unknown())));
            String initial = "修复请求超时。\n"
                    + "2026-12-02 13:00:00 [ERROR] 未加围栏的日志标记\n"
                    + "java.lang.IllegalStateException: 堆栈标记\n"
                    + "    at com.example.App.run(App.java:3)\n"
                    + "```java\n" + "禁止处理此代码标记\n".repeat(400) + "```\n\n"
                    + "不要修改客户端接口。\n" + "背景正文".repeat(400);
            agent.recordExternalTurn(initial, "初步分析".repeat(150));
            agent.recordExternalTurn("普通追问。\n必须先运行回归测试。", "当前结果");
            agent.recordExternalTurn("禁止变更其他文件。\n必须保留日志" + "甲".repeat(500)
                    + "\n必须记录验证细节" + "乙".repeat(700), "后续结果");
            assertEquals(COMPACTED, agent.compactHistoryNow(new CancellationToken()).status());
            String pinned = ConversationHistoryCompactor.pinnedGoalFromSummary(agent.history().get(1));
            assertTrue(pinned.startsWith("修复请求超时。"));
            assertTrue(pinned.contains("不要修改客户端接口。"));
            assertTrue(pinned.contains("必须先运行回归测试。"));
            assertTrue(pinned.contains("禁止变更其他文件。"));
            assertFalse(pinned.contains("堆栈标记"));
            assertFalse(pinned.contains("日志标记"));
            assertFalse(pinned.contains("App.java"));
            assertFalse(pinned.contains("此代码标记"));
            assertFalse(pinned.contains("普通追问"));
            assertFalse(pinned.contains("背景正文"));
            assertEquals(1_000, pinned.length());
        }
    }

    @Test
    void removesPreviousImagesFromCommittedHistoryButKeepsTheCurrentImage() {
        var requests = new ArrayList<List<ChatMessage>>();
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent(answering(requests), scheduler, new TokenBudget(16_000, 0, 0, 0), null);
            var first = ChatMessage.user(List.of(ContentPart.text("查看第一张图片"), ContentPart.imageBase64("AAAA", "image/png")));
            var second = ChatMessage.user(List.of(ContentPart.text("查看第二张图片"), ContentPart.imageBase64("BBBB", "image/png")));
            assertEquals(RunStatus.COMPLETED, agent.runMessage(first, event -> {}, new CancellationToken()).status());
            assertSame(first, agent.history().get(1));
            assertEquals(RunStatus.COMPLETED, agent.runMessage(second, event -> {}, new CancellationToken()).status());
            assertFalse(requests.getLast().get(1).hasImages());
            assertFalse(agent.history().get(1).hasImages());
            assertTrue(agent.history().get(1).content().contains("历史图片附件已省略"));
            assertFalse(mapper.valueToTree(agent.history()).toString().contains("AAAA"));
            assertSame(second, agent.history().get(3));
            assertSame(second, requests.getLast().getLast());
        }
    }

    @Test
    void manualCompactionPreservesPinnedGoalAcrossRestoreAndClearResetsItAndCalibration() {
        var budget = new TokenBudget(16000, 0, 0, 0);
        AtomicInteger summaries = new AtomicInteger();
        LlmClient summarizer = (m, t, l, c) ->
                new ChatResponse("已验证第 " + summaries.incrementAndGet() + " 个阶段", TokenUsage.unknown());
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent(answering(new ArrayList<>()), scheduler, budget, null);
            agent.setCompactionPolicy(new ContextCompactionPolicy(.8, .5, 2, 600, 24000));
            agent.setCompactor(new ConversationHistoryCompactor(summarizer));
            agent.recordExternalTurn("编写回归测试", "早期验证".repeat(200));
            agent.recordExternalTurn("继续阅读。禁止改动 pom.xml。", "中期验证".repeat(200));
            agent.recordExternalTurn("最近追问", "最近答案");
            var recent = agent.history().subList(5, 7);
            assertEquals(COMPACTED, agent.compactHistoryNow(new CancellationToken()).status());
            assertEquals(recent, agent.history().subList(2, 4));
            assertTrue(agent.history().get(1).content().contains("编写回归测试"));
            assertTrue(agent.history().get(1).content().contains("禁止改动 pom.xml。"));
            assertFalse(ConversationHistoryCompactor.pinnedGoalFromSummary(agent.history().get(1)).contains("继续阅读"));

            agent.restoreHistory(agent.history());
            agent.recordExternalTurn("进一步核对", "补充验证".repeat(200));
            agent.recordExternalTurn("总结", "新的近期结论");
            assertEquals(COMPACTED, agent.compactHistoryNow(new CancellationToken()).status());
            assertEquals(2, summaries.get());
            assertEquals(1, agent.history().stream().filter(ConversationTurnGrouper::isCompactionSummaryMessage).count());
            assertTrue(agent.history().get(1).content().contains("禁止改动 pom.xml。"));

            budget.recordActualUsage(200, new TokenUsage(400, 0, true));
            agent.clearHistory();
            assertEquals(1.0, budget.calibrationFactor());
            assertNull(agent.lastCompactionReport());
            assertEquals(List.of(rules), agent.history());
            agent.recordExternalTurn("新目标", "新历史".repeat(300));
            agent.recordExternalTurn("新追问", "新回答");
            assertEquals(COMPACTED, agent.compactHistoryNow(new CancellationToken()).status());
            assertEquals("新目标", ConversationHistoryCompactor.pinnedGoalFromSummary(agent.history().get(1)));
        }
    }

    @Test
    void manualCancellationDuringSummaryDoesNotCommitAnyChanges() {
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent(answering(new ArrayList<>()), scheduler, new TokenBudget(2200, 0, 0, 0), null);
            agent.setCompactionPolicy(new ContextCompactionPolicy(.8, .5, 2, 600, 24000));
            agent.restoreHistory(longHistory());
            var original = agent.history();
            agent.setCompactor(new ConversationHistoryCompactor((m, t, l, token) -> {
                token.cancel();
                return new ChatResponse("迟到的摘要", TokenUsage.unknown());
            }));
            var result = agent.compactHistoryNow(new CancellationToken());
            assertEquals(FAILED_PRESERVED, result.status());
            assertTrue(result.detail().contains("取消"));
            assertSame(original, agent.history());
        }
    }

    @Test
    void storesRedactedOversizedObservationBeforeItEntersHistory() throws Exception {
        var toolCall = new ToolCall("overflow", "execute_command", "{}");
        AtomicInteger requests = new AtomicInteger();
        LlmClient client = (m, t, l, c) -> {
            if (requests.getAndIncrement() == 0) return new ChatResponse("", List.of(toolCall), TokenUsage.unknown());
            return new ChatResponse("已处理", TokenUsage.unknown());
        };
        ToolExecutor executor = (call, token) -> new ToolResult(call.id(), call.name(), ToolResultStatus.SUCCESS,
                "完成", mapper.createObjectNode().put("stdout", "Bearer synthetic-secret " + "输出".repeat(800)),
                1, false, 0, "");
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent(client, scheduler, new TokenBudget(6000, 0, 0, 0), executor);
            agent.setCompactionPolicy(new ContextCompactionPolicy(.8, .5, 5, 600, 1024));
            assertEquals(RunStatus.COMPLETED, agent.run("运行工具", event -> {}, new CancellationToken()).status());
            String observation = agent.history().get(3).content();
            var metadata = mapper.readTree(observation);
            Path overflow = Path.of(metadata.at("/data/overflow_file").asText());
            assertEquals(workspace.resolve(".xhlcli/cache/tool-overflow"), overflow.getParent());
            assertTrue(metadata.path("truncated").asBoolean());
            assertFalse(observation.contains("synthetic-secret"));
            assertFalse(Files.readString(overflow).contains("synthetic-secret"));
            assertEquals(1, agent.lastCompactionReport().overflowedToolCount());
        }
    }

    @Test
    void countsAResultArchivedByToolResultBudgetWithoutCreatingASecondFile() throws Exception {
        var call = new ToolCall("archived", "read_file", "{}");
        var requests = new AtomicInteger();
        var resultBudget = ToolResultBudget.forProject(mapper, workspace, text -> text);
        ToolExecutor executor = (tool, token) -> resultBudget.apply(new ToolResult(tool.id(), tool.name(),
                ToolResultStatus.SUCCESS, "原始内容".repeat(2800) + "原文尾部", mapper.createObjectNode(), 0, false, 0, ""));
        LlmClient client = (m, t, l, c) -> requests.getAndIncrement() == 0
                ? new ChatResponse("", List.of(call), TokenUsage.unknown()) : new ChatResponse("完成", TokenUsage.unknown());
        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var agent = agent(client, scheduler, new TokenBudget(16_000, 0, 0, 0), executor);
            assertEquals(RunStatus.COMPLETED, agent.run("读取长文件", event -> {}, new CancellationToken()).status());
            assertEquals(1, agent.lastCompactionReport().overflowedToolCount());
            var observation = mapper.readTree(agent.history().get(3).content());
            Path file = Path.of(observation.at("/data/overflow_file").asText());
            assertTrue(mapper.readTree(file.toFile()).path("summary").asText().endsWith("原文尾部"));
            try (var files = Files.list(file.getParent())) {
                assertEquals(1, files.count());
            }
        }
    }

    private ArrayList<ChatMessage> longHistory() {
        var history = new ArrayList<>(List.of(rules, ChatMessage.user("检查 Redis"),
                ChatMessage.assistant("此前的版本说明".repeat(390))));
        tool(history, "older", "execute_command", "{}", "可折叠日志".repeat(200));
        history.add(ChatMessage.user("请保留近期这次定位"));
        tool(history, "recent", "read_file", "{\"path\":\"a\"}", "近期文件内容");
        return history;
    }

    private void tool(List<ChatMessage> history, String id, String name, String arguments, String data) {
        history.add(ChatMessage.assistant("", List.of(new ToolCall(id, name, arguments))));
        var result = new ToolResult(id, name, ToolResultStatus.SUCCESS, "操作完成",
                mapper.createObjectNode().put("body", data), 0, false, 0, "");
        history.add(ChatMessage.tool(id, result.observationJson(mapper)));
    }

    private int withInputTokens(List<ChatMessage> history, String input) {
        return TokenBudget.estimateTokens(history) + TokenBudget.estimateTokens(ChatMessage.user(input));
    }

    private void enableRecall(ReactAgent agent) {
        var memory = new MemoryManager(workspace.resolve("global"), workspace.resolve("project"));
        memory.saveProject("Redis 持久化配置已审核", "user");
        agent.setMemoryRecall(memory, MemoryRecallSettings.defaults());
    }

    private LlmClient answering(List<List<ChatMessage>> requests) {
        return (messages, tools, listener, token) -> {
            requests.add(messages);
            return new ChatResponse("完成", TokenUsage.unknown());
        };
    }

    private ReactAgent agent(LlmClient client, ScheduledTimeoutScheduler scheduler, TokenBudget budget, ToolExecutor executor) {
        var agent = new ReactAgent(rules, client, executor == null ? (call, token) -> {
            throw new AssertionError("无需执行新工具");
        } : executor, List.of(), new RunLimits(5, Duration.ofSeconds(10)), scheduler, mapper,
                Clock.systemUTC(), () -> "compaction-test");
        agent.setProjectDirectory(workspace);
        agent.setContextAssembler(new ContextAssembler(budget));
        return agent;
    }
}
