package com.xhlcli.context;

import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.ToolCall;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConversationTurnGrouperTest {
    @Test
    void groupsParallelResultsAndKeepsOriginalIndices() {
        var first = new ToolCall("a", "read_file", "{\"path\":\"a\"}");
        var second = new ToolCall("b", "git_diff", "{}");
        var messages = List.of(ChatMessage.system("规则"), ChatMessage.user("请求"),
                ChatMessage.assistant("", List.of(first, second)),
                ChatMessage.tool("b", "差异"), ChatMessage.tool("a", "文件内容"),
                ChatMessage.assistant("回答"));
        var groups = ConversationTurnGrouper.group(messages);
        assertEquals(3, groups.size());
        assertEquals(new ConversationTurnGrouper.MessageGroup(2, 5, messages.subList(2, 5), true, false),
                groups.get(1));
        assertSame(messages.get(3), groups.get(1).messages().get(1));
        assertEquals(Map.of("a", first, "b", second), ConversationTurnGrouper.indexToolCalls(messages));
    }

    @Test
    void recognizesBothSummaryPrefixesAndSkipsSystemMessages() {
        var current = ChatMessage.user("【上下文压缩摘要】\n已完成");
        var old = ChatMessage.user("【之前会话的压缩摘要】\n旧历史");
        var legacySystem = ChatMessage.system(old.content());
        var quoted = ChatMessage.user("请解释【上下文压缩摘要】");
        var groups = ConversationTurnGrouper.group(List.of(legacySystem, current, old, quoted));
        assertTrue(ConversationTurnGrouper.isCompactionSummaryMessage(legacySystem));
        assertEquals(List.of(true, true, false), groups.stream().map(g -> g.compactionSummary()).toList());
        assertEquals(1, groups.getFirst().startIndex());
    }

    @Test
    void keepsContiguousLegacyToolRowsTogetherEvenWhenAnIdDoesNotMatch() {
        var assistant = ChatMessage.assistant("", List.of(new ToolCall("a", "read_file", "{}")));
        var messages = List.of(assistant, ChatMessage.tool("a", "文件"), ChatMessage.tool("旧标识", "旧结果"));
        assertEquals(messages, ConversationTurnGrouper.group(messages).getFirst().messages());
    }
}
