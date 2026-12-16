package com.xhlcli.agent;

import com.xhlcli.trace.*;
import com.xhlcli.reflexion.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.llm.CancellationToken;
import com.xhlcli.llm.LlmClient;
import com.xhlcli.llm.LlmErrorType;
import com.xhlcli.llm.LlmException;
import com.xhlcli.config.SecretRedactor;
import com.xhlcli.config.StreamingSecretRedactor;
import com.xhlcli.context.ContextAssembler;
import com.xhlcli.context.ContextCompactionPolicy;
import com.xhlcli.context.ContextCompactionReport;
import com.xhlcli.context.ConversationTurnGrouper;
import com.xhlcli.context.TokenBudget;
import com.xhlcli.context.ToolObservationFolder;
import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.ChatResponse;
import com.xhlcli.model.RunEvent;
import com.xhlcli.model.RunEventSink;
import com.xhlcli.model.RunResult;
import com.xhlcli.model.RunStatus;
import com.xhlcli.model.TokenUsage;
import com.xhlcli.model.ToolCall;
import com.xhlcli.model.ToolDefinition;
import com.xhlcli.model.ToolResult;
import com.xhlcli.tool.ToolExecutor;
import com.xhlcli.memory.ConversationHistoryCompactor;
import com.xhlcli.memory.MemoryEntry;
import com.xhlcli.memory.MemoryManager;
import com.xhlcli.memory.MemoryRecallResult;
import com.xhlcli.memory.MemoryRecallSettings;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Drives one serial structured-tool ReAct loop without committing partial protocol history. */
public final class ReactAgent implements AgentRunner {
    private static final AtomicLong FALLBACK_RUN_SEQUENCE = new AtomicLong();
    private static final Function<String, String> DEFAULT_EVENT_SANITIZER = value -> SecretRedactor.redact(value, null);
    private static final Supplier<StreamingSecretRedactor> DEFAULT_STREAM_SANITIZER =
            () -> new StreamingSecretRedactor(null);
    private static final Pattern EXPLICIT_CONSTRAINT = Pattern.compile(
            "(?i)必须|不得|严禁|禁止|不要|不能|务必|只能|只允许|只改|仅限|仅允许|仅修改|不允许|约束[：:]|"
                    + "\\b(?:must(?: not)?|do not|never|only modify|required)\\b");
    private static final Pattern STACK_TRACE_LINE = Pattern.compile(
            "^\\s*(?:at\\s+\\S+\\([^)]*\\)|(?:Caused by|Suppressed|Exception in thread):?.*"
                    + "|(?:[\\w$]+\\.)+[\\w$]*(?:Exception|Error)(?::.*)?"
                    + "|\\.\\.\\. \\d+ more|Traceback \\(most recent call last\\):|File \".+\", line \\d+.*)\\s*$");
    private static final Pattern LOG_LINE = Pattern.compile(
            "^\\s*(?:\\d{4}-\\d{2}-\\d{2}[T ][\\d:.+Z,-]+\\s+)?"
                    + "(?:\\[(?:TRACE|DEBUG|INFO|WARN|ERROR|FATAL)\\]|(?:TRACE|DEBUG|INFO|WARN|ERROR|FATAL)\\s+(?:\\S+\\s+)?[-:]).*");
    private static final int PINNED_INTENT_CHARS = 400;
    private static final int PINNED_GOAL_CHARS = 1000;
    private final ChatMessage systemMessage;
    private volatile LlmClient client;
    private final ToolExecutor executor;
    private volatile List<ToolDefinition> toolDefinitions;
    private final RunLimits limits;
    private final TimeoutScheduler timeoutScheduler;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Supplier<String> runIdSupplier;
    private final Function<String, String> eventSanitizer;
    private final Supplier<StreamingSecretRedactor> streamingSanitizerSupplier;
    private final GateHook gateHook;
    private List<ChatMessage> committedHistory;
    private ContextAssembler contextAssembler;
    private volatile AsyncReflexionEngine reflexionEngine;
    private volatile EpisodicRecallResult lastReflexionRecall = EpisodicRecallResult.empty();
    private volatile ReflexionTrajectory lastTrajectory;
    private final List<ReflexionTrajectory.ToolAttempt> turnToolAttempts = new ArrayList<>();
    private String turnGoal = "";
    public synchronized void setReflexionEngine(AsyncReflexionEngine engine) {
        reflexionEngine = engine;
        if (engine != null && engine.isEnabled() && contextAssembler == null)
            contextAssembler = new ContextAssembler(new TokenBudget(client.capabilities().maxContextWindow()));
    }
    public EpisodicRecallResult lastReflexionRecall() { return lastReflexionRecall; }
    public ReflexionTrajectory lastTrajectory() { return lastTrajectory; }

    private ConversationHistoryCompactor compactor;
    private Supplier<List<MemoryEntry>> memorySupplier;
    private MemoryManager recallMemory;
    private MemoryRecallSettings recallSettings = MemoryRecallSettings.defaults();
    private volatile MemoryRecallResult lastMemoryRecall;
    private java.nio.file.Path projectDirectory = java.nio.file.Path.of(".").toAbsolutePath().normalize();
    private volatile ContextCompactionPolicy compactionPolicy = ContextCompactionPolicy.defaults();
    private volatile ContextCompactionReport lastCompactionReport;
    private String pinnedGoal = "";
    private TraceRecorder traceRecorder = TraceRecorder.NO_OP;
    private volatile String lastRunId;
    public void setTraceRecorder(TraceRecorder recorder) { traceRecorder = recorder == null ? TraceRecorder.NO_OP : recorder; }
    public String lastRunId() { return lastRunId; }

    public synchronized void setProjectDirectory(java.nio.file.Path projectDirectory) {
        this.projectDirectory = projectDirectory != null ? projectDirectory : java.nio.file.Path.of(".").toAbsolutePath().normalize();
    }

    public synchronized void setContextAssembler(ContextAssembler contextAssembler) {
        this.contextAssembler = contextAssembler;
    }

    public synchronized void setCompactor(ConversationHistoryCompactor compactor) {
        this.compactor = compactor;
    }

    public synchronized void setClient(LlmClient client) {
        this.client = Objects.requireNonNull(client, "client");
        if (compactor != null) compactor.setClient(client);
        if (contextAssembler != null) {
            contextAssembler.getBudget().updateContextWindow(client.capabilities().maxContextWindow());
        }
    }

    public LlmClient getClient() {
        return client;
    }

    public synchronized void setMemorySupplier(Supplier<List<MemoryEntry>> memorySupplier) {
        this.memorySupplier = memorySupplier;
    }

    public synchronized void setMemoryRecall(MemoryManager memory, MemoryRecallSettings settings) {
        recallMemory = Objects.requireNonNull(memory);
        recallSettings = Objects.requireNonNull(settings);
    }

    public MemoryRecallResult lastMemoryRecall() { return lastMemoryRecall; }
    public MemoryRecallSettings memoryRecallSettings() { return recallSettings; }

    private volatile com.xhlcli.context.ContextOptimizer contextOptimizer = com.xhlcli.context.ContextOptimizer.disabled();
    private volatile com.xhlcli.context.ContextOptimizationReport lastContextOptimization;

