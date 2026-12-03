package com.xhlcli.context;

import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.TokenUsage;
import com.xhlcli.model.ToolCall;
import com.xhlcli.model.ToolDefinition;

import java.util.List;

/**
 * Token 预算管理器。
 * 负责估算并维护单次请求的上下文资源限制。
 */
public class TokenBudget {
    private volatile int contextWindow;
    private volatile int reservedForResponse;
    private volatile int reservedForSystem;
    private volatile int reservedForTools;
    private volatile double calibrationFactor = 1.0;

    public TokenBudget(int contextWindow, int reservedForResponse, int reservedForSystem, int reservedForTools) {
        this.contextWindow = contextWindow;
        this.reservedForResponse = reservedForResponse;
        this.reservedForSystem = reservedForSystem;
        this.reservedForTools = reservedForTools;
    }
    
    public TokenBudget(int contextWindow) {
        this(contextWindow, 2000, 500, 1000);
    }

    public synchronized void updateContextWindow(int newContextWindow) {
        if (newContextWindow <= 0) {
            throw new IllegalArgumentException("newContextWindow must be positive: " + newContextWindow);
        }
        this.contextWindow = newContextWindow;
        if (newContextWindow <= 16384) {
            this.reservedForResponse = Math.min(2000, newContextWindow / 4);
            this.reservedForSystem = Math.min(500, newContextWindow / 8);
            this.reservedForTools = Math.min(1000, newContextWindow / 8);
        } else {
            this.reservedForResponse = 2000;
            this.reservedForSystem = 500;
            this.reservedForTools = 1000;
        }
        resetCalibration();
    }

    public int getContextWindow() {
        return contextWindow;
    }

    public int getAvailableForConversation() {
        return contextWindow - reservedForSystem - reservedForTools - reservedForResponse;
    }

    public boolean isWithinBudget(List<ChatMessage> messages) {
        return estimateTokens(messages) <= getAvailableForConversation();
    }

    /** 实际消息已包含系统规则；不再用固定预留量代替实际系统/工具开销。 */
    public int remainingInputTokens(List<ChatMessage> messages, List<ToolDefinition> tools) {
        long remaining = (long) contextWindow - reservedForResponse - estimateTokens(messages) - toolSchemaTokens(tools);
        return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, remaining));
    }

    public int remainingCalibratedInputTokens(List<ChatMessage> messages, List<ToolDefinition> tools) {
        return effectiveInputLimit() - estimateCalibratedRequestInputTokens(messages, tools);
    }

    public int remainingHardBudget(List<ChatMessage> messages, List<ToolDefinition> tools) {
        return Math.min(remainingInputTokens(messages, tools), remainingCalibratedInputTokens(messages, tools));
    }

    public synchronized void recordActualUsage(int estimatedInputTokens, TokenUsage actualUsage) {
        if (actualUsage == null || !actualUsage.known() || actualUsage.inputTokens() <= 0 || estimatedInputTokens <= 0) {
            return;
        }
        double observedRatio = actualUsage.inputTokens() / (double) estimatedInputTokens;
        calibrationFactor = Math.clamp(0.7 * calibrationFactor + 0.3 * observedRatio, 0.5, 2.5);
    }

    public double calibrationFactor() {
        return calibrationFactor;
    }

    public synchronized void resetCalibration() {
        calibrationFactor = 1.0;
    }

    public synchronized void restoreCalibration(double factor) {
        calibrationFactor = Double.isNaN(factor) ? 1.0 : Math.clamp(factor, 0.5, 2.5);
    }

    public int effectiveInputLimit() {
        return Math.max(1, contextWindow - reservedForResponse);
    }

    public int estimateRequestInputTokens(List<ChatMessage> messages, List<ToolDefinition> tools) {
        return (int) Math.min(Integer.MAX_VALUE, (long) estimateTokens(messages) + toolSchemaTokens(tools));
    }

    public int estimateCalibratedRequestInputTokens(List<ChatMessage> messages, List<ToolDefinition> tools) {
        return (int) Math.ceil(estimateRequestInputTokens(messages, tools) * calibrationFactor);
    }

    public double usageRatio(List<ChatMessage> messages, List<ToolDefinition> tools) {
        return estimateCalibratedRequestInputTokens(messages, tools) / (double) effectiveInputLimit();
    }

    public int tokenThresholdForRatio(double ratio) {
        return Math.max(0, (int) Math.floor(effectiveInputLimit() * ratio));
    }

    public static int estimateToolSchemaTokens(List<ToolDefinition> tools) {
        return (int) Math.min(Integer.MAX_VALUE, toolSchemaTokens(tools));
    }

    private static long toolSchemaTokens(List<ToolDefinition> tools) {
        long tokens = 0;
        for (ToolDefinition tool : tools) {
            tokens += (long) estimateTokens(tool.name()) + estimateTokens(tool.description())
                    + estimateTokens(tool.parameters().toString()) + 16;
        }
        return tokens;
    }

    public static final int ESTIMATED_IMAGE_TOKENS = 1000;

    /**
     * 按字符数进行简易 Token 估算：通常 1 token 约 4 个英文字符或 1.5 个中文字符。
     * 此处使用一个保守的算法：1 token = 2.5 字符。
     */
    public static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return (int) Math.ceil(text.length() / 2.5);
    }

    public static int estimateTokens(ChatMessage msg) {
        if (msg == null) return 0;
        int total = 4; // per message overhead
        total += estimateTokens(msg.content());
        if (msg.hasImages()) {
            total += msg.contentParts().stream()
                    .filter(com.xhlcli.model.ContentPart::isImage)
                    .mapToInt(p -> ESTIMATED_IMAGE_TOKENS)
                    .sum();
        }
        if (msg.toolCalls() != null) {
            for (ToolCall tc : msg.toolCalls()) {
                total += estimateTokens(tc.name());
                total += estimateTokens(tc.argumentsJson());
            }
        }
        return total;
    }

    public static int estimateTokens(List<ChatMessage> messages) {
        if (messages == null) return 0;
        int total = 0;
        for (ChatMessage msg : messages) {
            total += estimateTokens(msg);
        }
        return total;
    }
}
