package com.xhlcli.reflexion;

import com.xhlcli.llm.*;
import com.xhlcli.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class SelfReflectorAndEngineTest {
    @TempDir Path project;
    static final String JSON = "{\"symptom\":\"maven 构建参数失败\",\"rootCause\":\"参数需复核\",\"lesson\":\"先核对 maven 构建参数再执行\",\"tags\":[\"maven\"],\"confidence\":\"HIGH\"}";
    ReflexionTrajectory trajectory() { return EpisodicMemoryBufferTest.trajectory(project); }
    EvaluationVerdict verdict() { return new DeterministicTrajectoryEvaluator().evaluate(trajectory()); }
    @Test void normalJsonAndMarkdownAreParsedWithoutTools() {
        for(String text:List.of(JSON,"```json\n"+JSON+"\n```")) {
            var reflector=new LlmSelfReflector(()->(messages,tools,listener,token)->{
                assertTrue(tools.isEmpty()); assertEquals(2,messages.size());return new ChatResponse(text,TokenUsage.unknown());
            },Duration.ofSeconds(1));
            var episode=reflector.reflect(trajectory(),verdict(),new CancellationToken()).orElseThrow();
            assertEquals(ReflexionEpisode.Confidence.HIGH,episode.confidence());assertEquals("maven",episode.tags().getFirst());
        }
    }
    @Test void malformedOutputMissingFieldsInvalidConfidenceAndModelFailureFallback() {
        for(String text:List.of("不是JSON","{}",JSON.replace("HIGH","INVALID"),JSON.replace("先核对 maven 构建参数再执行",""),JSON.replace("[\"maven\"]","[1]"))) {
            var reflector=new LlmSelfReflector(()->(m,t,l,c)->new ChatResponse(text,TokenUsage.unknown()),Duration.ofSeconds(1));
            assertEquals(ReflexionEpisode.Confidence.LOW,reflector.reflect(trajectory(),verdict(),new CancellationToken()).orElseThrow().confidence());
        }
        var reflector=new LlmSelfReflector(()->{throw new IllegalStateException("模拟模型不可用");},Duration.ofSeconds(1));
        assertTrue(reflector.reflect(trajectory(),verdict(),new CancellationToken()).isPresent());
        var detour=new EvaluationVerdict(EvaluationVerdict.Outcome.RECOVERED_WITH_DETOUR,.7,true,List.of(),"弯路");
        assertTrue(reflector.reflect(trajectory(),detour,new CancellationToken()).isEmpty());
    }
    @Test void timeoutAndCancellationBoundRequestLifetime() throws Exception {
        var started=new CountDownLatch(1);var canceled=new CountDownLatch(1);
        LlmClient blocking=(m,t,l,c)-> {
            started.countDown();
            try { while(!c.isCancelled()) Thread.sleep(5); }
            catch(InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            finally { canceled.countDown(); }
            throw new IllegalStateException("模拟取消");
        };
        var reflector=new LlmSelfReflector(()->blocking,Duration.ofMillis(80));
        assertTimeoutPreemptively(Duration.ofSeconds(1),()->assertTrue(reflector.reflect(trajectory(),verdict(),new CancellationToken()).isPresent()));
        assertTrue(started.await(1,TimeUnit.SECONDS)); assertTrue(canceled.await(1,TimeUnit.SECONDS));
        var token=new CancellationToken();token.cancel();
        assertTrue(reflector.reflect(trajectory(),verdict(),token).isEmpty());
    }
    @Test void asyncDoesNotBlockAndAwaitIdleIsExact() throws Exception {
        var started=new CountDownLatch(1);var release=new CountDownLatch(1);
        SelfReflector slow=(t,v,c)-> {started.countDown();try {release.await();}catch(InterruptedException interrupted){Thread.currentThread().interrupt();return Optional.empty();}return Optional.of(EpisodicMemoryBufferTest.episode(project,"maven 经验"));};
        try(var engine=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),new DeterministicTrajectoryEvaluator(),slow)) {
            assertTimeoutPreemptively(Duration.ofMillis(500),()->assertTrue(engine.submitAsync(trajectory())));
            assertTrue(started.await(1,TimeUnit.SECONDS));assertFalse(engine.awaitIdle(Duration.ofMillis(20)));
            assertEquals(1,engine.stats().pending());release.countDown();assertTrue(engine.awaitIdle(Duration.ofSeconds(2)));
            assertEquals(1,engine.stats().reflected());assertEquals(1,engine.listEpisodes(10).size());
            assertFalse(engine.recallForTask("maven",List.of(),600).selected().isEmpty());
            engine.recordInjection(engine.recallForTask("maven",List.of(),600));assertEquals(1,engine.stats().injected());
        } finally {release.countDown();}
    }
    @Test void supplierSwitchesAndFailuresRemainContained() {
        var calls=new AtomicInteger();var selected=new AtomicReference<LlmClient>((m,t,l,c)->{calls.incrementAndGet();return new ChatResponse(JSON,TokenUsage.unknown());});
        try(var engine=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),selected::get)) {
            engine.reflectNow(trajectory());selected.set((m,t,l,c)->{calls.addAndGet(10);return new ChatResponse("无效",TokenUsage.unknown());});
            engine.reflectNow(trajectory());assertEquals(11,calls.get());assertEquals(2,engine.stats().reflected());
        }
        try(var engine=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),t->{throw new IllegalStateException("评估器故障");},(t,v,c)->Optional.empty())) {
            assertTrue(engine.reflectNow(trajectory()).isEmpty());assertEquals(1,engine.stats().failed());
        }
    }
    @Test void cleanSuccessAndCancellationNeverCallReflectorAndDisabledNeverSubmits() {
        SelfReflector forbidden=(t,v,c)->{fail("不应调用反思器");return Optional.empty();};
        try(var engine=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),new DeterministicTrajectoryEvaluator(),forbidden)) {
            for(var status:List.of(RunStatus.COMPLETED,RunStatus.CANCELED)) {
                var t=trajectory();engine.reflectNow(new ReflexionTrajectory(t.runId(),t.workspace(),t.goal(),status,"",0,List.of(),"",Instant.now()));
            }
            assertEquals(2,engine.stats().skipped());assertEquals(0,engine.stats().reflected());
        }
        var settings=new ReflexionSettings(false,50,3,600,.15,Duration.ofSeconds(1),null);
        try(var engine=new AsyncReflexionEngine(project,settings,new DeterministicTrajectoryEvaluator(),forbidden)) {
            assertFalse(engine.submitAsync(trajectory()));assertTrue(engine.reflectNow(trajectory()).isEmpty());assertTrue(engine.recallForTask("maven",List.of(),600).selected().isEmpty());
        }
    }
    @Test void boundedQueueDropsOldestAndCloseDrains() throws Exception {
        var start=new CountDownLatch(1);var release=new CountDownLatch(1);var seen=Collections.synchronizedList(new ArrayList<String>());
        try(var engine=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),new DeterministicTrajectoryEvaluator(),(t,v,c)->{
            seen.add(t.runId());start.countDown();try {release.await();}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}return Optional.empty();
        })) {
            engine.submitAsync(trajectory());assertTrue(start.await(1,TimeUnit.SECONDS));
            for(int i=0;i<40;i++) {var t=trajectory();engine.submitAsync(new ReflexionTrajectory("q"+i,t.workspace(),t.goal(),t.status(),t.stopReason(),0,List.of(),"",Instant.now()));}
            assertEquals(8,engine.stats().dropped());assertEquals(33,engine.stats().pending());
            release.countDown();assertTrue(engine.awaitIdle(Duration.ofSeconds(2)));assertEquals(33,seen.size());assertFalse(seen.contains("q0"));assertTrue(seen.contains("q39"));
        } finally {release.countDown();}
    }
    @Test void closeFinishesWithinTwoSecondsAndStopsAccepting() throws Exception {
        var start=new CountDownLatch(1);var stopped=new CountDownLatch(1);
        var engine=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),new DeterministicTrajectoryEvaluator(),(t,v,c)->{
            start.countDown();try {while(!c.isCancelled())Thread.sleep(10);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}finally{stopped.countDown();}return Optional.empty();
        });
        engine.submitAsync(trajectory());assertTrue(start.await(1,TimeUnit.SECONDS));
        assertTimeoutPreemptively(Duration.ofMillis(2500),engine::close);assertTrue(stopped.await(1,TimeUnit.SECONDS));
        assertFalse(engine.submitAsync(trajectory()));assertTrue(engine.awaitIdle(Duration.ofSeconds(1)));engine.close();
    }
}