    public synchronized void setContextOptimizer(com.xhlcli.context.ContextOptimizer optimizer) {
        contextOptimizer = Objects.requireNonNull(optimizer);
    }
    public com.xhlcli.context.ContextOptimizationReport lastContextOptimization() { return lastContextOptimization; }
    public boolean contextOptimizationEnabled() { return contextOptimizer.enabled(); }

    public void setCompactionPolicy(ContextCompactionPolicy policy) {
        compactionPolicy = Objects.requireNonNull(policy);
    }

    public ContextCompactionPolicy compactionPolicy() { return compactionPolicy; }
    public ContextCompactionReport lastCompactionReport() { return lastCompactionReport; }

    public synchronized void restoreCalibration(double factor) {
        if (contextAssembler != null) contextAssembler.getBudget().restoreCalibration(factor);
    }

    public synchronized double calibrationFactor() {
        return contextAssembler == null ? 1.0 : contextAssembler.getBudget().calibrationFactor();
    }

    public record ContextUsage(int window, double calibrationFactor, int historyTokens, int requestTokens, double ratio) {}

    public synchronized ContextUsage contextUsage() {
        if (contextAssembler == null) return null;
        var budget = contextAssembler.getBudget();
        var tools = toolDefinitions;
        return new ContextUsage(budget.getContextWindow(), budget.calibrationFactor(),
                TokenBudget.estimateTokens(committedHistory), budget.estimateCalibratedRequestInputTokens(committedHistory, tools),
                budget.usageRatio(committedHistory, tools));
    }

    public void setToolDefinitions(List<ToolDefinition> toolDefinitions) {
        this.toolDefinitions = toolDefinitions != null ? List.copyOf(toolDefinitions) : List.of();
    }

    private com.xhlcli.parallel.BoundedParallelExecutor parallelExecutor;
    private int maxConcurrency = 4;
    private java.time.Duration toolTimeout = java.time.Duration.ofSeconds(60);

    public void setParallelExecutor(com.xhlcli.parallel.BoundedParallelExecutor parallelExecutor) {
        this.parallelExecutor = parallelExecutor;
    }

    public void setConcurrencyLimits(int maxConcurrency, java.time.Duration toolTimeout) {
        this.maxConcurrency = maxConcurrency;
        if (toolTimeout != null) {
            this.toolTimeout = toolTimeout;
        }
    }

    public ReactAgent(
            ChatMessage systemMessage,
            LlmClient client,
            ToolExecutor executor,
            List<ToolDefinition> toolDefinitions,
            RunLimits limits,
            TimeoutScheduler timeoutScheduler,
            ObjectMapper mapper,
            Clock clock,
            Supplier<String> runIdSupplier) {
        this(systemMessage, client, executor, toolDefinitions, limits, timeoutScheduler, mapper, clock,
                runIdSupplier, DEFAULT_EVENT_SANITIZER, DEFAULT_STREAM_SANITIZER, GateHook.NOOP);
    }

    public ReactAgent(
            ChatMessage systemMessage,
            LlmClient client,
            ToolExecutor executor,
            List<ToolDefinition> toolDefinitions,
            RunLimits limits,
            TimeoutScheduler timeoutScheduler,
            ObjectMapper mapper,
            Clock clock,
            Supplier<String> runIdSupplier,
            Function<String, String> eventSanitizer) {
        this(systemMessage, client, executor, toolDefinitions, limits, timeoutScheduler, mapper, clock,
                runIdSupplier, eventSanitizer,
                () -> StreamingSecretRedactor.buffered(eventSanitizer), GateHook.NOOP);
    }

    public ReactAgent(
            ChatMessage systemMessage,
            LlmClient client,
            ToolExecutor executor,
            List<ToolDefinition> toolDefinitions,
            RunLimits limits,
            TimeoutScheduler timeoutScheduler,
            ObjectMapper mapper,
            Clock clock,
            Supplier<String> runIdSupplier,
            Function<String, String> eventSanitizer,
            Supplier<StreamingSecretRedactor> streamingSanitizerSupplier) {
        this(systemMessage, client, executor, toolDefinitions, limits, timeoutScheduler, mapper, clock,
                runIdSupplier, eventSanitizer, streamingSanitizerSupplier, GateHook.NOOP);
    }

    ReactAgent(
            ChatMessage systemMessage,
            LlmClient client,
            ToolExecutor executor,
            List<ToolDefinition> toolDefinitions,
            RunLimits limits,
            TimeoutScheduler timeoutScheduler,
            ObjectMapper mapper,
            Clock clock,
            Supplier<String> runIdSupplier,
            GateHook gateHook) {
        this(systemMessage, client, executor, toolDefinitions, limits, timeoutScheduler, mapper, clock,
                runIdSupplier, DEFAULT_EVENT_SANITIZER, DEFAULT_STREAM_SANITIZER, gateHook);
    }

    ReactAgent(
            ChatMessage systemMessage,
            LlmClient client,
            ToolExecutor executor,
            List<ToolDefinition> toolDefinitions,
            RunLimits limits,
            TimeoutScheduler timeoutScheduler,
            ObjectMapper mapper,
            Clock clock,
            Supplier<String> runIdSupplier,
            Function<String, String> eventSanitizer,
            Supplier<StreamingSecretRedactor> streamingSanitizerSupplier,
            GateHook gateHook) {
        this.systemMessage = Objects.requireNonNull(systemMessage, "systemMessage");
        if (systemMessage.role() != ChatMessage.Role.SYSTEM) {
            throw new IllegalArgumentException("systemMessage must have the SYSTEM role");
        }
        this.client = Objects.requireNonNull(client, "client");
        ToolExecutor rawExecutor = Objects.requireNonNull(executor, "executor");
        this.executor = (call, token) -> TraceExecution.executeTool(rawExecutor, call, token);
        this.toolDefinitions = List.copyOf(Objects.requireNonNull(toolDefinitions, "toolDefinitions"));
        this.limits = Objects.requireNonNull(limits, "limits");
        this.timeoutScheduler = Objects.requireNonNull(timeoutScheduler, "timeoutScheduler");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.runIdSupplier = Objects.requireNonNull(runIdSupplier, "runIdSupplier");
        this.eventSanitizer = Objects.requireNonNull(eventSanitizer, "eventSanitizer");
        this.streamingSanitizerSupplier = Objects.requireNonNull(
                streamingSanitizerSupplier, "streamingSanitizerSupplier");
        this.gateHook = Objects.requireNonNull(gateHook, "gateHook");
        this.committedHistory = List.of(systemMessage);
    }

    @Override
    public synchronized RunResult run(String input, RunEventSink events, CancellationToken userCancellation) {
        return runInternal(input,null,events,userCancellation);
    }

    /** 图形适配层传入已验证的用户消息；不重新解释正文中的终端图片或剪贴板宏。 */
    public synchronized RunResult runMessage(ChatMessage message, RunEventSink events, CancellationToken userCancellation) {
        Objects.requireNonNull(message,"message");
        if(message.role()!=ChatMessage.Role.USER)throw new IllegalArgumentException("只接受用户消息");
        return runInternal(message.content(),message,events,userCancellation);
    }

