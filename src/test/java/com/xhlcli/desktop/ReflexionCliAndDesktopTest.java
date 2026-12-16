package com.xhlcli.desktop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xhlcli.agent.AgentRunner;
import com.xhlcli.cli.*;
import com.xhlcli.cli.terminal.TerminalCompleter;
import com.xhlcli.config.*;
import com.xhlcli.llm.CancellationToken;
import com.xhlcli.model.*;
import com.xhlcli.reflexion.*;
import com.xhlcli.render.PlainRunRenderer;
import org.jline.reader.Candidate;
import org.jline.reader.Parser;
import org.jline.reader.impl.DefaultParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ReflexionCliAndDesktopTest {
    @TempDir Path project;
    private ReflexionEpisode seed() throws Exception {
        var t=new ReflexionTrajectory("r",project.toString(),"maven",RunStatus.FAILED,"MAX_ITERATIONS",0,List.of(),"",Instant.now());
        var e=ReflexionEpisode.create(t,new DeterministicTrajectoryEvaluator().evaluate(t),"maven失败","参数错误","执行 maven 前检查参数",List.of("maven"),ReflexionEpisode.Confidence.HIGH);
        return new EpisodicMemoryBuffer(project,ReflexionSettings.defaults()).appendOrMerge(e);
    }
    @Test void slashParserAndTabCompletionCoverEverySubcommand() {
        for(String sub:List.of("","list 5","status","show id","delete id","clear","wait","run"))
            assertEquals(ChatCommand.REFLEXION,new ChatCommandParser().parse("/REFLEXION "+sub));
        var completer=new TerminalCompleter(List::of,List::of,List::of,project);var parser=new DefaultParser();
        var candidates=new ArrayList<Candidate>();completer.complete(null,parser.parse("/refl",5),candidates);
        assertTrue(candidates.stream().anyMatch(c->c.value().equals("/reflexion")));
        candidates.clear();completer.complete(null,parser.parse("/reflexion ",11,Parser.ParseContext.COMPLETE),candidates);
        assertTrue(candidates.stream().map(Candidate::value).toList().containsAll(List.of("list","status","show","delete","clear","wait","run")));
    }
    @Test void realChatLoopPrintsHelpStatusListShowDeleteClearAndWait() throws Exception {
        var e=seed();var output=new ByteArrayOutputStream();var stream=new PrintStream(output,true,java.nio.charset.StandardCharsets.UTF_8);
        AgentRunner forbidden=new AgentRunner(){
            public RunResult run(String input,RunEventSink sink,CancellationToken token){throw new AssertionError("管理命令不能执行 Actor");}
            public void clearHistory(){} public List<ChatMessage> history(){return List.of();}
        };
        var commands=new ArrayDeque<>(List.of("/help","/reflexion","/reflexion list 1","/reflexion status","/reflexion show "+e.id(),"/reflexion wait","/reflexion run","/reflexion delete "+e.id(),"/reflexion clear","/exit"));
        var config=new ChatConfig("test-key","test-model",URI.create("https://unused.invalid"),Duration.ofSeconds(1),Duration.ofSeconds(1),Duration.ofSeconds(1),LogLevel.WARN,new AgentSettings(5,Duration.ofSeconds(10)),Map.of());
        try(var engine=new AsyncReflexionEngine(project,ReflexionSettings.defaults(),()->{throw new AssertionError("无需模型");})) {
            var loop=new ChatLoop(prompt->commands.poll(),new ChatCommandParser(),forbidden,new PlainRunRenderer(stream,stream,"test-key"),config);
            loop.setReflexionEngine(engine);assertEquals(0,loop.run());
            String text=output.toString(java.nio.charset.StandardCharsets.UTF_8);
            for(String expected:List.of("/reflexion","已提交：0","执行 maven 前检查参数","根因：参数错误","反思队列已排空","尚无可反思","已删除指定教训","已清空当前项目"))assertTrue(text.contains(expected),expected);
            assertTrue(engine.listEpisodes(5).isEmpty());
            assertEquals(ReflexionCommands.USAGE,ReflexionCommands.execute(engine,"list -1",null,true));
            assertEquals(ReflexionCommands.USAGE,ReflexionCommands.execute(engine,"clear extra",null,true));
        }
    }
    @Test void concurrentDesktopSessionsDoNotCloseEachOthersEngine() throws Exception {
        try (var workspace = new DesktopWorkspace(project.resolve("home"),project,new DesktopConfig(project.resolve("home"),Map.of()));
             var first = new AsyncReflexionEngine(project,ReflexionSettings.defaults(),()->{throw new IllegalStateException();});
             var second = new AsyncReflexionEngine(project,ReflexionSettings.defaults(),()->{throw new IllegalStateException();})) {
            workspace.setReflexion(first);workspace.setReflexion(second);
            assertTrue(first.isEnabled());assertTrue(second.isEnabled());
            assertTrue(workspace.awaitReflexion(Duration.ofSeconds(1)));
            second.close();workspace.releaseReflexion(second);
            assertTrue(workspace.reflexion().isEnabled());
            first.close();workspace.releaseReflexion(first);
            assertTrue(workspace.reflexion().isEnabled());
        }
    }
    private ObjectNode params(String... pairs) {var n=new ObjectMapper().createObjectNode();for(int i=0;i<pairs.length;i+=2)n.put(pairs[i],pairs[i+1]);return n;}
    private String command(DesktopService service,BlockingQueue<ObjectNode> events,String id,String input) throws Exception {
        service.handle("turn.start",params("sessionId",id,"input",input));
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(System.nanoTime()<end) {
            var event=events.poll(100,TimeUnit.MILLISECONDS);
            if(event!=null&&event.path("event").asText().equals("turn.finished")) {
                assertEquals("completed",event.path("data").path("status").asText(),event.toString());return event.path("data").path("answer").asText();
            }
        }
        throw new AssertionError("未收到本地指令完成事件");
    }
    @Test void desktopLocalCommandsWorkWithoutModelAndSurviveServiceRestart() throws Exception {
        var episode=seed();var events=new LinkedBlockingQueue<ObjectNode>();String session;
        Path home=project.resolve("test-home");
        try(var service=new DesktopService(home,Map.of(),events::add)) {
            String id=service.handle("project.add",params("path",project.toString())).path("id").asText();
            session=service.handle("session.create",params("projectId",id)).path("id").asText();
            assertTrue(service.handle("commands.list",params("sessionId",session)).toString().contains("/reflexion wait"));
            assertTrue(command(service,events,session,"/help").contains("/reflexion"));
            assertTrue(command(service,events,session,"/reflexion list 1").contains(episode.id()));
            assertTrue(command(service,events,session,"/reflexion status").contains("已提交：0"));
            assertTrue(command(service,events,session,"/reflexion show "+episode.id()).contains("参数错误"));
            assertTrue(command(service,events,session,"/reflexion wait").contains("队列已排空"));
        }
        try(var service=new DesktopService(home,Map.of(),events::add)) {
            assertTrue(command(service,events,session,"/reflexion").contains(episode.id()));
            assertTrue(command(service,events,session,"/reflexion delete "+episode.id()).contains("已删除"));
            assertTrue(command(service,events,session,"/reflexion clear").contains("已清空"));
            assertTrue(command(service,events,session,"/reflexion list").contains("暂无反思教训"));
        }
    }
}
