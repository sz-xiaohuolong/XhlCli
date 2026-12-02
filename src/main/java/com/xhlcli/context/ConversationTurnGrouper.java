package com.xhlcli.context;

import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.ToolCall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ConversationTurnGrouper {
    public static final String SUMMARY_MARKER = "【上下文压缩摘要】";
    public static final String LEGACY_SUMMARY_MARKER = "【之前会话的压缩摘要】";

    private ConversationTurnGrouper() {}

    public record MessageGroup(int startIndex, int endIndexExclusive, List<ChatMessage> messages,
                               boolean hasToolCalls, boolean compactionSummary) {
        public MessageGroup {
            messages = List.copyOf(messages);
        }
    }

    public static List<MessageGroup> group(List<ChatMessage> messages) {
        List<MessageGroup> groups = new ArrayList<>();
        int start = 0;
        while (start < messages.size()) {
            ChatMessage first = messages.get(start);
            if (first.role() == ChatMessage.Role.SYSTEM) {
                start++;
                continue;
            }
            int end = start + 1;
            boolean hasToolCalls = !first.toolCalls().isEmpty();
            if (hasToolCalls || first.role() == ChatMessage.Role.TOOL) {
                while (end < messages.size() && messages.get(end).role() == ChatMessage.Role.TOOL) {
                    end++;
                }
            }
            groups.add(new MessageGroup(start, end, messages.subList(start, end),
                    hasToolCalls, isCompactionSummaryMessage(first)));
            start = end;
        }
        return List.copyOf(groups);
    }

    public static boolean isCompactionSummaryMessage(ChatMessage message) {
        String content = message.content();
        return switch (message.role()) {
            case USER -> startsWithMarker(content, SUMMARY_MARKER) || startsWithMarker(content, LEGACY_SUMMARY_MARKER);
            case SYSTEM -> startsWithMarker(content, LEGACY_SUMMARY_MARKER);
            default -> false;
        };
    }

    private static boolean startsWithMarker(String content, String marker) {
        return content.equals(marker) || content.startsWith(marker + "\n");
    }

    public static Map<String, ToolCall> indexToolCalls(List<ChatMessage> messages) {
        Map<String, ToolCall> calls = new HashMap<>();
        for (ChatMessage message : messages) {
            for (ToolCall call : message.toolCalls()) {
                calls.put(call.id(), call);
            }
        }
        return Map.copyOf(calls);
    }
}