    private RunResult runInternal(String input, ChatMessage prepared, RunEventSink events, CancellationToken userCancellation) {
        turnToolAttempts.clear();
        turnGoal = TraceStore.redactStructured(input, eventSanitizer::apply);
        lastReflexionRecall = EpisodicRecallResult.empty();
        RunIdResolution resolution = resolveRunId();
        lastRunId = resolution.runId();
        try (var trace = TraceExecution.start(traceRecorder, lastRunId, "REACT", client.modelName(), projectDirectory, input)) {
            RunResult result = executeInternal(input, prepared, events, userCancellation, resolution);
            trace.finish(result); return result;
        }
    }

    private RunResult executeInternal(String input, ChatMessage prepared, RunEventSink events,
                                     CancellationToken userCancellation, RunIdResolution runIdResolution) {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(userCancellation, "userCancellation");
        String runId = runIdResolution.runId();
        RunLifecycle lifecycle = new RunLifecycle();
        EventSequencer sequencer = new EventSequencer(
                runId, events, clock, eventSanitizer, streamingSanitizerSupplier);
        CancellationToken operationCancellation = new CancellationToken();
        StartStopGate gate = new StartStopGate(gateHook);
        List<ChatMessage> workingHistory = new ArrayList<>(committedHistory);
        TokenUsage usage = TokenUsage.unknown();
        boolean receivedUsage = false;
        int iterations = 0;

        if (runIdResolution.failed()) {
            return finish(lifecycle, sequencer, runId, RunStatus.FAILED, "INTERNAL_ERROR", "", iterations, usage);
        }

        try (CancellationToken.Registration userRegistration = userCancellation.onCancel(
                () -> requestStop(StopReason.USER, operationCancellation, gate));
             TimeoutScheduler.Registration timeoutRegistration = timeoutScheduler.schedule(limits.timeout(),
                     () -> requestStop(StopReason.TIMEOUT, operationCancellation, gate))) {
            sequencer.emit(new RunEvent.RunStarted(sequencer.metadata(0), summarize(input)));
            if (input.isBlank()) {
                return finish(lifecycle, sequencer, runId, RunStatus.FAILED, "INVALID_INPUT", "", iterations, usage);
            }
            if (gate.stopReason() != StopReason.NONE) {
                return finishForStop(lifecycle, sequencer, runId, gate.stopReason(), iterations, usage);
            }
            if (!toolDefinitions.isEmpty() && !client.capabilities().supportsTools()) {
                String msg = "当前模型 [" + client.modelName() + "] 不支持工具调用 (supportsTools = false)。如需使用 Agent 执行任务，请使用 /model use 切换至支持工具的模型。";
                sequencer.emit(new RunEvent.TextDelta(sequencer.metadata(0), msg));
                return finish(lifecycle, sequencer, runId, RunStatus.FAILED, "MODEL_UNSUPPORTED_TOOLS", msg, iterations, usage);
            }
            ChatMessage currentInput = prepared != null ? prepared
                    : com.xhlcli.image.ImageReferenceParser.userMessage(input, projectDirectory);
            workingHistory.replaceAll(message -> message.withoutImageContent(
                    "历史图片附件已省略 {count} 张；如需重新查看，请重新引用或使用相关工具。"));
            workingHistory.add(currentInput);
            String turnPinnedGoal = updatePinnedGoal(pinnedGoal, input);
            ContextCompactionPolicy policy = compactionPolicy;
            ToolObservationFolder folder = observationFolder();
            TokenBudget budget = contextAssembler == null ? null : contextAssembler.getBudget();
            MemoryRecallResult turnRecall = null;
            EpisodicRecallResult turnReflexionRecall = null;
            boolean reflexionInjectionRecorded = false;
            int overflowedTools = 0;
            int reportedOverflow = 0;
            RepetitionGuard repetitionGuard = new RepetitionGuard(mapper);
            Set<String> callIds = new HashSet<>();
            int emptyResponses = 0;

            while (true) {
                RunResult stopped = finishIfStopped(lifecycle, sequencer, runId, gate, iterations, usage);
                if (stopped != null) {
                    return stopped;
                }
                if (iterations >= limits.maxIterations()) {
                    return finish(lifecycle, sequencer, runId, RunStatus.LIMIT_REACHED, "MAX_ITERATIONS", "", iterations, usage);
                }
                if (lifecycle.status() != RunStatus.THINKING) {
                    lifecycle.transitionTo(RunStatus.THINKING);
                }
                int modelIteration = iterations;
                ChatResponse response;
                int rawInputTokens = 0;
                try {
                    gateHook.beforePermit(GatePoint.MODEL_START);
                    if (!gate.permitStart()) {
                        RunResult stoppedBeforeModel = finishIfStopped(
                                lifecycle, sequencer, runId, gate, iterations, usage);
                        return stoppedBeforeModel != null ? stoppedBeforeModel
                                : finish(lifecycle, sequencer, runId, RunStatus.FAILED,
                                "INTERNAL_ERROR", "", iterations, usage);
                    }
                    gateHook.afterPermit(GatePoint.MODEL_START);
                    lifecycle.requireActive();
                    sequencer.emit(new RunEvent.ModelRequestStarted(sequencer.metadata(modelIteration)));
                    sequencer.beginTextStream();
                    // MCP 可异步更新工具；本次预算与发送必须使用同一份不可变快照。
                    List<ToolDefinition> requestTools = toolDefinitions;
                    List<MemoryEntry> activeMemories = budget != null && recallMemory == null && memorySupplier != null
                            ? memorySupplier.get() : null;
                    Function<List<ChatMessage>, List<ChatMessage>> requestCopy =
                            history -> prepareRequestCopy(history, activeMemories);
                    List<ChatMessage> toSend = requestCopy.apply(workingHistory);
                    if (budget != null) {
                        toSend = optimizeRequest(toSend, operationCancellation);
                        if (!operationCancellation.isCancelled()
                                && (budget.usageRatio(toSend, requestTools) >= policy.highWatermarkRatio()
                                || budget.remainingHardBudget(toSend, requestTools) < 0)) {
                            var attempt = compactHistory(workingHistory, toSend, requestCopy, requestTools, budget, policy,
                                    folder, turnPinnedGoal, currentInput, operationCancellation, overflowedTools, false);
                            workingHistory = attempt.history();
                            toSend = attempt.request();
                            lastCompactionReport = attempt.report();
                            reportedOverflow = overflowedTools;
                        } else if (!operationCancellation.isCancelled()
                                && (lastCompactionReport == null || overflowedTools > reportedOverflow)) {
                            int tokens = budget.estimateCalibratedRequestInputTokens(toSend, requestTools);
                            String detail = overflowedTools > 0 ? "已截断超长工具输出。" : "当前请求低于触发水位。";
                            lastCompactionReport = compactionReport(ContextCompactionReport.Status.NOT_NEEDED,
                                    tokens, tokens, 0, overflowedTools, 0, budget, detail);
                            reportedOverflow = overflowedTools;
                        }
                        RunResult stoppedDuringPreparation = finishIfStopped(lifecycle, sequencer, runId, gate, iterations, usage);
                        if (stoppedDuringPreparation != null) return stoppedDuringPreparation;
                        if (budget.remainingHardBudget(toSend, requestTools) < 0) {
                            sequencer.emitTextDelta(modelIteration, "当前问题、系统规则和工具已超过上下文估算预算，请缩小问题或清理历史后重试。\n");
                            sequencer.finishTextStream(modelIteration, true);
                            return finish(lifecycle, sequencer, runId, RunStatus.LIMIT_REACHED, "CONTEXT_BUDGET", "", iterations, usage);
                        }
                        if (recallMemory != null) {
                            if (turnRecall == null) {
                                turnRecall = recallForTurn(input, budget.remainingInputTokens(toSend, requestTools));
                            }
                            var assembled = contextAssembler.withCalibratedRecall(toSend, requestTools, turnRecall);
                            lastMemoryRecall = assembled.recall();
                            toSend = assembled.messages();
                        }
                        if (reflexionEngine != null && reflexionEngine.isEnabled()) {
                            try {
                                if (turnReflexionRecall == null) {
                                    var recent = committedHistory.stream().filter(m -> m.role() == ChatMessage.Role.USER)
                                            .map(ChatMessage::content).toList();
                                    turnReflexionRecall = reflexionEngine.recallForTask(input, recent,
                                            budget.remainingHardBudget(toSend, requestTools));
                                }
                                var assembled = contextAssembler.withCalibratedReflexion(toSend, requestTools, turnReflexionRecall);
                                lastReflexionRecall = assembled.recall(); toSend = assembled.messages();
                                if (!reflexionInjectionRecorded && !lastReflexionRecall.selected().isEmpty()) {
                                    reflexionEngine.recordInjection(lastReflexionRecall);
                                    reflexionInjectionRecorded = true;
                                }
                            } catch (RuntimeException unavailable) {
                                lastReflexionRecall = EpisodicRecallResult.empty();
                                java.util.logging.Logger.getLogger(ReactAgent.class.getName()).warning("反思教训注入失败，继续执行");
                            }
                        }
                        rawInputTokens = budget.estimateRequestInputTokens(toSend, requestTools);
                        RunResult stoppedBeforeSend = finishIfStopped(lifecycle, sequencer, runId, gate, iterations, usage);
                        if (stoppedBeforeSend != null) return stoppedBeforeSend;
                    }
                    var activeTrace = TraceExecution.current();
                    if (activeTrace != null) {
                        var requestMessages = toSend;
                        activeTrace.contextMetadata(() -> {
                            var data = TraceExecution.payload();
                            if (budget != null) {
                                data.put("estimatedTokens", budget.estimateCalibratedRequestInputTokens(requestMessages, requestTools));
                                data.put("usageRatio", budget.usageRatio(requestMessages, requestTools));
                                data.put("calibrationFactor", budget.calibrationFactor());
                            }
                            data.put("recalledMemoryCount", lastMemoryRecall == null ? (activeMemories == null ? 0 : activeMemories.size()) : lastMemoryRecall.selected().size());
                            data.set("reflexionEpisodeIds", mapper.valueToTree(lastReflexionRecall.selected().stream().map(m -> m.episode().id()).toList()));
                            data.put("reflexionTokens", lastReflexionRecall.estimatedTokens());
                            data.put("compactionStatus", lastCompactionReport == null ? "NOT_NEEDED" : lastCompactionReport.status().name());
                            data.put("compactionDetail", lastCompactionReport == null ? "" : lastCompactionReport.detail());
                            return data;
                        });
                    }
                    response = TraceExecution.stream(client, toSend, requestTools, delta -> {
                        if (!delta.isEmpty() && gate.stopReason() == StopReason.NONE) {
                            lifecycle.requireActive();
                            sequencer.emitTextDelta(modelIteration, delta);
                        }
                    }, operationCancellation);
                    sequencer.finishTextStream(modelIteration, true);
                } catch (LlmException failure) {
                    sequencer.finishTextStream(modelIteration, gate.stopReason() == StopReason.NONE);
                    RunResult stoppedAfterFailure = finishIfStopped(
                            lifecycle, sequencer, runId, gate, iterations, usage);
                    if (stoppedAfterFailure != null) {
                        return stoppedAfterFailure;
                    }
                    if (failure.type() == LlmErrorType.EMPTY_RESPONSE && ++emptyResponses < 2) {
                        continue;
                    }
                    return finish(lifecycle, sequencer, runId, RunStatus.FAILED, failure.type().name(), "", iterations,
                            usage, failure.type(), failure.getMessage(), failure.partialResponse());
                }
                RunResult stoppedAfterModel = finishIfStopped(lifecycle, sequencer, runId, gate, iterations, usage);
                if (stoppedAfterModel != null) {
                    return stoppedAfterModel;
                }
                if (budget != null) budget.recordActualUsage(rawInputTokens, response.usage());
                usage = receivedUsage ? combineUsage(usage, response.usage()) : response.usage();
                receivedUsage = true;
                sequencer.emit(new RunEvent.ModelRequestCompleted(
                        sequencer.metadata(iterations), response.usage()));
                if (!response.hasToolCalls()) {
                    if (response.content().isBlank()) {
                        if (++emptyResponses < 2) {
                            continue;
                        }
                        return finish(lifecycle, sequencer, runId, RunStatus.FAILED, "EMPTY_RESPONSE", "", iterations,
                                usage, LlmErrorType.EMPTY_RESPONSE, "Provider returned an empty response.",
                                sequencer.hasTextDelta());
                    }
                    workingHistory.add(response.assistantMessage());
                    String finalText = response.content();
                    int completionIterations = iterations;
                    TokenUsage completionUsage = usage;
                    gateHook.beforePermit(GatePoint.COMPLETION);
                    if (!gate.permitCompletion()) {
                        RunResult stoppedAtCompletion = finishIfStopped(
                                lifecycle, sequencer, runId, gate, iterations, usage);
                        return stoppedAtCompletion != null ? stoppedAtCompletion
                                : finish(lifecycle, sequencer, runId, RunStatus.FAILED,
                                "INTERNAL_ERROR", "", iterations, usage);
                    }
                    gateHook.afterPermit(GatePoint.COMPLETION);
                    committedHistory = List.copyOf(workingHistory);
                    pinnedGoal = turnPinnedGoal;
                    return finish(lifecycle, sequencer, runId, RunStatus.COMPLETED,
                            "", finalText, completionIterations, completionUsage);
                }
                emptyResponses = 0;
                String protocolFailure = validateCalls(response.toolCalls(), callIds);
                if (protocolFailure != null) {
                    return finish(lifecycle, sequencer, runId, RunStatus.FAILED,
                            protocolFailure, "", iterations, usage);
                }
                workingHistory.add(response.assistantMessage());
                lifecycle.transitionTo(RunStatus.CALLING_TOOL);
                List<ToolResult> results = new ArrayList<>();
                List<com.xhlcli.parallel.ParallelBatch> batches = com.xhlcli.parallel.ParallelBatchScheduler.schedule(
                        response.toolCalls(), toolDefinitions, maxConcurrency);
                com.xhlcli.parallel.BoundedParallelExecutor activeParallelExecutor = parallelExecutor;
                boolean shouldCloseExecutor = false;
                if (activeParallelExecutor == null) {
                    activeParallelExecutor = new com.xhlcli.parallel.BoundedParallelExecutor(maxConcurrency);
                    shouldCloseExecutor = true;
                }

                try {
                    for (com.xhlcli.parallel.ParallelBatch batch : batches) {
                        RunResult stoppedBeforeBatch = finishIfStopped(
                                lifecycle, sequencer, runId, gate, iterations, usage);
                        if (stoppedBeforeBatch != null) {
                            return stoppedBeforeBatch;
                        }

                        int currentIteration = iterations;
                        List<ToolResult> batchResults = activeParallelExecutor.executeBatch(
                                batch,
                                indexedCall -> {
                                    ToolCall call = indexedCall.call();
                                    gateHook.beforePermit(GatePoint.TOOL_START);
                                    if (!gate.permitStart()) {
                                        return null;
                                    }
                                    gateHook.afterPermit(GatePoint.TOOL_START);
                                    lifecycle.requireActive();
                                    sequencer.emit(new RunEvent.ToolStarted(
                                            sequencer.metadata(currentIteration),
                                            call.name(),
                                            summarize(call.argumentsJson())));
                                    ToolResult result = executor.execute(call, operationCancellation);
                                    if (result != null && gate.stopReason() == StopReason.NONE && !operationCancellation.isCancelled()) {
                                        sequencer.emit(new RunEvent.ToolCompleted(
                                                sequencer.metadata(currentIteration),
                                                result.toolName(),
                                                result.status(),
                                                result.elapsedMillis(),
                                                result.summary()));
                                    }
                                    return result;
                                },
                                toolTimeout,
                                operationCancellation
                        );

                        for (int index = 0; index < batchResults.size(); index++) {
                            var call = batch.calls().get(index).call();
                            var toolResult = batchResults.get(index);
                            TraceExecution.recordToolOutcome(call, toolResult);
                            var safeCall = new ToolCall(call.id(), call.name(), eventSanitizer.apply(call.argumentsJson()));
                            var safeResult = toolResult == null ? null : new ToolResult(toolResult.callId(), toolResult.toolName(),
                                    toolResult.status(), eventSanitizer.apply(toolResult.summary()), toolResult.data(), toolResult.elapsedMillis(),
                                    toolResult.truncated(), toolResult.originalChars(), "");
                            var attempt = ReflexionTrajectory.ToolAttempt.from(safeCall, safeResult);
                            turnToolAttempts.add(new ReflexionTrajectory.ToolAttempt(attempt.toolName(),
                                    eventSanitizer.apply(attempt.argumentsSummary()), attempt.success(), attempt.deniedByHitl(),
                                    attempt.errorCode(), attempt.exitCode(), eventSanitizer.apply(attempt.resultSummary())));
                            if (turnToolAttempts.size() > 20) turnToolAttempts.removeFirst();
                        }
                        RunResult stoppedAfterBatch = finishIfStopped(
                                lifecycle, sequencer, runId, gate, iterations, usage);
                        if (stoppedAfterBatch != null) {
                            return stoppedAfterBatch;
                        }

                        for (int bIdx = 0; bIdx < batch.calls().size(); bIdx++) {
                            com.xhlcli.parallel.IndexedToolCall indexedCall = batch.calls().get(bIdx);
                            ToolResult result = batchResults.get(bIdx);
                            if (result == null) {
                                return finish(lifecycle, sequencer, runId, RunStatus.FAILED,
                                        "INTERNAL_ERROR", "", iterations, usage);
                            }
                            results.add(result);
                            String observation = result.observationJson(mapper);
                            String capped = folder.capSingleObservation(observation, policy);
                            if (!capped.equals(observation) || result.data().has("overflow_file")) overflowedTools++;
                            workingHistory.add(ChatMessage.tool(indexedCall.call().id(), capped));
                        }
                    }
                } finally {
                    if (shouldCloseExecutor) {
                        activeParallelExecutor.close();
                    }
                }
                lifecycle.transitionTo(RunStatus.OBSERVING);
                iterations++;
                sequencer.emit(new RunEvent.IterationCompleted(
                        sequencer.metadata(iterations), response.toolCalls().size()));
                if (recordsRepetition(repetitionGuard, response.toolCalls(), results)) {
                    return finish(lifecycle, sequencer, runId, RunStatus.LIMIT_REACHED,
                            "REPETITION", "", iterations, usage);
                }
            }
        } catch (RuntimeException failure) {
            return finish(lifecycle, sequencer, runId, RunStatus.FAILED, "INTERNAL_ERROR", "", iterations, usage);
        }
    }

