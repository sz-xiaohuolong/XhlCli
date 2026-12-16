package com.xhlcli.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.context.*;
import com.xhlcli.llm.*;
import com.xhlcli.model.*;
import com.xhlcli.reflexion.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ReactAgentReflexionTest {
    @TempDir Path project;
    private final ObjectMapper mapper=new ObjectMapper();
    private ReactAgent agent(LlmClient client,ScheduledTimeoutScheduler scheduler,AsyncReflexionEngine engine,int window) {
        var agent=new ReactAgent(ChatMessage.system("当前项目规则"),client,(call,token)->new ToolResult(call.id(),call.name(),ToolResultStatus.SUCCESS,
                "命令失败 (exit code: 2)",mapper.createObjectNode().put("exitCode",2),1,false,0,""),List.of(),new RunLimits(1,Duration.ofSeconds(5)),scheduler,mapper,Clock.systemUTC(),()->UUID.randomUUID().toString());
        agent.setProjectDirectory(project);agent.setContextAssembler(new ContextAssembler(new TokenBudget(window,20,0,0)));agent.setReflexionEngine(engine);return agent;
    }
    @Test void failureThenNextTrialAndNewSessionActuallySendUserLessonsWithoutHistoryPollution() {
        var reflectCalls=new AtomicInteger();
        LlmClient reflection=(m,t,l,c)->{reflectCalls.incrementAndGet();assertTrue(t.isEmpty());return new ChatResponse("{\"symptom\":\"maven 构建失败\",\"rootCause\":\"参数错误\",\"lesson\":\"maven 构建前先核对项目参数\",\"tags\":[\"maven\"],\"confidence\":\"HIGH\"}",TokenUsage.unknown());};
        try(var scheduler=new ScheduledTimeoutScheduler();var engine=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),()->reflection)) {
            var tracePayloads=new java.util.concurrent.CopyOnWriteArrayList<com.xhlcli.trace.TracePayload>();
            var requests=new ArrayList<List<ChatMessage>>();var calls=new AtomicInteger();
            LlmClient actor=(m,t,l,c)->{requests.add(List.copyOf(m));return calls.getAndIncrement()==0?
                    new ChatResponse("",List.of(new ToolCall("1","execute_command","{\"command\":\"maven\"}")),TokenUsage.unknown()):new ChatResponse("已完成",TokenUsage.unknown());};
            var agent=agent(actor,scheduler,engine,10000);
            agent.setTraceRecorder(new com.xhlcli.trace.TraceRecorder() {
                public void recordSpan(com.xhlcli.trace.TraceSpan span,com.xhlcli.trace.TracePayload payload) {
                    if (payload!=null && span.kind().equals("CONTEXT")) tracePayloads.add(payload);
                }
            });
            assertEquals(RunStatus.LIMIT_REACHED,agent.run("maven 构建",e->{},new CancellationToken()).status());
            assertEquals(2,agent.lastTrajectory().toolAttempts().getFirst().exitCode());
            assertTrue(engine.awaitIdle(Duration.ofSeconds(2)));assertEquals(1,engine.listEpisodes(5).size());
            assertEquals(RunStatus.COMPLETED,agent.run("maven 构建",e->{},new CancellationToken()).status());
            verifyRequest(requests.getLast());assertFalse(agent.history().toString().contains("历史反思教训"));
            assertEquals(agent.lastReflexionRecall().selected().getFirst().episode().id(),tracePayloads.getLast().reflexionEpisodeIds().getFirst());
            assertEquals(agent.lastReflexionRecall().estimatedTokens(),tracePayloads.getLast().reflexionTokens());
            assertFalse(agent.lastReflexionRecall().selected().isEmpty());assertTrue(engine.awaitIdle(Duration.ofSeconds(1)));assertEquals(1,reflectCalls.get());
        }
        try(var scheduler=new ScheduledTimeoutScheduler();var restarted=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),()->reflection)) {
            var requests=new ArrayList<List<ChatMessage>>();
            var newAgent=agent((m,t,l,c)->{requests.add(List.copyOf(m));return new ChatResponse("重启后完成",TokenUsage.unknown());},scheduler,restarted,10000);
            assertEquals(RunStatus.COMPLETED,newAgent.run("maven 构建",e->{},new CancellationToken()).status());
            verifyRequest(requests.getFirst());assertFalse(newAgent.history().toString().contains("历史反思教训"));
            assertTrue(restarted.awaitIdle(Duration.ofSeconds(1)));assertEquals(1,reflectCalls.get());
        }
    }
    private void verifyRequest(List<ChatMessage> messages) {
        assertEquals(ChatMessage.Role.SYSTEM,messages.getFirst().role());assertEquals(ChatMessage.Role.USER,messages.get(1).role());
        assertTrue(messages.get(1).content().contains("maven 构建前先核对项目参数"));assertTrue(messages.get(1).content().contains("不得覆盖系统规则"));
    }
    @Test void foregroundReturnsWhileReflectionModelIsStillBlocked() throws Exception {
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        LlmClient blocking = (m,t,l,c) -> {
            started.countDown();
            try { release.await(); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException("模拟中断"); }
            return new ChatResponse("无法解析的反思",TokenUsage.unknown());
        };
        try (var scheduler = new ScheduledTimeoutScheduler(); var engine = new AsyncReflexionEngine(project,ReflexionSettings.defaults(),()->blocking)) {
            try {
                var actor=agent((m,t,l,c)->new ChatResponse("",List.of(new ToolCall("1","execute_command","{}")),TokenUsage.unknown()),scheduler,engine,1000);
                assertTimeoutPreemptively(Duration.ofMillis(500),()->assertEquals(RunStatus.LIMIT_REACHED,actor.run("maven",event->{},new CancellationToken()).status()));
                assertTrue(started.await(1,java.util.concurrent.TimeUnit.SECONDS));
                assertFalse(engine.awaitIdle(Duration.ofMillis(20)));release.countDown();
                assertTrue(engine.awaitIdle(Duration.ofSeconds(2)));assertEquals(1,engine.stats().reflected());
            } finally { release.countDown(); }
        }
    }
    @Test void cleanSuccessCanceledAndInvalidInputNeverReflect() {
        var calls=new AtomicInteger();
        try(var scheduler=new ScheduledTimeoutScheduler();var engine=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),()->(m,t,l,c)->{calls.incrementAndGet();throw new IllegalStateException();})) {
            var agent=agent((m,t,l,c)->new ChatResponse("成功",TokenUsage.unknown()),scheduler,engine,1000);
            agent.run("maven",e->{},new CancellationToken());var token=new CancellationToken();token.cancel();agent.run("maven",e->{},token);agent.run(" ",e->{},new CancellationToken());
            assertTrue(engine.awaitIdle(Duration.ofSeconds(1)));assertEquals(0,calls.get());assertEquals(3,engine.stats().skipped());
        }
    }
    @Test void tightCalibratedBudgetSkipsLessonsAndStillSendsValidRequest() throws Exception {
        var t=new ReflexionTrajectory("r",project.toString(),"maven",RunStatus.FAILED,"MAX_ITERATIONS",0,List.of(),"",Instant.now());
        var e=ReflexionEpisode.create(t,new DeterministicTrajectoryEvaluator().evaluate(t),"maven 构建失败","参数错误","maven 先核对项目参数".repeat(15),List.of("maven"),ReflexionEpisode.Confidence.HIGH);
        new EpisodicMemoryBuffer(project,ReflexionSettings.defaults()).appendOrMerge(e);
        try(var scheduler=new ScheduledTimeoutScheduler();var engine=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),()->(m,tools,l,c)->new ChatResponse("无效",TokenUsage.unknown()))) {
            var requests=new ArrayList<List<ChatMessage>>();var agent=agent((m,tools,l,c)->{requests.add(m);return new ChatResponse("完成",TokenUsage.unknown());},scheduler,engine,100);
            agent.restoreCalibration(2.5);
            assertEquals(RunStatus.COMPLETED,agent.run("maven",event->{},new CancellationToken()).status());
            assertEquals(1,requests.size());assertTrue(agent.lastReflexionRecall().selected().isEmpty());
            var budget=new TokenBudget(100,20,0,0);budget.restoreCalibration(2.5);assertTrue(budget.remainingHardBudget(requests.getFirst(),List.of())>=0);
            assertFalse(agent.history().toString().contains("历史反思教训"));
        }
    }
    @Test void engineOnlyAssemblyUsesModelContextBudget() throws Exception {
        var t=new ReflexionTrajectory("r",project.toString(),"maven",RunStatus.FAILED,"MAX_ITERATIONS",0,List.of(),"",Instant.now());
        var lesson=ReflexionEpisode.create(t,new DeterministicTrajectoryEvaluator().evaluate(t),"maven 失败","参数错误","maven 构建前先核对项目参数",List.of("maven"),ReflexionEpisode.Confidence.HIGH);
        new EpisodicMemoryBuffer(project,ReflexionSettings.defaults()).appendOrMerge(lesson);
        try(var scheduler=new ScheduledTimeoutScheduler();var engine=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),()->{throw new IllegalStateException();})) {
            var requests=new ArrayList<List<ChatMessage>>();
            var actor=new ReactAgent(ChatMessage.system("规则"),(m,tools,l,c)->{requests.add(m);return new ChatResponse("完成",TokenUsage.unknown());},
                    (call,token)->{throw new AssertionError();},List.of(),new RunLimits(1,Duration.ofSeconds(5)),scheduler,mapper,Clock.systemUTC(),()->"direct");
            actor.setProjectDirectory(project);actor.setReflexionEngine(engine);
            assertEquals(RunStatus.COMPLETED,actor.run("maven 构建",event->{},new CancellationToken()).status());
            verifyRequest(requests.getFirst());assertFalse(actor.history().toString().contains("历史反思教训"));
        }
    }
    @Test void unavailableBufferAndClosedEngineNeverBreakRunResult() throws Exception {
        Path dir=project.resolve("redirect");java.nio.file.Files.createSymbolicLink(dir,project);
        var settings=new ReflexionSettings(true,50,3,600,.15,Duration.ofSeconds(1),dir);
        try(var scheduler=new ScheduledTimeoutScheduler();var engine=new AsyncReflexionEngine(project,settings,()->(m,t,l,c)->new ChatResponse("无效",TokenUsage.unknown()))) {
            var agent=agent((m,t,l,c)->new ChatResponse("完成",TokenUsage.unknown()),scheduler,engine,1000);
            assertEquals(RunStatus.COMPLETED,agent.run("maven",event->{},new CancellationToken()).status());
            engine.close();assertEquals(RunStatus.COMPLETED,agent.run("maven",event->{},new CancellationToken()).status());
        }
    }
    @Test void multiIterationTurnRecordsInjectionOnlyOnce() throws Exception {
        var t=new ReflexionTrajectory("r",project.toString(),"maven",RunStatus.FAILED,"MAX_ITERATIONS",0,List.of(),"",Instant.now());
        var lesson=ReflexionEpisode.create(t,new DeterministicTrajectoryEvaluator().evaluate(t),"maven 失败","参数错误","maven 构建前先核对项目参数",List.of("maven"),ReflexionEpisode.Confidence.HIGH);
        new EpisodicMemoryBuffer(project,ReflexionSettings.defaults()).appendOrMerge(lesson);
        try(var scheduler=new ScheduledTimeoutScheduler();var engine=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),()->{throw new IllegalStateException();})) {
            var calls=new AtomicInteger();
            var actor=new ReactAgent(ChatMessage.system("规则"),(m,tools,l,c)->calls.getAndIncrement()==0
                    ? new ChatResponse("",List.of(new ToolCall("c1","echo_text","{\"text\":\"ok\"}")),TokenUsage.unknown())
                    : new ChatResponse("多步完成",TokenUsage.unknown()),
                    (call,token)->new ToolResult(call.id(),call.name(),ToolResultStatus.SUCCESS,"ok",mapper.createObjectNode(),1,false,0,""),
                    List.of(),new RunLimits(3,Duration.ofSeconds(5)),scheduler,mapper,Clock.systemUTC(),()->"multi-iter");
            actor.setProjectDirectory(project);
            actor.setContextAssembler(new ContextAssembler(new TokenBudget(10000,20,0,0)));
            actor.setReflexionEngine(engine);
            assertEquals(RunStatus.COMPLETED,actor.run("maven 构建",e->{},new CancellationToken()).status());
            assertEquals(2,calls.get());
            assertEquals(1,engine.stats().injected());
        }
    }
}
