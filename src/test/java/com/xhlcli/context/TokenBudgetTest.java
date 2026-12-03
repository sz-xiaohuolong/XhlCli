package com.xhlcli.context;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.TokenUsage;
import com.xhlcli.model.ToolDefinition;
import com.xhlcli.model.ToolMetadata;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TokenBudgetTest {

    @Test
    void testEstimateTokens() {
        assertEquals(0, TokenBudget.estimateTokens(""));
        assertEquals(2, TokenBudget.estimateTokens("test"));
        assertEquals(4, TokenBudget.estimateTokens("test test"));
        
        List<ChatMessage> msgs = List.of(
            ChatMessage.user("hello"),
            ChatMessage.assistant("world")
        );
        // 4 per msg + ceil(5/2.5)=2
        // msg1 = 4 + 2 = 6
        // msg2 = 4 + 2 = 6
        // total = 12
        assertEquals(12, TokenBudget.estimateTokens(msgs));
    }

    @Test
    void testBudgetCalculations() {
        TokenBudget budget = new TokenBudget(10000, 2000, 500, 1000);
        assertEquals(10000, budget.getContextWindow());
        assertEquals(10000 - 2000 - 500 - 1000, budget.getAvailableForConversation());
        
        assertTrue(budget.isWithinBudget(List.of(ChatMessage.user("A short message"))));
    }

    @Test
    void calibratesKnownUsageUsingEmaAndIgnoresMissingMeasurements() {
        var budget = new TokenBudget(1000, 200, 0, 0);
        budget.recordActualUsage(100, new TokenUsage(200, 900, true));
        assertEquals(1.3, budget.calibrationFactor(), 1e-9);
        budget.recordActualUsage(100, new TokenUsage(200, 0, true));
        assertEquals(1.51, budget.calibrationFactor(), 1e-9);
        budget.recordActualUsage(0, new TokenUsage(1, 1, true));
        budget.recordActualUsage(100, new TokenUsage(0, 10, true));
        budget.recordActualUsage(100, new TokenUsage(500, 0, false));
        budget.recordActualUsage(100, null);
        assertEquals(1.51, budget.calibrationFactor(), 1e-9);
    }

    @Test
    void clampsCalibrationAndResetsWhenTheModelWindowChanges() {
        var budget = new TokenBudget(1000, 200, 0, 0);
        budget.recordActualUsage(1, new TokenUsage(100, 0, true));
        assertEquals(2.5, budget.calibrationFactor());
        budget.resetCalibration();
        assertEquals(1.0, budget.calibrationFactor());
        for (int i = 0; i < 5; i++) budget.recordActualUsage(100, new TokenUsage(1, 0, true));
        assertEquals(0.5, budget.calibrationFactor());
        budget.updateContextWindow(1000);
        assertEquals(1.0, budget.calibrationFactor());
        assertEquals(750, budget.effectiveInputLimit());
        assertEquals(1, new TokenBudget(2, 200, 0, 0).effectiveInputLimit());
    }

    @Test
    void countsRealToolSchemasAndSystemMessagesInCalibratedRatio() {
        var budget = new TokenBudget(100, 20, 10, 10);
        var tools = List.of(new ToolDefinition("read", "说明",
                new ObjectMapper().createObjectNode().put("type", "object"),
                new ToolMetadata(ToolMetadata.RiskLevel.LOW, true, true, false, "local")));
        var messages = List.of(ChatMessage.system("规则"), ChatMessage.user("你好"));
        assertEquals(26, TokenBudget.estimateToolSchemaTokens(tools));
        assertEquals(36, budget.estimateRequestInputTokens(messages, tools));
        budget.recordActualUsage(100, new TokenUsage(200, 0, true));
        assertEquals(47, budget.estimateCalibratedRequestInputTokens(messages, tools));
        assertEquals(47.0 / 80, budget.usageRatio(messages, tools), 1e-9);
        assertEquals(44, budget.remainingInputTokens(messages, tools));
        assertEquals(33, budget.remainingCalibratedInputTokens(messages, tools));
        assertEquals(33, budget.remainingHardBudget(messages, tools));
        budget.restoreCalibration(0.6);
        assertEquals(58, budget.remainingCalibratedInputTokens(messages, tools));
        assertEquals(44, budget.remainingHardBudget(messages, tools));
        assertEquals(40, budget.tokenThresholdForRatio(0.50));
        assertEquals(0, budget.tokenThresholdForRatio(-0.50));
    }

    @Test
    void restoresOnlyUsableCalibrationFactors() {
        var budget = new TokenBudget(1000);
        budget.restoreCalibration(1.7);
        assertEquals(1.7, budget.calibrationFactor());
        budget.restoreCalibration(-10);
        assertEquals(0.5, budget.calibrationFactor());
        budget.restoreCalibration(10);
        assertEquals(2.5, budget.calibrationFactor());
        budget.restoreCalibration(Double.NaN);
        assertEquals(1.0, budget.calibrationFactor());
    }
}