    private List<ChatMessage> prepareRequestCopy(List<ChatMessage> history, List<MemoryEntry> activeMemories) {
        if (activeMemories == null || activeMemories.isEmpty()) return List.copyOf(history);
        List<ChatMessage> request = new ArrayList<>(history);
        ChatMessage rules = contextAssembler.assemble(request.getFirst().content(), "", "", "", "",
                activeMemories, null, List.of()).getFirst();
        request.set(0, rules);
        return List.copyOf(request);
    }

    private List<ChatMessage> optimizeRequest(List<ChatMessage> request, CancellationToken cancellation) {
        if (!contextOptimizer.enabled()) return request;
        var optimized = contextOptimizer.optimize(request, client.modelName(), cancellation);
        lastContextOptimization = optimized.report();
        return optimized.messages();
    }

    private MemoryRecallResult recallForTurn(String input, int available) {
        var recentUsers = committedHistory.stream()
                .filter(message -> message.role() == ChatMessage.Role.USER
                        && !ConversationTurnGrouper.isCompactionSummaryMessage(message))
                .map(ChatMessage::content).toList();
        var query = recallSettings.query(input, recentUsers)
                .withTokenBudget(Math.min(recallSettings.tokenBudget(), available));
        try {
            return recallMemory.recall(query);
        } catch (RuntimeException failure) {
            return MemoryRecallResult.of(List.of(), true, false, List.of("记忆召回失败，本轮不注入动态记忆"));
        }
    }

