package com.xhlcli.context;

import com.xhlcli.memory.MemoryEntry;
import com.xhlcli.reflexion.EpisodicRecallResult;
import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.ToolDefinition;
import com.xhlcli.memory.MemoryRecallResult;

import java.util.ArrayList;
import java.util.List;

/**
 * 组装每次向大模型发出的完整上下文请求。
 */
public class ContextAssembler {
    
    private final TokenBudget budget;
    
    public ContextAssembler(TokenBudget budget) {
        this.budget = budget;
    }

    public TokenBudget getBudget() {
        return budget;
    }

    public record RecalledContext(List<ChatMessage> messages, MemoryRecallResult recall) {
        public RecalledContext { messages = List.copyOf(messages); }
    }

    /** 将参考资料放进请求副本，不写入调用方的对话历史，也不提高到系统角色。 */
    public RecalledContext withRecall(List<ChatMessage> history, List<ToolDefinition> tools, MemoryRecallResult recall) {
        int available = budget.remainingInputTokens(history, tools);
        if (available < 0) throw new IllegalArgumentException("基础请求已超出上下文预算");
        MemoryRecallResult fitted = recall.fitBudget(available);
        List<ChatMessage> messages = new ArrayList<>(history);
        if (!fitted.selected().isEmpty()) {
            int index = 0;
            while (index < messages.size() && messages.get(index).role() == ChatMessage.Role.SYSTEM) index++;
            messages.add(index, ChatMessage.user(fitted.render()));
        }
        if (budget.remainingInputTokens(messages, tools) < 0) {
            throw new IllegalStateException("记忆注入后的请求超过上下文预算");
        }
        return new RecalledContext(messages, fitted);
    }

    /** 召回结果的估算单位是未校准 Token，注入前先换算可用空间。 */
    public RecalledContext withCalibratedRecall(List<ChatMessage> history, List<ToolDefinition> tools,
                                                MemoryRecallResult recall) {
        if (budget.remainingHardBudget(history, tools) < 0) {
            throw new IllegalArgumentException("基础请求已超出上下文预算");
        }
        double factor = budget.calibrationFactor();
        int inputLimit = budget.effectiveInputLimit();
        int calibratedRawLimit = (int) Math.floor(inputLimit / factor);
        if (Math.ceil(calibratedRawLimit * factor) > inputLimit) calibratedRawLimit--;
        int available = Math.min(budget.remainingInputTokens(history, tools),
                calibratedRawLimit - budget.estimateRequestInputTokens(history, tools));
        var assembled = withRecall(history, tools, recall.fitBudget(available));
        if (budget.remainingHardBudget(assembled.messages(), tools) < 0) {
            throw new IllegalStateException("记忆注入后的请求超过校准预算");
        }
        return assembled;
    }

    public record ReflexionContext(List<ChatMessage> messages, EpisodicRecallResult recall) {
        public ReflexionContext { messages = List.copyOf(messages); }
    }

    /** 教训只能占用校准后剩余硬预算；空间不足时跳过，不改变原历史。 */
    public ReflexionContext withCalibratedReflexion(List<ChatMessage> history, List<ToolDefinition> tools,
                                                   EpisodicRecallResult recall) {
        double factor = budget.calibrationFactor();
        int rawLimit = (int) Math.floor(budget.effectiveInputLimit() / factor);
        if (Math.ceil(rawLimit * factor) > budget.effectiveInputLimit()) rawLimit--;
        int available = Math.max(0, Math.min(budget.remainingInputTokens(history, tools),
                rawLimit - budget.estimateRequestInputTokens(history, tools)));
        var fitted = recall.fitBudget(available);
        var messages = new ArrayList<>(history);
        if (!fitted.selected().isEmpty()) {
            int index = 0;
            while (index < messages.size() && messages.get(index).role() == ChatMessage.Role.SYSTEM) index++;
            messages.add(index, ChatMessage.user(fitted.render()));
            if (budget.remainingHardBudget(messages, tools) < 0) {
                messages.remove(index);
                fitted = recall.fitBudget(0);
            }
        }
        return new ReflexionContext(messages, fitted);
    }

    /**
     * 组装完整的上下文
     */
    public List<ChatMessage> assemble(
            String baseSystemRules,
            String toolPolicy,
            String agentMode,
            String runtimeContext,
            String projectRules,
            List<MemoryEntry> retrievedMemory,
            List<ChatMessage> compactedConversation,
            List<ChatMessage> currentInput) {
        
        List<ChatMessage> context = new ArrayList<>();
        
        // 1-6. System level rules & persistent memory
        StringBuilder systemContent = new StringBuilder();
        if (baseSystemRules != null && !baseSystemRules.isBlank()) {
            systemContent.append(baseSystemRules).append("\n\n");
        }
        if (toolPolicy != null && !toolPolicy.isBlank()) {
            systemContent.append("## Tool & Safety Policy\n").append(toolPolicy).append("\n\n");
        }
        if (agentMode != null && !agentMode.isBlank()) {
            systemContent.append("## Agent Mode\n").append(agentMode).append("\n\n");
        }
        if (runtimeContext != null && !runtimeContext.isBlank()) {
            systemContent.append("## Runtime Context\n").append(runtimeContext).append("\n\n");
        }
        if (projectRules != null && !projectRules.isBlank()) {
            systemContent.append("## Project Rules\n").append(projectRules).append("\n\n");
        }
        if (retrievedMemory != null && !retrievedMemory.isEmpty()) {
            systemContent.append("## 长期记忆与已知事实 (Long-Term Memory)\n");
            for (MemoryEntry entry : retrievedMemory) {
                systemContent.append("- [").append(entry.scope()).append("] ").append(entry.content()).append("\n");
            }
            systemContent.append("\n");
        }

        if (!systemContent.isEmpty()) {
            context.add(ChatMessage.system(systemContent.toString().trim()));
        }

        // 7. Compacted conversation (摘要)
        if (compactedConversation != null) {
            context.addAll(compactedConversation);
        }

        // 8. Current input (当前会话窗口的未压缩记录)
        if (currentInput != null) {
            context.addAll(currentInput);
        }
        
        return context;
    }
}
