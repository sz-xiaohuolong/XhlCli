package com.xhlcli.desktop;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.*;
import com.xhlcli.hitl.*;
import com.xhlcli.agent.PlanExecuteAgent;
import com.xhlcli.plan.ExecutionPlan;
import com.xhlcli.llm.*;
import com.xhlcli.model.*;
import com.xhlcli.learning.LearnWorkflow;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** 桌面命令入口：状态修改串行化，Agent 在独立任务中运行，取消和审批可随时到达。 */
public final class DesktopService implements AutoCloseable {
    private static final int MAX_PLAN_FEEDBACK_CHARS = 32_000;
    // 旧多模态历史含 Jackson 写出的派生 image 标记，读取时允许该类额外字段。
    private static final ObjectReader HISTORY_READER = DesktopJson.MAPPER.readerForListOf(ChatMessage.class)
            .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private final Path home;
    private final DesktopStore store;
    private final DesktopConfig config;
    private final DesktopSchedules schedules;
    private final com.xhlcli.trace.TraceStore traces;
    private final Consumer<ObjectNode> publish;
    private final ExecutorService workers=Executors.newCachedThreadPool();
    private final Map<String,ActiveTurn> active=new HashMap<>();
    private final Map<Path,String> busy=new HashMap<>();
    private final Map<Path,DesktopWorkspace> workspaces=new ConcurrentHashMap<>();
    private final Map<String,LearnWorkflow> learnWorkflows=new HashMap<>();
    private volatile boolean closing;
    public DesktopService(Path home, Map<String,String> environment, Consumer<ObjectNode> publish) throws Exception {
        this.home=home;this.publish=publish;store=new DesktopStore(home);config=new DesktopConfig(home,environment);
        traces = new com.xhlcli.trace.TraceStore(home.resolve(".xhlcli/traces"), text -> config.redact(text, home));
        try{schedules=new DesktopSchedules(home,store,config);}catch(Exception failure){traces.close();store.close();workers.shutdownNow();throw failure;}
    }
    public synchronized JsonNode handle(String method, ObjectNode p) throws Exception {
        if(closing)throw new IllegalStateException("应用正在退出");
        if(method.startsWith("schedules."))return schedules.handle(method,p);
        return switch(method) {
            case "traces.list", "traces.get", "traces.step", "traces.export" -> handleTrace(method, p);
            case "state" -> publicState();
            case "skills.list" -> DesktopSkills.list(home,p.hasNonNull("projectId")||p.hasNonNull("sessionId")?workspace(p):null);
            case "skills.set" -> DesktopSkills.set(home,p.hasNonNull("projectId")||p.hasNonNull("sessionId")?workspace(p):null,p);
            case "commands.list" -> DesktopJson.MAPPER.valueToTree(DesktopCommands.catalog(
                    p.hasNonNull("sessionId")||p.hasNonNull("projectId")?resources(workspace(p)):null));
            case "project.add" -> addProject(p.path("path").asText());
            case "project.remove" -> removeProject(p.path("projectId").asText());
            case "session.create" -> createSession(p);
            case "session.update" -> updateSession(p);
            case "session.delete" -> deleteSession(p);
            case "turn.start" -> start(p);
            case "turn.cancel" -> cancel(p.path("sessionId").asText());
            case "approval.respond" -> approve(p);
            case "plan.respond" -> respondToPlan(p);
            case "changes" -> changes(p,false);
            case "undo" -> changes(p,true);
            case "config.get" -> config.describe(workspace(p));
            case "config.save" -> {config.save(p);yield config.describe(workspace(p));}
            default -> throw new IllegalArgumentException("未知桌面操作："+method);
        };
    }
    private JsonNode handleTrace(String method, ObjectNode p) throws Exception {
        if (method.equals("traces.list")) {
            String workspace = p.hasNonNull("projectId") || p.hasNonNull("sessionId") ? workspace(p).toString() : null;
            String session = p.hasNonNull("sessionId") ? p.path("sessionId").asText() : null;
            int limit = Math.max(1, Math.min(10000, p.path("limit").asInt(20)));
            String mode = p.hasNonNull("mode") ? p.path("mode").asText() : null;
            if (mode != null && !Set.of("REACT", "PLAN", "TEAM").contains(mode.toUpperCase(Locale.ROOT))) throw new IllegalArgumentException("模式必须为 react、plan 或 team");
            var runs = traces.listRuns(workspace, p.path("failedOnly").asBoolean(), mode, session == null ? limit : 10000).stream()
                    .filter(run -> session == null || session.equals(run.sessionId())).limit(limit).toList();
            return DesktopJson.MAPPER.createObjectNode().set("runs", DesktopJson.MAPPER.valueToTree(runs));
        }
        if (method.equals("traces.get")) {
            var detail = p.hasNonNull("runId") && !p.path("runId").asText().isBlank()
                    ? traces.getRunDetail(p.path("runId").asText())
                    : traces.getRunDetailByTurn(p.path("sessionId").asText(), p.path("turnId").asText());
            ObjectNode response = DesktopJson.MAPPER.createObjectNode().put("found", detail.isPresent());
            detail.ifPresent(value -> { response.set("run", DesktopJson.MAPPER.valueToTree(value.run()));
                response.set("spans", DesktopJson.MAPPER.valueToTree(value.spans())); response.set("steps", DesktopJson.MAPPER.valueToTree(value.steps())); });
            return response;
        }
        String id = p.path("runId").asText();
        if (id.isBlank()) throw new IllegalArgumentException("缺少 runId");
        if (method.equals("traces.step")) {
            if (!p.path("stepNumber").isIntegralNumber() || p.path("stepNumber").asInt() < 1) throw new IllegalArgumentException("缺少有效的 stepNumber");
            return DesktopJson.MAPPER.valueToTree(traces.getStepDetail(id, p.path("stepNumber").asInt(), p.path("includeRaw").asBoolean())
                    .orElseThrow(() -> new IllegalArgumentException("未找到执行轨迹或步骤")));
        }
        var run = traces.getRun(id).orElseThrow(() -> new IllegalArgumentException("未找到执行轨迹"));
        Path workspace = p.hasNonNull("sessionId") || p.hasNonNull("projectId") ? workspace(p) : Path.of(run.workspace()).toRealPath();
        if (!workspace.equals(Path.of(run.workspace()).toRealPath())) throw new IllegalArgumentException("轨迹不属于所选工作区");
        var result = traces.exportRun(id, workspace, p.path("format").asText("md"));
        return DesktopJson.MAPPER.createObjectNode().put("ok", true).put("path", result.path().toString())
                .put("relativePath", workspace.relativize(result.path()).toString()).put("bytes", result.bytes());
    }
    public JsonNode testConnection(ObjectNode p) throws Exception {
        Path workspace;String model=p.path("model").asText();
        synchronized(this){workspace=workspace(p);}
        try(var client=config.client(workspace,model)) {
            var token=new CancellationToken();
            var timeout=Executors.newSingleThreadScheduledExecutor();
            var future=timeout.schedule(token::cancel,30,TimeUnit.SECONDS);
            try {
                var result=client.stream(List.of(ChatMessage.user("只回复 OK")),delta->{},token);
                if(token.isCancelled()||result==null||result.content().isBlank())throw new IllegalStateException("连接测试未收到有效文本响应");
                return DesktopJson.MAPPER.valueToTree(Map.of("ok",true,"message","连接成功","model",client.modelName()));
            } finally {future.cancel(false);timeout.shutdownNow();}
        }
    }
    private ObjectNode publicState() {
        var state=store.state.deepCopy();
        var removedProjects = new HashSet<String>();
        var projects = state.withArray("projects");
        for (int i = projects.size() - 1; i >= 0; i--) {
            var project = projects.get(i);
            if (project.path("removed").asBoolean()) {
                removedProjects.add(project.path("id").asText());
                projects.remove(i);
            }
        }
        var sessions = state.withArray("sessions");
        for (int i = sessions.size() - 1; i >= 0; i--) {
            var session = (ObjectNode) sessions.get(i);
            if (removedProjects.contains(session.path("projectId").asText())) sessions.remove(i);
            else session.remove("history");
        }
        return state;
    }
    private ObjectNode addProject(String value) throws Exception {
        Path path=Path.of(value).toRealPath();
        if(!Files.isDirectory(path))throw new IllegalArgumentException("请选择文件夹");
        for (var item : store.state.withArray("projects")) {
            if (!item.path("path").asText().equals(path.toString())) continue;
            var project = (ObjectNode) item;
            if (project.path("removed").asBoolean()) setProjectRemoved(project, false);
            return project.deepCopy();
        }
        var item=store.state.withArray("projects").addObject();item.put("id",DesktopStore.id());item.put("path",path.toString());
        item.put("name",path.getFileName()==null?path.toString():path.getFileName().toString());store.save();return item.deepCopy();
    }
    private ObjectNode removeProject(String id) throws Exception {
        var project = store.project(id);
        for (var session : store.state.withArray("sessions")) {
            if (id.equals(session.path("projectId").asText()) && active.containsKey(session.path("id").asText()))
                throw new IllegalStateException("请先停止该项目中的任务再移除项目");
        }
        setProjectRemoved(project, true);
        return DesktopJson.MAPPER.createObjectNode().put("ok", true);
    }
    private void setProjectRemoved(ObjectNode project, boolean removed) throws Exception {
        var previous = project.get("removed");
        if (removed) project.put("removed", true);
        else project.remove("removed");
        try {
            store.save();
        } catch (Exception failure) {
            if (previous == null) project.remove("removed");
            else project.set("removed", previous);
            throw failure;
        }
    }
    private ObjectNode createSession(ObjectNode p) throws Exception {
        String approvalMode=p.has("approvalMode")?validateApprovalMode(p.get("approvalMode")):"on-request";
        var project=store.project(p.path("projectId").asText());
        Path workspace=Path.of(project.path("path").asText());
        String model=p.path("model").asText("");
        if(model.isBlank())model=config.defaultModel(workspace);
        String effort=ReasoningOptions.validate(model,p.path("reasoningEffort").asText("default"));
        var item=store.state.withArray("sessions").addObject();item.put("id",DesktopStore.id());item.put("projectId",project.path("id").asText());
        item.put("path",workspace.toString());item.put("title","新聊天");item.put("model",model);item.put("updatedAt",Instant.now().toString());
        saveCalibration(item, model, 1.0);
        item.put("approvalMode",approvalMode);item.put("reasoningEffort",effort);
        item.put("pinned",false);item.put("archived",false);item.putArray("history");item.putArray("turns");store.save();return item.deepCopy();
    }
    private ObjectNode updateSession(ObjectNode p) throws Exception {
        var stored=store.session(p.path("sessionId").asText());
        var session=stored.deepCopy();
        if(p.has("approvalMode"))session.put("approvalMode",validateApprovalMode(p.get("approvalMode")));
        if(p.has("title")){String title=p.path("title").asText().strip();if(title.isEmpty()||title.length()>160)throw new IllegalArgumentException("标题需要 1～160 个字符");session.put("title",title);}
        if(p.has("model")){String model=p.path("model").asText();if(model.length()>240||!model.contains(":"))throw new IllegalArgumentException("模型格式无效");session.put("model",model);}
        if(p.has("model")){
            session.put("reasoningEffort","default");
            saveCalibration(session, session.path("model").asText(), 1.0);
        }
        if(p.has("reasoningEffort"))session.put("reasoningEffort",ReasoningOptions.validate(session.path("model").asText(),p.path("reasoningEffort").asText("")));
        if(p.has("pinned"))session.put("pinned",p.path("pinned").asBoolean());
        if(p.has("archived")){if(active.containsKey(session.path("id").asText()))throw new IllegalStateException("请先停止当前任务再归档");session.put("archived",p.path("archived").asBoolean());}
        // 只替换会话设置，保留执行线程持有的轮次和历史节点。
        var fields=new ArrayList<>(List.of("title","model","pinned","archived","approvalMode","reasoningEffort"));
        fields.removeIf(field->!p.has(field)&&!(field.equals("reasoningEffort")&&p.has("model")));
        if(p.has("model"))fields.addAll(List.of("calibrationFactor","calibrationModel"));
        var previous=stored.deepCopy();
        for(String field:fields)stored.set(field,session.get(field));
        try {store.save();}catch(Exception failure){
            for(String field:fields){if(previous.has(field))stored.set(field,previous.get(field));else stored.remove(field);}
            throw failure;
        }
        var current=active.get(session.path("id").asText());
        if(p.has("model")&&current!=null)current.calibrationInvalidated=true;
        if(p.has("approvalMode")&&"auto".equals(session.path("approvalMode").asText())&&current!=null
                &&!current.token.isCancelled()&&current.approval!=null&&!current.approval.isDone()) {
            emit(current,"approval.automatic",Map.of("id",current.approvalId,"request",current.approvalRequest));
            current.approval.complete(ApprovalResult.approve());
        }
        var result=stored.deepCopy();result.remove("history");return result;
    }
    private ObjectNode deleteSession(ObjectNode p) throws Exception {
        String id = p.path("sessionId").asText();
        if (active.containsKey(id)) throw new IllegalStateException("请先停止当前任务再删除聊天");
        var session = store.session(id);
        var sessions = store.state.withArray("sessions");
        for (int index = 0; index < sessions.size(); index++) {
            if (sessions.get(index) != session) continue;
            sessions.remove(index);
            try {
                store.save();
            } catch (Exception failure) {
                sessions.insert(index, session);
                throw failure;
            }
            learnWorkflows.remove(id);
            return DesktopJson.MAPPER.createObjectNode().put("ok", true);
        }
        throw new IllegalArgumentException("会话不存在");
    }
    private static void saveCalibration(ObjectNode session, String model, double factor) {
        session.put("calibrationModel", model);
        session.put("calibrationFactor", factor);
    }
    private String validateApprovalMode(JsonNode value) {
        if(!value.isTextual()||!Set.of("on-request","auto").contains(value.asText()))
            throw new IllegalArgumentException("审批模式无效，请选择按需审批或帮我审批");
        return value.asText();
    }
    private Path workspace(ObjectNode p) throws Exception {
        if(p.hasNonNull("sessionId")&&!p.path("sessionId").asText().isBlank())return Path.of(store.session(p.path("sessionId").asText()).path("path").asText()).toRealPath();
        if(p.hasNonNull("projectId")&&!p.path("projectId").asText().isBlank())return Path.of(store.project(p.path("projectId").asText()).path("path").asText()).toRealPath();
        return home;
    }
    private ObjectNode start(ObjectNode p) throws Exception {
        String id=p.path("sessionId").asText(), input=p.path("input").asText().strip();
        if(input.isEmpty()||input.length()>200000)throw new IllegalArgumentException("请输入任务，内容不能超过 200000 字符");
        var session=store.session(id);Path workspace=Path.of(session.path("path").asText()).toRealPath();
        if(busy.containsKey(workspace))throw new IllegalStateException("该工作目录已有任务运行，请等待结束或先停止。输入内容已保留。");
        if(session.path("archived").asBoolean())throw new IllegalStateException("请先恢复此聊天");
        String model=session.path("model").asText();
        String turnId=DesktopStore.id();
        var attachments=p.withArray("attachments");
        if(input.startsWith("/")&&!attachments.isEmpty())throw new IllegalArgumentException("斜杠指令暂不接受附件，请移除附件或使用普通消息发送");
        StringBuilder prompt=new StringBuilder(input);
        var imageParts=new ArrayList<com.xhlcli.model.ContentPart>();
        if(attachments.size()>8)throw new IllegalArgumentException("单次最多添加 8 个附件");
        for(var attachment:attachments) {
            Path file=Path.of(attachment.path("path").asText()).toRealPath();
            if(!Files.isRegularFile(file)||Files.size(file)>10*1024*1024)throw new IllegalArgumentException("附件须为不超过 10 MB 的普通文件");
            if(attachment.path("type").asText().equals("image")) {
                try(var client=config.client(workspace,model)) {if(!client.capabilities().supportsVision())throw new IllegalArgumentException("当前模型不支持图片，请切换支持视觉的模型");}
                Path dir=home.resolve(".xhlcli/desktop/attachments").resolve(id);Files.createDirectories(dir);
                String extension=file.getFileName().toString().replaceAll("^.*\\.","").toLowerCase(Locale.ROOT);
                if(!List.of("png","jpg","jpeg","gif","webp").contains(extension))throw new IllegalArgumentException("不支持的图片格式");
                Path copy=dir.resolve(DesktopStore.id()+"."+extension);Files.copy(file,copy);
                try {Files.setPosixFilePermissions(copy,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));}
                catch(UnsupportedOperationException ignored){}
                var image=com.xhlcli.image.ImageReferenceParser.userMessage("@image:<"+copy+">",workspace);
                if(!image.hasImages())throw new IllegalArgumentException("图片读取失败，请检查文件内容或选择 PNG/JPEG 图片");
                imageParts.addAll(image.contentParts());
            } else {
                if(Files.size(file)>256*1024)throw new IllegalArgumentException("文本附件不能超过 256 KB，请改为在任务中引用文件路径");
                prompt.append("\n\n[用户附加文件：").append(file.getFileName()).append("]\n").append(Files.readString(file));
            }
        }
        var turn=session.withArray("turns").addObject();turn.put("id",turnId);turn.put("input",input);turn.put("model",model);
        turn.put("reasoningEffort",session.path("reasoningEffort").asText("default"));
        turn.put("status","running");turn.put("startedAt",Instant.now().toString());turn.set("attachments",attachments.deepCopy());turn.putArray("events");
        if(session.path("title").asText().equals("新聊天"))session.put("title",input.replaceAll("\\s+"," ").substring(0,Math.min(input.replaceAll("\\s+"," ").length(),40)));
        session.put("updatedAt",Instant.now().toString());
        var running=new ActiveTurn(id,turnId,workspace,turn);
        try {store.save();}catch(Exception failure){session.withArray("turns").remove(session.withArray("turns").size()-1);throw failure;}
        active.put(id,running);busy.put(workspace,id);
        var parts=new ArrayList<com.xhlcli.model.ContentPart>();parts.add(com.xhlcli.model.ContentPart.text(prompt.toString()));parts.addAll(imageParts);
        ChatMessage message=imageParts.isEmpty()?ChatMessage.user(prompt.toString()):ChatMessage.user(parts);
        workers.submit(()->run(session,running,model,message));
        return turn.deepCopy();
    }
    private void run(ObjectNode session, ActiveTurn running, String model, ChatMessage input) {
        DesktopChanges changes=new DesktopChanges(running.workspace,home);
        try {
            var resources=resources(running.workspace);
            resources.skills.scanAndReload();
            var command=DesktopCommands.parse(input.content());
            boolean clearHistory=command!=null&&command.name().equals("/clear");
            if(clearHistory&&!command.arguments().isBlank())throw new IllegalArgumentException("用法：/clear");
            boolean useAgent=!clearHistory&&DesktopCommands.requiresAgent(command,resources);
            if(useAgent) {
                try {String before=changes.capture(running.turnId,false);synchronized(this){running.turn.put("before",before);store.save();}}
                catch(Exception failure){emit(running,"notice",Map.of("message","快照不可用："+failure.getMessage()));}
            }
            if(running.token.isCancelled())throw new CancellationException("用户取消");
            List<ChatMessage> history;ObjectNode settings;
            synchronized(this){history=HISTORY_READER.readValue(session.withArray("history"));settings=session.deepCopy();}
            RunResult result;List<ChatMessage> nextHistory;
            com.xhlcli.context.ContextOptimizationReport optimization=null;
            double calibration=1.0;
            if(clearHistory) {
                synchronized(this){learnWorkflows.remove(running.sessionId);}
                result=new RunResult(running.turnId,RunStatus.COMPLETED,"已清空聊天上下文。","",0,TokenUsage.unknown());
                nextHistory=List.of();
            }else if(!useAgent) {
                String answer;
                if(command.name().equals("/learn")) {
                    answer=learn(running,command.arguments(),model,settings,history);
                    // 预览只展示在当前轮次，绝不能通过普通聊天历史向模型传递未选择的规则。
                    nextHistory=history;
                } else {
                    answer=DesktopCommands.local(command,resources,home,running.workspace,config,settings,history,running.token,target->{
                    synchronized(this){try {
                        updateSession(DesktopJson.MAPPER.createObjectNode().put("sessionId",running.sessionId).put("model",target));
                        emit(running,"session.model",Map.of("model",target));
                    }catch(Exception failure){throw new IllegalStateException(failure.getMessage(),failure);}}
                },traces);
                    nextHistory=new ArrayList<>(history);nextHistory.add(input);
                    if(!answer.isBlank())nextHistory.add(ChatMessage.assistant(answer.length()>16000?answer.substring(0,16000)+"\n[指令输出已节选]":answer));
                }
                result=new RunResult(running.turnId,RunStatus.COMPLETED,answer,"",0,TokenUsage.unknown());
            }else try(var adapter=new DesktopAgent(running.workspace,home,model,config,new ApprovalBridge(running),(type,value)->emit(running,type,value),resources,running.turn.path("reasoningEffort").asText("default"),
                    (goal,plan)->reviewPlan(running,goal,plan))) {
                adapter.setTraceRecorder(new com.xhlcli.trace.DefaultTraceRecorder(traces).scoped(running.sessionId, running.turnId,
                        text -> config.redact(text, running.workspace)));
                adapter.agent.restoreHistory(history);
                adapter.restoreCalibration(model, settings.path("calibrationModel").asText(),
                        settings.path("calibrationFactor").asDouble(1.0));
                RunEventSink sink=event->emit(running,event.getClass().getSimpleName(),event);
                result=command==null?adapter.agent.runMessage(input,sink,running.token):adapter.runCommand(command,sink,running.token);
                synchronized(this) { running.turn.put("traceRunId", result.runId()); }
                nextHistory=adapter.agent.history();
                optimization=adapter.agent.lastContextOptimization();
                calibration=adapter.agent.calibrationFactor();
            }
            synchronized(this) {
                if(!clearHistory||!running.token.isCancelled()) {
                    session.set("history",config.redactNode(DesktopJson.MAPPER.valueToTree(nextHistory),running.workspace));
                }
                if(clearHistory&&!running.token.isCancelled()) {
                    saveCalibration(session, session.path("model").asText(), 1.0);
                    session.remove("contextOptimization");
                }else if(useAgent&&!running.calibrationInvalidated&&model.equals(session.path("model").asText())) {
                    saveCalibration(session, model, calibration);
                }
                if(optimization!=null)session.set("contextOptimization",DesktopJson.MAPPER.valueToTree(optimization));
                running.turn.put("status",running.token.isCancelled()?"canceled":result.status().name().toLowerCase(Locale.ROOT));
                running.turn.put("answer",config.redact(result.finalAnswer(),running.workspace));running.turn.put("error",config.redact(result.reason(),running.workspace));
            }
        } catch(Exception failure) {
            synchronized(this){running.turn.put("status",running.token.isCancelled()?"canceled":"failed");running.turn.put("error",config.redact(Objects.toString(failure.getMessage(),failure.getClass().getSimpleName()),running.workspace));}
        } finally {
            try {if(running.turn.hasNonNull("before")){
                String after=changes.capture(running.turnId,true);
                synchronized(this){running.turn.put("after",after);running.turn.put("changeCount",changes.diff(running.turn.path("before").asText(),after).size());}
            }}
            catch(Exception failure){emit(running,"notice",Map.of("message","结束快照失败，本轮无法安全撤销"));}
            synchronized(this) {
                running.approval=null;running.planReview=null;running.turn.put("finishedAt",Instant.now().toString());active.remove(running.sessionId);busy.remove(running.workspace);
                try {store.save();}catch(Exception failure){running.turn.put("error","保存失败："+failure.getMessage());running.turn.put("status","failed");}
                var notification=DesktopJson.MAPPER.createObjectNode();notification.put("event","turn.finished");notification.put("sessionId",running.sessionId);
                notification.put("turnId",running.turnId);notification.set("data",running.turn.deepCopy());publish.accept(notification);
            }
        }
    }
    private String learn(ActiveTurn running, String args, String model, ObjectNode settings, List<ChatMessage> history) {
        Path workspace = running.workspace;
        LearnWorkflow workflow;
        synchronized (this) {
            workflow = learnWorkflows.computeIfAbsent(running.sessionId,
                    ignored -> new LearnWorkflow(text -> config.redact(text, workspace)));
        }
        var memory = new com.xhlcli.memory.MemoryManager(home.resolve(".xhlcli/memory"), workspace.resolve(".xhlcli/memory"));
        if (LearnWorkflow.isLocalAction(args) || !workflow.hasUsableConversation(history))
            return workflow.execute(args, history, null, memory, running.token);
        workflow.discard();
        try (var client = config.client(workspace, model, settings.path("reasoningEffort").asText("default"))) {
            return workflow.execute(args, history, client, memory, running.token);
        } catch (Exception failure) {
            workflow.discard();
            return "学习请求失败，未生成候选；请检查模型连接和设置。";
        }
    }

    private DesktopWorkspace resources(Path workspace) {
        return workspaces.computeIfAbsent(workspace,path->new DesktopWorkspace(home,path,config));
    }
    private synchronized void emit(ActiveTurn running, String type, Object value) {
        try {
            JsonNode data=config.redactNode(DesktopJson.MAPPER.valueToTree(value),running.workspace);
            var event=running.turn.withArray("events").addObject();event.put("type",type);event.set("data",data);
            long now=System.nanoTime();if(!type.equals("TextDelta")||now-running.lastSave>250_000_000){store.save();running.lastSave=now;}
            var notification=DesktopJson.MAPPER.createObjectNode();notification.put("event",type);notification.put("sessionId",running.sessionId);
            notification.put("turnId",running.turnId);notification.set("data",data);publish.accept(notification);
        }catch(Exception failure){running.token.cancel();throw new IllegalStateException("无法保存桌面事件",failure);}
    }
    private ObjectNode cancel(String id) throws Exception {
        var turn=active.get(id);if(turn==null)return DesktopJson.MAPPER.createObjectNode().put("status","idle");
        turn.turn.put("status","canceling");turn.token.cancel();
        if(turn.approval!=null)turn.approval.complete(ApprovalResult.reject("任务已取消"));
        if(turn.planReview!=null)turn.planReview.complete(PlanExecuteAgent.PlanReviewDecision.cancel());
        store.save();return DesktopJson.MAPPER.createObjectNode().put("status","canceling");
    }
    private ObjectNode approve(ObjectNode p) {
        var current=active.get(p.path("sessionId").asText());
        if(current==null||current.approval==null||current.token.isCancelled()||!Objects.equals(current.approvalId,p.path("approvalId").asText()))throw new IllegalStateException("审批已失效");
        boolean accepted=current.approval.complete(p.path("allow").asBoolean()?ApprovalResult.approve():ApprovalResult.reject("用户拒绝"));
        if(!accepted)throw new IllegalStateException("审批已处理");
        return DesktopJson.MAPPER.createObjectNode().put("ok",true);
    }
    /** 计划确认独立于工具审批，只有此入口能授权当前版本的计划。 */
    private ObjectNode respondToPlan(ObjectNode p) {
        var current=active.get(p.path("sessionId").asText());
        if(current==null||current.planReview==null||current.planReview.isDone()||current.token.isCancelled()
                ||!Objects.equals(current.planId,p.path("planId").asText()))
            throw new IllegalStateException("计划确认已失效，请查看当前计划");
        String action=p.path("action").asText();
        String feedback=p.hasNonNull("feedback")?p.get("feedback").asText("").strip():"";
        var decision=switch(action) {
            case "execute" -> {
                if(feedback.length()>MAX_PLAN_FEEDBACK_CHARS)throw new IllegalArgumentException("执行备注需要不超过 "+MAX_PLAN_FEEDBACK_CHARS+" 个字符");
                yield feedback.isEmpty()?PlanExecuteAgent.PlanReviewDecision.execute():PlanExecuteAgent.PlanReviewDecision.execute(feedback);
            }
            case "cancel" -> PlanExecuteAgent.PlanReviewDecision.cancel();
            case "supplement" -> {
                if(feedback.isEmpty()||feedback.length()>MAX_PLAN_FEEDBACK_CHARS)throw new IllegalArgumentException("修改意见需要 1～"+MAX_PLAN_FEEDBACK_CHARS+" 个字符");
                yield PlanExecuteAgent.PlanReviewDecision.supplement(feedback);
            }
            default -> throw new IllegalArgumentException("请选择执行、修改或取消计划");
        };
        // 先持久化用户决定，保存失败时不会释放执行线程。
        current.turn.put("status","running");
        emit(current,"plan.resolved",Map.of("id",current.planId,"action",action,
                "feedback",Objects.toString(decision.feedback(),"")));
        current.planReview.complete(decision);
        return DesktopJson.MAPPER.createObjectNode().put("ok",true);
    }
    private PlanExecuteAgent.PlanReviewDecision reviewPlan(ActiveTurn current,String goal,ExecutionPlan plan) {
        var future=new CompletableFuture<PlanExecuteAgent.PlanReviewDecision>();
        String id=DesktopStore.id();
        synchronized(this) {
            if(current.token.isCancelled())return PlanExecuteAgent.PlanReviewDecision.cancel();
            current.planReview=future;current.planId=id;current.turn.put("status","plan_review");
            var tasks=plan.getExecutionOrder().stream().map(plan::getTask).map(task->Map.of(
                    "id",task.getId(),"description",task.getDescription(),"type",task.getType().name(),
                    "dependencies",task.getDependencies())).toList();
            emit(current,"plan.ready",Map.of("id",id,"goal",goal,"summary",Objects.toString(plan.getSummary(),""),"tasks",tasks));
        }
        try {
            while(!current.token.isCancelled())try{return future.get(200,TimeUnit.MILLISECONDS);}catch(TimeoutException ignored){}
            return PlanExecuteAgent.PlanReviewDecision.cancel();
        }catch(InterruptedException failure) {
            Thread.currentThread().interrupt();current.token.cancel();return PlanExecuteAgent.PlanReviewDecision.cancel();
        }catch(ExecutionException failure) {
            return PlanExecuteAgent.PlanReviewDecision.cancel();
        }finally {
            synchronized(this) {
                // 停止/退出也记录决定；已确认的版本不会生成第二次决定。
                if(current.token.isCancelled()&&!future.isDone())future.complete(PlanExecuteAgent.PlanReviewDecision.cancel());
                boolean resolved=false;
                for(var event:current.turn.withArray("events"))if("plan.resolved".equals(event.path("type").asText())
                        &&id.equals(event.path("data").path("id").asText())){resolved=true;break;}
                if(!resolved)emit(current,"plan.resolved",Map.of("id",id,"action","cancel","feedback",""));
                current.planReview=null;current.turn.put("status",current.token.isCancelled()?"canceling":"running");
            }
        }
    }
    private JsonNode changes(ObjectNode p,boolean undo) throws Exception {
        var session=store.session(p.path("sessionId").asText());ObjectNode turn=null;
        for(var item:session.withArray("turns"))if(item.path("id").asText().equals(p.path("turnId").asText()))turn=(ObjectNode)item;
        if(turn==null)throw new IllegalArgumentException("轮次不存在");
        Path workspace=Path.of(session.path("path").asText()).toRealPath();
        if(busy.containsKey(workspace))throw new IllegalStateException("请等待该目录的任务停止后查看或撤销");
        var changes=new DesktopChanges(workspace,home);
        if(undo) {
            if(turn.path("undone").asBoolean())throw new IllegalStateException("该轮已撤销");
            changes.undo(turn.path("before").asText(),turn.path("after").asText());turn.put("undone",true);store.save();
            return DesktopJson.MAPPER.createObjectNode().put("ok",true);
        }
        return DesktopJson.MAPPER.valueToTree(changes.diff(turn.path("before").asText(),turn.path("after").asText()));
    }
    private final class ApprovalBridge implements HitlHandler {
        private final ActiveTurn current;
        ApprovalBridge(ActiveTurn current){this.current=current;}
        @Override public synchronized ApprovalResult requestApproval(ApprovalRequest request) {
            var future=new CompletableFuture<ApprovalResult>();String id=DesktopStore.id();
            synchronized(DesktopService.this){
                if(current.token.isCancelled())return ApprovalResult.reject("任务已取消");
                if("auto".equals(store.session(current.sessionId).path("approvalMode").asText())) {
                    com.xhlcli.trace.TraceContext.approval("auto", "");
                    emit(current,"approval.automatic",Map.of("id",id,"request",request));
                    return ApprovalResult.approve();
                }
                current.approval=future;current.approvalId=id;current.approvalRequest=request;current.turn.put("status","approval");
                emit(current,"approval.request",Map.of("id",id,"request",request));
            }
            try {
                while(!current.token.isCancelled())try{return future.get(200,TimeUnit.MILLISECONDS);}catch(TimeoutException ignored){}
                return ApprovalResult.reject("任务已取消");
            }catch(Exception failure){return ApprovalResult.reject("审批已中断");}
            finally {synchronized(DesktopService.this){current.approval=null;current.approvalRequest=null;if(active.get(current.sessionId)==current&&Set.of("running","approval","canceling").contains(current.turn.path("status").asText()))
                    current.turn.put("status",current.token.isCancelled()?"canceling":"running");emit(current,"approval.resolved",Map.of("id",id));}}
        }
        @Override public boolean isEnabled(){return true;}
        @Override public void setEnabled(boolean enabled){if(!enabled)throw new IllegalArgumentException("桌面端保持审批开启");}
    }
    private static final class ActiveTurn {
        boolean calibrationInvalidated;
        final String sessionId,turnId;final Path workspace;final ObjectNode turn;final CancellationToken token=new CancellationToken();
        CompletableFuture<ApprovalResult> approval;ApprovalRequest approvalRequest;String approvalId;long lastSave;
        CompletableFuture<PlanExecuteAgent.PlanReviewDecision> planReview;String planId;
        ActiveTurn(String sessionId,String turnId,Path workspace,ObjectNode turn){this.sessionId=sessionId;this.turnId=turnId;this.workspace=workspace;this.turn=turn;}
    }
    @Override public void close() throws Exception {
        synchronized(this){closing=true;learnWorkflows.clear();for(var turn:active.values()){turn.token.cancel();if(turn.approval!=null)turn.approval.complete(ApprovalResult.reject("应用退出"));
            if(turn.planReview!=null)turn.planReview.complete(PlanExecuteAgent.PlanReviewDecision.cancel());}}
        schedules.close();
        workers.shutdown();
        if(!workers.awaitTermination(8,TimeUnit.SECONDS)) {
            workers.shutdownNow();
            if(!workers.awaitTermination(1,TimeUnit.SECONDS))throw new IllegalStateException("执行线程尚未退出，保留状态锁直至进程结束");
        }
        for(var resources:workspaces.values())resources.close();
        traces.close();
        synchronized(this){store.save();store.close();}
    }
}