    private ToolObservationFolder observationFolder() {
        return ToolObservationFolder.forProject(mapper, projectDirectory, eventSanitizer::apply);
    }

    private record CompactionAttempt(List<ChatMessage> history, List<ChatMessage> request, ContextCompactionReport report) {}

    private CompactionAttempt compactHistory(List<ChatMessage> original, List<ChatMessage> initialRequest,
                                              Function<List<ChatMessage>, List<ChatMessage>> requestCopy,
                                              List<ToolDefinition> tools, TokenBudget budget, ContextCompactionPolicy policy,
                                              ToolObservationFolder folder, String goal, ChatMessage currentInput,
                                              CancellationToken cancellation, int overflows, boolean manual) {
        int before = budget.estimateCalibratedRequestInputTokens(initialRequest, tools);
        if (cancellation.isCancelled()) return cancelledCompaction(original, initialRequest, budget, before, overflows);
        int target = budget.tokenThresholdForRatio(policy.lowWatermarkRatio());
        List<ChatMessage> foldedHistory = new ArrayList<>(original);
        var folded = folder.foldToTarget(requestCopy.apply(original), tools, budget, policy, target,
                budget.remainingHardBudget(initialRequest, tools) < 0);
        int folds = folded.foldedToolCount();
        if (folds > 0) {
            // 请求副本可能注入记忆或裁剪图片，只写回改变的工具观察。
            for (int i = 0; i < original.size(); i++) {
                if (original.get(i).role() == ChatMessage.Role.TOOL) foldedHistory.set(i, folded.messages().get(i));
            }
        }
        List<ChatMessage> afterFold = initialRequest;
        if (folds > 0 && !cancellation.isCancelled()) {
            var initialOptimization = lastContextOptimization;
            afterFold = manual ? folded.messages() : optimizeRequest(folded.messages(), cancellation);
            if (losesHardBudget(afterFold, initialRequest, tools, budget)) {
                lastContextOptimization = initialOptimization;
                foldedHistory = original;
                afterFold = initialRequest;
                folds = 0;
            }
        }
        boolean needsSummary = budget.estimateCalibratedRequestInputTokens(afterFold, tools) > target
                || budget.remainingHardBudget(afterFold, tools) < 0 || (manual && folds == 0);
        List<ChatMessage> result = foldedHistory;
        List<ChatMessage> request = afterFold;
        int summarized = 0;
        String detail = "";
        boolean enoughGroups = true;
        if (needsSummary && !cancellation.isCancelled()) {
            enoughGroups = ConversationTurnGrouper.group(foldedHistory).size() - policy.keepRecentGroups() > 1;
            if (!enoughGroups) {
                detail = "可压缩的历史消息组不足。";
            } else if (compactor == null) {
                detail = "当前会话未配置摘要模型。";
            } else {
                var outcome = compactor.compactLayered(foldedHistory, policy.keepRecentGroups(), goal,
                        cancellation, eventSanitizer, currentInput);
                detail = outcome.detail();
                if (outcome.compacted()) {
                    List<ChatMessage> candidate = new ArrayList<>();
                    candidate.add(original.getFirst());
                    candidate.addAll(outcome.compactedNonSystemMessages());
                    if (TokenBudget.estimateTokens(candidate) < TokenBudget.estimateTokens(foldedHistory)) {
                        var previousOptimization = lastContextOptimization;
                        var candidateRequest = requestCopy.apply(candidate);
                        if (!manual && !cancellation.isCancelled()) {
                            candidateRequest = optimizeRequest(candidateRequest, cancellation);
                        }
                        if (losesHardBudget(candidateRequest, afterFold, tools, budget)) {
                            lastContextOptimization = previousOptimization;
                            detail = "加入摘要后请求超过硬预算，已保留可发送的历史。";
                        } else {
                            result = candidate;
                            request = candidateRequest;
                            summarized = outcome.summarizedGroupCount();
                        }
                    } else {
                        detail = "摘要未减少上下文占用。";
                    }
                }
                if (manual && summarized == 0) {
                    result = original;
                    request = initialRequest;
                    folds = 0;
                }
            }
        }
        if (cancellation.isCancelled()) {
            return cancelledCompaction(original, initialRequest, budget, before, overflows);
        }
        int after = budget.estimateCalibratedRequestInputTokens(request, tools);
        ContextCompactionReport.Status status;
        if (summarized > 0) {
            status = ContextCompactionReport.Status.COMPACTED;
        } else if (folds > 0) {
            status = needsSummary ? ContextCompactionReport.Status.PARTIAL_FALLBACK : ContextCompactionReport.Status.FOLDED_ONLY;
        } else if (manual && !enoughGroups && before <= target) {
            status = ContextCompactionReport.Status.NOT_NEEDED;
        } else {
            status = ContextCompactionReport.Status.FAILED_PRESERVED;
        }
        return new CompactionAttempt(result, request, compactionReport(status, before, after, folds, overflows,
                summarized, budget, detail));
    }

