package com.xhlcli.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.agent.ReactAgent;
import com.xhlcli.agent.RunLimits;
import com.xhlcli.agent.ScheduledTimeoutScheduler;
import com.xhlcli.context.ConversationTurnGrouper;
import com.xhlcli.context.TokenBudget;
import com.xhlcli.llm.CancellationToken;
import com.xhlcli.llm.LlmClient;
import com.xhlcli.llm.LlmErrorType;
import com.xhlcli.llm.LlmException;
import com.xhlcli.llm.ModelCapabilities;
import com.xhlcli.llm.StreamListener;
import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.ChatResponse;
import com.xhlcli.model.ContentPart;
import com.xhlcli.model.TokenUsage;
import com.xhlcli.model.ToolCall;
import com.xhlcli.model.ToolDefinition;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ConversationHistoryCompactorTest {

    @Test
    void testCompactDoesNotSplitToolCallAndResult() {
        LlmClient fakeClient = new LlmClient() {
            @Override
            public ChatResponse stream(List<ChatMessage> messages, List<ToolDefinition> tools, StreamListener listener, CancellationToken cancellationToken) throws LlmException {
                return new ChatResponse("Fake summary", new TokenUsage(10, 10, false));
            }
        };

        ConversationHistoryCompactor compactor = new ConversationHistoryCompactor(fakeClient);

        List<ChatMessage> history = List.of(
                ChatMessage.user("msg 1"),
                ChatMessage.assistant("msg 2"),
                ChatMessage.user("msg 3"),
                ChatMessage.assistant("tool call", List.of(new com.xhlcli.model.ToolCall("call_1", "test", "{}"))),
                ChatMessage.tool("call_1", "tool result 1"),
                ChatMessage.tool("call_2", "tool result 2") // Assume multiple tools in one call
        );

        // Try to keep last 2 messages. The last 2 are tool results.
        // It should shift splitIndex back to include the assistant message that initiated them.
        List<ChatMessage> compacted = compactor.compact(history, 2);
        
        // Before compacting: size = 6
        // Keep 2 originally means split at index 4 (tool_result 1). But since index 4 is TOOL, and index 3 is ASSISTANT with tool calls, 
        // the split should be at index 3.
        // So it compacts index 0,1,2 into 1 summary message.
        // The remaining are index 3,4,5. Total 4 messages.
        assertEquals(4, compacted.size());
        assertEquals("【之前会话的压缩摘要】\nFake summary", compacted.get(0).content());
        assertEquals(ChatMessage.Role.ASSISTANT, compacted.get(1).role());
        assertEquals(ChatMessage.Role.TOOL, compacted.get(2).role());
        assertEquals(ChatMessage.Role.TOOL, compacted.get(3).role());
    }

    @Test
    void bothApisPreserveOriginalHistoryOnFailureTimeoutOrBlankResponse() {
        List<ChatMessage> history = List.of(ChatMessage.user("目标"), ChatMessage.assistant("历史"),
                ChatMessage.user("继续"), ChatMessage.assistant("回答"));
        List<LlmClient> failures = List.of(
                (messages, tools, listener, token) -> { throw new IllegalStateException("token=private-key"); },
                (messages, tools, listener, token) -> { throw new LlmException(LlmErrorType.TIMEOUT, "超时", false, false); },
                (messages, tools, listener, token) -> new ChatResponse("未结束的半段摘要", List.of(), TokenUsage.unknown(), "", false),
                (messages, tools, listener, token) -> new ChatResponse("  ", TokenUsage.unknown()));

        for (LlmClient client : failures) {
            var compactor = new ConversationHistoryCompactor(client);
            assertEquals(history, compactor.compact(history, 1));
            var result = compactor.compactLayered(history, 1, "目标", new CancellationToken());
            assertFalse(result.compacted());
            assertEquals(0, result.summarizedGroupCount());
            assertEquals(history, result.compactedNonSystemMessages());
            assertFalse(result.detail().contains("private-key"));
        }
    }

    @Test
    void cancellationBeforeAndDuringSummaryPreservesEveryOriginalMessage() {
        var history = List.of(ChatMessage.user("目标"), ChatMessage.assistant("历史"),
                ChatMessage.user("继续"), ChatMessage.assistant("回答"));
        var preCancelled = new CancellationToken();
        preCancelled.cancel();
        var compactor = new ConversationHistoryCompactor((messages, tools, listener, token) -> {
            fail("预先取消时不能调用摘要模型");
            return null;
        });
        assertEquals(history, compactor.compactLayered(history, 1, "", preCancelled).compactedNonSystemMessages());

        compactor.setClient((messages, tools, listener, token) -> {
            token.cancel();
            return new ChatResponse("迟到的摘要", TokenUsage.unknown());
        });
        var result = compactor.compactLayered(history, 1, "", new CancellationToken());
        assertFalse(result.compacted());
        assertEquals(history, result.compactedNonSystemMessages());
        assertTrue(result.detail().contains("取消"));
    }

    @Test
    void rollsOldSummaryIntoOneUserSummaryAndPreservesAnchorAndParallelGroup() {
        var prior = ChatMessage.user("【上下文压缩摘要】\n旧摘要中的决策和证据");
        List<ToolCall> calls = List.of(
                new ToolCall("one", "read_file", "{}"), new ToolCall("two", "git_diff", "{}"),
                new ToolCall("three", "grep_code", "{}"), new ToolCall("four", "list_files", "{}"));
        var recent = List.of(ChatMessage.assistant("", calls), ChatMessage.tool("one", "文件"),
                ChatMessage.tool("two", "差异"), ChatMessage.tool("three", "搜索"), ChatMessage.tool("four", "列表"),
                ChatMessage.user("最近的问题"));
        var history = new java.util.ArrayList<>(List.of(ChatMessage.system("不参与摘要的系统规则"), prior,
                ChatMessage.assistant("旧阶段结果"), ChatMessage.user("旧阶段补充 API_KEY=temporary-key")));
        history.addAll(recent);
        var request = new AtomicReference<List<ChatMessage>>();
        LlmClient client = (messages, tools, listener, token) -> {
            request.set(messages);
            return new ChatResponse("## 关键决策与技术约定\n已合并旧证据 Bearer mock-token", TokenUsage.unknown());
        };

        String goal = "最初目标\n禁止修改配置。password=mock-password";
        var result = new ConversationHistoryCompactor(client).compactLayered(history, 2, goal, new CancellationToken());
        assertTrue(result.compacted());
        assertEquals(3, result.summarizedGroupCount());
        var compacted = result.compactedNonSystemMessages();
        var summary = compacted.getFirst();
        assertEquals(ChatMessage.Role.USER, summary.role());
        assertTrue(summary.content().contains("已合并旧证据"));
        assertTrue(summary.content().contains("核心目标与约束"));
        assertTrue(summary.content().contains("验证状态与失败原因"));
        assertTrue(summary.content().contains("当前未完成事项与下一步"));
        assertEquals("最初目标\n禁止修改配置。password=***", ConversationHistoryCompactor.pinnedGoalFromSummary(summary));
        assertFalse(summary.content().contains("mock-token"));
        assertEquals(1, compacted.stream().filter(ConversationTurnGrouper::isCompactionSummaryMessage).count());
        for (int i = 0; i < recent.size(); i++) assertSame(recent.get(i), compacted.get(i + 1));
        assertTrue(request.get().getLast().content().contains("旧摘要中的决策和证据"));
        assertTrue(request.get().getLast().content().contains("旧阶段结果"));
        assertFalse(request.get().getLast().content().contains("temporary-key"));
        assertFalse(request.get().getLast().content().contains("mock-password"));
        assertFalse(request.get().toString().contains("不参与摘要的系统规则"));

        try (var scheduler = new ScheduledTimeoutScheduler()) {
            var system = ChatMessage.system("当前系统规则");
            var agent = new ReactAgent(system, client, (call, token) -> null, List.of(),
                    new RunLimits(5, Duration.ofSeconds(3)), scheduler, new ObjectMapper(), Clock.systemUTC(), () -> "restore");
            assertDoesNotThrow(() -> agent.restoreHistory(compacted));
            assertSame(system, agent.history().getFirst());
            assertEquals(compacted, agent.history().subList(1, agent.history().size()));
        }
    }

    @Test
    void oneReplaceableGroupDoesNotTriggerSummary() {
        var compactor = new ConversationHistoryCompactor((messages, tools, listener, token) -> {
            fail("仅有一个可替换的组时不能调用模型");
            return null;
        });
        var history = List.of(ChatMessage.user("历史"), ChatMessage.assistant("近期"));
        var result = compactor.compactLayered(history, 1, "", new CancellationToken());
        assertFalse(result.compacted());
        assertEquals(history, result.compactedNonSystemMessages());
    }

    @Test
    void headingOnlySummaryPreservesHistoryAndDoesNotCountThePinnedGoalAsContent() {
        var history = List.of(ChatMessage.user("初始问题"), ChatMessage.assistant("历史"),
                ChatMessage.user("近期问题"), ChatMessage.assistant("回答"));
        var compactor = new ConversationHistoryCompactor((m, t, l, c) -> new ChatResponse("""
                ## 核心目标与约束
                ## 已完成事项与修改文件
                ## 关键决策与技术约定
                ## 验证状态与失败原因
                ## 当前未完成事项与下一步
                """, TokenUsage.unknown()));
        var result = compactor.compactLayered(history, 1, "保留配置", new CancellationToken());
        assertFalse(result.compacted());
        assertEquals(history, result.compactedNonSystemMessages());
    }

    @Test
    void cancellationWhileRedactingSummaryAlsoRollsBack() {
        var history = List.of(ChatMessage.user("初始问题"), ChatMessage.assistant("历史"),
                ChatMessage.user("近期问题"), ChatMessage.assistant("回答"));
        var cancellation = new CancellationToken();
        var compactor = new ConversationHistoryCompactor((m, t, l, c) ->
                new ChatResponse("待脱敏摘要", TokenUsage.unknown()));
        var result = compactor.compactLayered(history, 1, "", cancellation, text -> {
            if (text.equals("待脱敏摘要")) cancellation.cancel();
            return text;
        }, null);
        assertFalse(result.compacted());
        assertEquals(history, result.compactedNonSystemMessages());
    }

    @Test
    void preservesTheOriginalInFlightMessageAndImageWhenItsToolIterationsAreSummarized() {
        var active = ChatMessage.user("请识别屏幕上的问题", List.of(
                ContentPart.text("请识别屏幕上的问题"), ContentPart.imageBase64("AAAA", "image/png")));
        var oldTool = ChatMessage.assistant("", List.of(new ToolCall("old", "read_file", "{}")));
        var recentTool = ChatMessage.assistant("", List.of(new ToolCall("recent", "read_file", "{}")));
        var history = List.of(active, oldTool, ChatMessage.tool("old", "较早的定位记录"),
                recentTool, ChatMessage.tool("recent", "刚得到的证据"));
        var compactor = new ConversationHistoryCompactor((m, t, l, c) -> {
            assertTrue(m.getLast().content().contains("较早的定位记录"));
            return new ChatResponse("已完成早期定位", TokenUsage.unknown());
        });
        var result = compactor.compactLayered(history, 1, "", new CancellationToken(), text -> text, active);
        assertTrue(result.compacted());
        assertEquals(1, result.summarizedGroupCount());
        assertSame(active, result.compactedNonSystemMessages().get(1));
        assertTrue(result.compactedNonSystemMessages().get(1).hasImages());
        assertSame(recentTool, result.compactedNonSystemMessages().get(2));
    }

    @Test
    void chunksAFormerLargeModelHistoryWithoutSplittingToolGroupsAndRollsBackIfALaterChunkFails() {
        List<ChatMessage> history = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            history.add(ChatMessage.assistant("", List.of(new ToolCall("read-" + i, "read_file", "{}"))));
            history.add(ChatMessage.tool("read-" + i, ("输出第" + i + "份").repeat(145)));
        }
        history.add(ChatMessage.user("保留最近提问"));
        List<String> transcripts = new ArrayList<>();
        LlmClient chunkClient = smallWindowClient((messages, tools, listener, token) -> {
            assertTrue(TokenBudget.estimateTokens(messages) <= 600);
            assertTrue(tools.isEmpty());
            transcripts.add(messages.getLast().content());
            return new ChatResponse("第 " + transcripts.size() + " 段已归纳", TokenUsage.unknown());
        });
        var compactor = new ConversationHistoryCompactor(chunkClient);
        var result = compactor.compactLayered(history, 1, "检查文件", new CancellationToken());
        assertTrue(result.compacted());
        assertEquals(3, result.summarizedGroupCount());
        assertEquals(3, transcripts.size());
        for (int i = 0; i < transcripts.size(); i++) {
            String transcript = transcripts.get(i);
            assertTrue(transcript.contains("read_file [read-" + i + "]"));
            assertTrue(transcript.contains("tool [read-" + i + "]"));
            if (i > 0) assertTrue(transcript.contains("第 " + i + " 段已归纳"));
        }
        assertEquals(2, result.compactedNonSystemMessages().size());
        assertSame(history.getLast(), result.compactedNonSystemMessages().getLast());

        transcripts.clear();
        compactor.setClient(smallWindowClient((messages, tools, listener, token) -> {
            if (!transcripts.isEmpty()) return new ChatResponse("断流", List.of(), TokenUsage.unknown(), "", false);
            return chunkClient.stream(messages, tools, listener, token);
        }));
        var rollback = compactor.compactLayered(history, 1, "检查文件", new CancellationToken());
        assertFalse(rollback.compacted());
        assertEquals(history, rollback.compactedNonSystemMessages());
    }

    @Test
    void tooLargeIndivisibleGroupPreservesTheWholeHistoryWithoutCallingTheModel() {
        var compactor = new ConversationHistoryCompactor(smallWindowClient((m, t, l, c) ->
                fail("单组超预算时不发模型请求")));
        var history = List.of(ChatMessage.user("检查输出"),
                ChatMessage.assistant("", List.of(new ToolCall("read", "read_file", "{}"))),
                ChatMessage.tool("read", "文件内容".repeat(700)), ChatMessage.user("最近提问"));
        var result = compactor.compactLayered(history, 1, "", new CancellationToken());
        assertFalse(result.compacted());
        assertTrue(result.detail().contains("单个历史消息组"));
        assertEquals(history, result.compactedNonSystemMessages());
    }

    @Test
    void separatelySummarizesANearLimitGroupBeforeMergingBothSummaries() {
        List<String> transcripts = new ArrayList<>();
        var client = smallWindowClient((messages, tools, listener, token) -> {
            assertTrue(TokenBudget.estimateTokens(messages) <= 600);
            transcripts.add(messages.getLast().content());
            return new ChatResponse("摘要片段" + transcripts.size(), TokenUsage.unknown());
        });
        var history = List.of(ChatMessage.user("先前工作".repeat(180)),
                ChatMessage.assistant("第二组原文" + "乙".repeat(1_275)), ChatMessage.user("保留的问题"));
        var result = new ConversationHistoryCompactor(client).compactLayered(history, 1, "", new CancellationToken());
        assertTrue(result.compacted(), result.detail());
        assertEquals(3, transcripts.size());
        assertTrue(transcripts.get(1).contains("第二组原文"));
        assertFalse(transcripts.get(1).contains("摘要片段1"));
        assertTrue(transcripts.get(2).contains("摘要片段1"));
        assertTrue(transcripts.get(2).contains("摘要片段2"));
    }

    private static LlmClient smallWindowClient(LlmClient delegate) {
        return new LlmClient() {
            @Override public ModelCapabilities capabilities() {
                return ModelCapabilities.textOnly(800);
            }

            @Override public ChatResponse stream(List<ChatMessage> messages, List<ToolDefinition> tools,
                                                 StreamListener listener, CancellationToken cancellation) throws LlmException {
                return delegate.stream(messages, tools, listener, cancellation);
            }
        };
    }
}
