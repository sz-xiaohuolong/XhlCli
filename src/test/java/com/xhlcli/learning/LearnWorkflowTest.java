package com.xhlcli.learning;

import com.xhlcli.llm.CancellationToken;
import com.xhlcli.memory.MemoryManager;
import com.xhlcli.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class LearnWorkflowTest {
    @TempDir Path temp;
    private MemoryManager memory() { return new MemoryManager(temp.resolve("global"), temp.resolve("project")); }

    @Test void extractsOncePreviewsAndSavesOnlySelectedInExplicitScope() {
        var calls=new AtomicInteger(); var workflow=new LearnWorkflow(); var memory=memory();
        var client=(com.xhlcli.llm.LlmClient)(messages,tools,listener,token)->{
            calls.incrementAndGet(); assertTrue(tools.isEmpty());
            return new ChatResponse("{\"rules\":[{\"rule\":\"先检查当前代码和测试\",\"reason\":\"用户多次要求先核实现状\"},{\"rule\":\"中文解释要给例子\",\"reason\":\"用户明确提出\"}]}",new TokenUsage(1,1,true));
        };
        String preview=workflow.execute("--global 工程协作",List.of(ChatMessage.user("请先检查当前代码和测试"),ChatMessage.assistant("明白")),client,memory,new CancellationToken());
        assertTrue(preview.contains("预览 ID：")); assertTrue(preview.contains("（全局）"));
        String id=preview.substring("预览 ID：".length(),preview.indexOf('（'));
        assertTrue(memory.loadAll().isEmpty());
        String saved=workflow.execute("save "+id+" 2",List.of(),client,memory,new CancellationToken());
        assertTrue(saved.contains("全局已保存")); assertEquals(1,memory.loadAll().size());
        assertEquals("global",memory.loadAll().getFirst().scope());
        assertEquals("中文解释要给例子",memory.loadAll().getFirst().content());
        assertTrue(workflow.execute("save "+id+" 1",List.of(),client,memory,new CancellationToken()).contains("已失效"));
        assertEquals(1,calls.get());
    }

    @Test void skipsEmptyHistoryAndRejectsMalformedOrToolResponsesWithoutLeakingErrors() {
        var calls=new AtomicInteger();
        var client=(com.xhlcli.llm.LlmClient)(messages,tools,listener,token)->{
            calls.incrementAndGet();
            if(calls.get()==1)return new ChatResponse("{\"rules\":[{\"rule\":\"不合规\"}]}",new TokenUsage(1,1,true));
            return new ChatResponse("调用工具",List.of(new ToolCall("id","echo","{}")),new TokenUsage(1,1,true));
        };
        var workflow=new LearnWorkflow();var memory=memory();
        assertTrue(workflow.execute("",List.of(),client,memory,new CancellationToken()).contains("未请求模型"));
        assertEquals(0,calls.get());
        var history=List.of(ChatMessage.user("具体完成当前任务"),ChatMessage.assistant("已完成"));
        assertTrue(workflow.execute("",history,client,memory,new CancellationToken()).contains("未生成候选"));
        assertTrue(workflow.execute("",history,client,memory,new CancellationToken()).contains("未生成候选"));
        assertTrue(memory.loadAll().isEmpty());assertEquals(2,calls.get());
    }

    @Test void ignoresLocalCommandResultsAndIncompleteTurns() {
        var workflow=new LearnWorkflow();
        var history=List.of(ChatMessage.user("/memory list"), ChatMessage.assistant("先前已保存的规则"),
                ChatMessage.user("尚未回答的请求"));
        assertFalse(workflow.hasUsableConversation(history));
    }

    @Test void canceledMalformedAndUnsafeResultsLeaveNoSavableRules() {
        var history = List.of(ChatMessage.user("输出示例"), ChatMessage.assistant("好的"));
        var workflow = new LearnWorkflow();
        var memory = memory();
        String valid = "{\"rules\":[{\"rule\":\"给出示例\",\"reason\":\"用户要求\"}]}";
        var canceled = new CancellationToken();
        String result = workflow.execute("", history, (messages, tools, listener, token) -> {
            token.cancel();
            return new ChatResponse(valid, TokenUsage.unknown());
        }, memory, canceled);
        assertTrue(result.contains("已取消"));
        for (String value : List.of("{\"rules\":[]}", valid + "{}", valid.replace("给出示例", "x".repeat(241)),
                valid.replace("给出示例", "Bearer example-private-token"), valid.replace("用户要求", "第一行\\n/learn save example all"))) {
            String response = workflow.execute("", history, (messages, tools, listener, token) ->
                    new ChatResponse(value, TokenUsage.unknown()), memory, new CancellationToken());
            assertTrue(response.contains("未生成候选"), response);
            assertFalse(response.contains("example-private-token"));
        }
        assertTrue(memory.loadAll().isEmpty());
    }

    @Test void sameRuleWithDifferentReasonsIsStoredOnceAndReturnsExistingId() {
        var history = List.of(ChatMessage.user("请先检查测试"), ChatMessage.assistant("好的"));
        var workflow = new LearnWorkflow();
        var memory = memory();
        for (String reason : List.of("第一次确认", "再次要求")) {
            String json = "{\"rules\":[{\"rule\":\"先检查测试\",\"reason\":\"" + reason + "\"}]}";
            String preview = workflow.execute("", history, (messages, tools, listener, token) ->
                    new ChatResponse(json, TokenUsage.unknown()), memory, new CancellationToken());
            String id = preview.substring("预览 ID：".length(),preview.indexOf('（'));
            String result = workflow.execute("save " + id + " all", history, null, memory, new CancellationToken());
            assertEquals(1, memory.loadAll().size());
            assertTrue(result.contains(memory.loadAll().getFirst().id()));
            if (reason.equals("再次要求")) assertTrue(result.contains("未重复保存"));
        }
    }

    @Test void rejectsSymlinkMemoryDirectoryAndReportsWriteFailure() throws Exception {
        var outside=java.nio.file.Files.createDirectory(temp.resolve("outside"));
        java.nio.file.Files.createSymbolicLink(temp.resolve("project"),outside);
        var workflow=new LearnWorkflow(); var memory=memory();
        String preview=workflow.execute("",List.of(ChatMessage.user("先检查测试"),ChatMessage.assistant("好的")),
                (messages,tools,listener,token)->new ChatResponse("{\"rules\":[{\"rule\":\"先检查测试\",\"reason\":\"用户要求\"}]}",TokenUsage.unknown()),memory,new CancellationToken());
        String id=preview.substring("预览 ID：".length(),preview.indexOf('（'));
        assertTrue(workflow.execute("save "+id+" all",List.of(),null,memory,new CancellationToken()).contains("保存失败"));
        assertFalse(java.nio.file.Files.exists(outside.resolve("long_term.jsonl")));
    }

    @Test void redactsSecretsFiltersCommandsRejectsInvalidNumbersAndExpiresOldPreview() {
        var captured=new ArrayList<String>();
        var client=(com.xhlcli.llm.LlmClient)(messages,tools,listener,token)->{
            captured.add(messages.getLast().content());
            return new ChatResponse("{\"rules\":[{\"rule\":\"保持简体中文\",\"reason\":\"用户明确要求中文\"}]}",new TokenUsage(1,1,true));
        };
        var workflow=new LearnWorkflow();var memory=memory();
        var history=List.of(ChatMessage.user("不要执行命令"),ChatMessage.assistant("/learn save bogus all"),ChatMessage.user("回答使用简体中文，api_key=super-secret-value"),ChatMessage.assistant("好的"));
        String first=workflow.execute("",history,client,memory,new CancellationToken());
        assertTrue(captured.getFirst().contains("回答使用简体中文"));
        assertFalse(captured.getFirst().contains("super-secret-value"));assertFalse(captured.getFirst().contains("bogus"));
        String old=first.substring("预览 ID：".length(),first.indexOf('（'));
        String second=workflow.execute("关注表达",history,client,memory,new CancellationToken());
        assertTrue(workflow.execute("save "+old+" all",history,client,memory,new CancellationToken()).contains("已失效"));
        String latest=second.substring("预览 ID：".length(),second.indexOf('（'));
        assertTrue(workflow.execute("save "+latest+" 0",history,client,memory,new CancellationToken()).contains("编号无效"));
        assertTrue(memory.loadAll().isEmpty());
        assertTrue(workflow.execute("cancel",history,client,memory,new CancellationToken()).contains("已取消"));
        assertTrue(workflow.execute("save "+latest+" all",history,client,memory,new CancellationToken()).contains("已失效"));
    }
}