    private static boolean losesHardBudget(List<ChatMessage> candidate, List<ChatMessage> previous,
                                           List<ToolDefinition> tools, TokenBudget budget) {
        return budget.remainingHardBudget(candidate, tools) < 0 && budget.remainingHardBudget(previous, tools) >= 0;
    }

    private static CompactionAttempt cancelledCompaction(List<ChatMessage> original, List<ChatMessage> request,
                                                          TokenBudget budget, int tokens, int overflows) {
        return new CompactionAttempt(original, request, compactionReport(ContextCompactionReport.Status.FAILED_PRESERVED,
                tokens, tokens, 0, overflows, 0, budget, "上下文压缩已取消。"));
    }

    private static ContextCompactionReport compactionReport(ContextCompactionReport.Status status, int before, int after,
                                                             int folds, int overflows, int summarized, TokenBudget budget,
                                                             String detail) {
        return new ContextCompactionReport(status, before, after, folds, overflows, summarized,
                before / (double) budget.effectiveInputLimit(), after / (double) budget.effectiveInputLimit(), detail);
    }

    public synchronized ContextCompactionReport compactHistoryNow(CancellationToken cancellationToken) {
        Objects.requireNonNull(cancellationToken);
        if (contextAssembler == null) {
            int tokens = TokenBudget.estimateTokens(committedHistory);
            lastCompactionReport = new ContextCompactionReport(ContextCompactionReport.Status.FAILED_PRESERVED,
                    tokens, tokens, 0, 0, 0, 0, 0, "当前会话未配置上下文预算。");
            return lastCompactionReport;
        }
        var attempt = compactHistory(committedHistory, committedHistory, List::copyOf, toolDefinitions,
                contextAssembler.getBudget(), compactionPolicy, observationFolder(), pinnedGoal, null,
                cancellationToken, 0, true);
        if (cancellationToken.isCancelled()) {
            int tokens = attempt.report().beforeTokens();
            lastCompactionReport = compactionReport(ContextCompactionReport.Status.FAILED_PRESERVED,
                    tokens, tokens, 0, 0, 0, contextAssembler.getBudget(), "上下文压缩已取消。");
        } else {
            lastCompactionReport = attempt.report();
            if (lastCompactionReport.foldedToolCount() > 0 || lastCompactionReport.summarizedGroups() > 0) {
                committedHistory = List.copyOf(attempt.history());
            }
        }
        return lastCompactionReport;
    }

    private String updatePinnedGoal(String previous, String input) {
        String safeInput = SecretRedactor.redact(eventSanitizer.apply(input), null);
        List<String> prose = new ArrayList<>();
        String fence = "";
        for (String line : safeInput.lines().toList()) {
            String text = line.strip();
            if (!fence.isEmpty()) {
                char marker = fence.charAt(0);
                if (text.startsWith(fence) && text.chars().allMatch(c -> c == marker)) fence = "";
            } else if (text.startsWith("```") || text.startsWith("~~~")) {
                int end = 3;
                while (end < text.length() && text.charAt(end) == text.charAt(0)) end++;
                fence = text.substring(0, end);
            } else if (!STACK_TRACE_LINE.matcher(line).matches() && !LOG_LINE.matcher(line).matches()) {
                prose.add(text);
            }
        }
        StringBuilder goal = new StringBuilder(boundedPrefix(previous, PINNED_GOAL_CHARS));
        if (goal.length() >= PINNED_GOAL_CHARS - 1) return goal.toString();
        if (goal.isEmpty()) {
            String leading = prose.stream().dropWhile(String::isBlank).takeWhile(line -> !line.isBlank())
                    .collect(java.util.stream.Collectors.joining(" "));
            goal.append(boundedPrefix(leading, PINNED_INTENT_CHARS));
        }
        for (String line : prose) {
            for (String sentence : line.split("(?<=[。！？；;])|(?<=[.!?])\\s+")) {
                String constraint = sentence.strip();
                if (EXPLICIT_CONSTRAINT.matcher(constraint).find() && goal.indexOf(constraint) < 0) {
                    if (!goal.isEmpty()) goal.append("\n");
                    goal.append(boundedPrefix(constraint, PINNED_GOAL_CHARS - goal.length()));
                }
                if (goal.length() >= PINNED_GOAL_CHARS - 1) return goal.toString().strip();
            }
        }
        return goal.toString().strip();
    }

    private static String boundedPrefix(String value, int maxChars) {
        int end = Math.min(maxChars, value.length());
        if (end > 0 && end < value.length() && Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return value.substring(0, end).stripTrailing();
    }

    @Override
    public synchronized void clearHistory() {
        committedHistory = List.of(systemMessage);
        lastMemoryRecall = null;
        lastReflexionRecall = EpisodicRecallResult.empty();
        lastContextOptimization = null;
        lastCompactionReport = null;
        pinnedGoal = "";
        if (contextAssembler != null) contextAssembler.getBudget().resetCalibration();
    }

    /** 接收同一前台会话内 Team 的最终结果，供下一轮追问使用。 */
    public synchronized void recordExternalTurn(String input, String result) {
        List<ChatMessage> updated = new ArrayList<>(committedHistory);
        updated.add(ChatMessage.user(input));
        updated.add(ChatMessage.assistant(result));
        pinnedGoal = updatePinnedGoal(pinnedGoal, input);
        committedHistory = List.copyOf(updated);
    }

    @Override
    public synchronized List<ChatMessage> history() {
        return committedHistory;
    }

    /** 恢复已提交的会话，始终保留当前规则并拒绝不完整的工具调用历史。 */
    public synchronized void restoreHistory(List<ChatMessage> saved) {
        Objects.requireNonNull(saved, "saved");
        List<ChatMessage> restored = new ArrayList<>();
        restored.add(systemMessage);
        java.util.Set<String> pending = new java.util.HashSet<>();
        String restoredGoal = "";
        for (ChatMessage message : saved) {
            if (message.role() == ChatMessage.Role.SYSTEM) {
                if (!ConversationTurnGrouper.isCompactionSummaryMessage(message)) continue;
                message = ChatMessage.user(message.content());
            }
            if (message.role() == ChatMessage.Role.TOOL) {
                if (!pending.remove(message.toolCallId())) throw new IllegalArgumentException("历史工具结果缺少对应调用");
            } else {
                if (!pending.isEmpty()) throw new IllegalArgumentException("历史包含未完成的工具调用");
                for (var call : message.toolCalls()) {
                    if (!pending.add(call.id())) throw new IllegalArgumentException("历史工具调用标识重复");
                }
            }
            if (message.role() == ChatMessage.Role.USER) {
                if (ConversationTurnGrouper.isCompactionSummaryMessage(message)) {
                    String anchor = ConversationHistoryCompactor.pinnedGoalFromSummary(message);
                    if (!anchor.isBlank()) restoredGoal = boundedPrefix(anchor, PINNED_GOAL_CHARS);
                } else {
                    restoredGoal = updatePinnedGoal(restoredGoal, message.content());
                }
            }
            restored.add(message);
        }
        if (!pending.isEmpty()) throw new IllegalArgumentException("历史包含未完成的工具调用");
        committedHistory = List.copyOf(restored);
        pinnedGoal = restoredGoal;
        lastCompactionReport = null;
    }

    private static void requestStop(
            StopReason requested,
            CancellationToken operationCancellation,
            StartStopGate gate) {
        if (gate.stop(requested)) {
            operationCancellation.cancel();
        }
    }

    private RunResult finishIfStopped(
            RunLifecycle lifecycle,
            EventSequencer sequencer,
            String runId,
            StartStopGate gate,
            int iterations,
            TokenUsage usage) {
        StopReason reason = gate.stopReason();
        return reason == StopReason.NONE ? null : finishForStop(lifecycle, sequencer, runId, reason, iterations, usage);
    }

    private RunResult finishForStop(
            RunLifecycle lifecycle, EventSequencer sequencer, String runId, StopReason reason, int iterations, TokenUsage usage) {
        return switch (reason) {
            case USER -> finish(lifecycle, sequencer, runId, RunStatus.CANCELED,
                    "USER_CANCELED", "", iterations, usage);
            case TIMEOUT -> finish(lifecycle, sequencer, runId, RunStatus.FAILED,
                    "TIMEOUT", "", iterations, usage, LlmErrorType.TIMEOUT,
                    "The run exceeded its overall timeout.", sequencer.hasTextDelta());
            case NONE -> throw new IllegalArgumentException("A stop reason is required");
        };
    }

    private RunResult finish(
            RunLifecycle lifecycle,
            EventSequencer sequencer,
            String runId,
            RunStatus status,
            String reason,
            String finalAnswer,
            int iterations,
            TokenUsage usage) {
        return finish(lifecycle, sequencer, runId, status, reason, finalAnswer, iterations, usage, null, "", false);
    }

    private RunResult finish(
            RunLifecycle lifecycle,
            EventSequencer sequencer,
            String runId,
            RunStatus status,
            String reason,
            String finalAnswer,
            int iterations,
            TokenUsage usage,
            LlmErrorType errorType,
            String safeMessage,
            boolean partialResponse) {
        if (lifecycle.finish(status)) {
            RunEvent.Metadata metadata = sequencer.metadata(iterations);
            switch (status) {
                case COMPLETED -> sequencer.emitTerminal(new RunEvent.RunCompleted(metadata, finalAnswer, usage));
                case FAILED -> sequencer.emitTerminal(new RunEvent.RunFailed(
                        metadata, reason, errorType, safeMessage, partialResponse));
                case CANCELED -> sequencer.emitTerminal(new RunEvent.RunCancelled(metadata, reason));
                case LIMIT_REACHED -> sequencer.emitTerminal(new RunEvent.RunLimitReached(metadata, reason));
                default -> throw new IllegalArgumentException("Terminal status is required");
            }
        }
        try {
            lastTrajectory = new ReflexionTrajectory(runId, projectDirectory.toAbsolutePath().normalize().toString(),
                    turnGoal, status, reason, iterations, turnToolAttempts, eventSanitizer.apply(finalAnswer), clock.instant());
            if (reflexionEngine != null) reflexionEngine.submitAsync(lastTrajectory);
        } catch (RuntimeException unavailable) {
            java.util.logging.Logger.getLogger(ReactAgent.class.getName()).warning("轨迹提交反思失败，继续返回执行结果");
        }
        return new RunResult(runId, status, finalAnswer, reason, iterations, usage);
    }

    private static String validateCalls(List<ToolCall> calls, Set<String> callIds) {
        for (ToolCall call : calls) {
            if (call == null || call.id() == null || call.id().isBlank()) {
                return "INVALID_TOOL_CALL_ID";
            }
            if (call.name() == null || call.name().isBlank()) {
                return "INVALID_TOOL_NAME";
            }
            if (!callIds.add(call.id())) {
                return "DUPLICATE_TOOL_CALL_ID";
            }
        }
        return null;
    }

    private static boolean recordsRepetition(
            RepetitionGuard repetitionGuard, List<ToolCall> calls, List<ToolResult> results) {
        try {
            return repetitionGuard.recordCompletedIteration(calls, results);
        } catch (IllegalArgumentException malformedArguments) {
            // Invalid arguments are a recoverable tool observation, not an agent protocol failure.
            return false;
        }
    }

    private RunIdResolution resolveRunId() {
        try {
            String runId = runIdSupplier.get();
            if (runId != null && !runId.isBlank()) {
                return new RunIdResolution(sanitizeRunId(runId), false);
            }
        } catch (RuntimeException ignored) {
            // The agent still needs a valid event identity to report the initialization failure.
        }
        return new RunIdResolution(nextSafeFallbackRunId(), true);
    }

    private String sanitizeRunId(String runId) {
        try {
            String sanitized = eventSanitizer.apply(runId);
            if (sanitized != null && !sanitized.isBlank()) {
                return sanitized;
            }
        } catch (RuntimeException ignored) {
            // A safe fallback keeps the run observable without exposing the supplier value.
        }
        return nextSafeFallbackRunId();
    }

    private static String nextSafeFallbackRunId() {
        return "internal-run-" + FALLBACK_RUN_SEQUENCE.incrementAndGet();
    }

    private static TokenUsage combineUsage(TokenUsage previous, TokenUsage next) {
        if (!previous.known() || !next.known()) {
            return TokenUsage.unknown();
        }
        return new TokenUsage(previous.inputTokens() + next.inputTokens(), previous.outputTokens() + next.outputTokens(), true);
    }

    private static String summarize(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= 200 ? value : value.substring(0, 200) + "…";
    }

    private enum StopReason {
        NONE,
        USER,
        TIMEOUT
    }

    enum GatePoint {
        MODEL_START,
        TOOL_START,
        COMPLETION
    }

    interface GateHook {
        GateHook NOOP = new GateHook() {};

        default void beforePermit(GatePoint point) {}

        default void afterPermit(GatePoint point) {}
    }

    private record RunIdResolution(String runId, boolean failed) {}

    private static final class StartStopGate {
        private GateState state = GateState.ACTIVE;
        private StopReason stopReason = StopReason.NONE;

        private StartStopGate(GateHook ignoredHook) {
        }

        private synchronized boolean permitStart() {
            return state == GateState.ACTIVE;
        }

        private synchronized boolean permitCompletion() {
            if (state != GateState.ACTIVE) {
                return false;
            }
            state = GateState.COMPLETING;
            return true;
        }

        private synchronized boolean stop(StopReason requested) {
            if (state != GateState.ACTIVE) {
                return false;
            }
            state = GateState.STOPPED;
            stopReason = requested;
            return true;
        }

        private synchronized StopReason stopReason() {
            return stopReason;
        }
    }

    private enum GateState {
        ACTIVE,
        STOPPED,
        COMPLETING
    }

    private static final class EventSequencer {
        private final String runId;
        private final RunEventSink sink;
        private final Clock clock;
        private final Function<String, String> sanitizer;
        private final Supplier<StreamingSecretRedactor> streamingSanitizerSupplier;
        private StreamingSecretRedactor streamingSanitizer;
        private final java.util.concurrent.atomic.AtomicLong sequence = new java.util.concurrent.atomic.AtomicLong();
        private volatile boolean textDeltaEmitted;
        private volatile boolean terminalEmitted;

        private EventSequencer(
                String runId,
                RunEventSink sink,
                Clock clock,
                Function<String, String> sanitizer,
                Supplier<StreamingSecretRedactor> streamingSanitizerSupplier) {
            this.runId = runId;
            this.sink = sink;
            this.clock = clock;
            this.sanitizer = sanitizer;
            this.streamingSanitizerSupplier = streamingSanitizerSupplier;
        }

        private synchronized RunEvent.Metadata metadata(int iteration) {
            return new RunEvent.Metadata(runId, sequence.incrementAndGet(), Instant.now(clock), iteration);
        }

        private synchronized void emit(RunEvent event) {
            if (terminalEmitted) {
                return;
            }
            if (event instanceof RunEvent.TextDelta) {
                textDeltaEmitted = true;
            }
            sink.accept(sanitize(event));
        }

        private void beginTextStream() {
            streamingSanitizer = Objects.requireNonNull(
                    streamingSanitizerSupplier.get(), "streaming sanitizer");
        }

        private void emitTextDelta(int iteration, String delta) {
            if (streamingSanitizer == null) {
                beginTextStream();
            }
            textDeltaEmitted = true;
            emitSafeText(iteration, streamingSanitizer.accept(delta));
        }

        private void finishTextStream(int iteration, boolean publish) {
            if (streamingSanitizer == null) {
                return;
            }
            String tail = streamingSanitizer.finish();
            streamingSanitizer = null;
            if (publish) {
                emitSafeText(iteration, tail);
            }
        }

        private synchronized void emitSafeText(int iteration, String text) {
            if (terminalEmitted || text.isEmpty()) {
                return;
            }
            sink.accept(new RunEvent.TextDelta(metadata(iteration), sanitize(text)));
        }

        private boolean hasTextDelta() {
            return textDeltaEmitted;
        }

        private synchronized void emitTerminal(RunEvent event) {
            if (terminalEmitted) {
                return;
            }
            terminalEmitted = true;
            try {
                sink.accept(sanitize(event));
            } catch (RuntimeException ignored) {
                // A failed renderer must not make the agent throw or retry a terminal event.
            }
        }

        private RunEvent sanitize(RunEvent event) {
            RunEvent.Metadata originalMetadata = event.metadata();
            RunEvent.Metadata metadata = new RunEvent.Metadata(
                    runId,
                    originalMetadata.sequence(),
                    originalMetadata.timestamp(),
                    originalMetadata.iteration());
            return switch (event) {
                case RunEvent.RunStarted started -> new RunEvent.RunStarted(metadata, sanitize(started.inputSummary()));
                case RunEvent.ModelRequestStarted started -> started;
                case RunEvent.TextDelta delta -> new RunEvent.TextDelta(metadata, sanitize(delta.text()));
                case RunEvent.ModelRequestCompleted completed -> completed;
                case RunEvent.ToolStarted started -> new RunEvent.ToolStarted(
                        metadata, sanitize(started.toolName()), sanitize(started.argumentsSummary()));
                case RunEvent.ToolCompleted completed -> new RunEvent.ToolCompleted(
                        metadata, sanitize(completed.toolName()), completed.status(), completed.elapsedMillis(),
                        sanitize(completed.summary()));
                case RunEvent.IterationCompleted completed -> completed;
                case RunEvent.RunCompleted completed -> new RunEvent.RunCompleted(
                        metadata, sanitize(completed.finalAnswer()), completed.usage());
                case RunEvent.RunFailed failed -> new RunEvent.RunFailed(
                        metadata,
                        sanitizeRequired(failed.reason(), "REDACTED_FAILURE"),
                        failed.errorType(),
                        failed.errorType() == null ? "" : sanitizeRequired(
                                failed.safeMessage(), "Failure details were redacted."),
                        failed.partialResponse());
                case RunEvent.RunCancelled cancelled -> new RunEvent.RunCancelled(metadata, sanitize(cancelled.reason()));
                case RunEvent.RunLimitReached limit -> new RunEvent.RunLimitReached(metadata, sanitize(limit.reason()));
            };
        }

        private String sanitize(String value) {
            return Objects.requireNonNull(sanitizer.apply(value), "event sanitizer result");
        }

        private String sanitizeRequired(String value, String fallback) {
            String sanitized = sanitize(value);
            return sanitized.isBlank() ? fallback : sanitized;
        }
    }
}
