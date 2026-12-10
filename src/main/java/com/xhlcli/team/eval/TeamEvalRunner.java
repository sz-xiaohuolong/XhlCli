package com.xhlcli.team.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.agent.ReactAgent;
import com.xhlcli.agent.RunLimits;
import com.xhlcli.agent.ScheduledTimeoutScheduler;
import com.xhlcli.config.SecretRedactor;
import com.xhlcli.context.ContextAssembler;
import com.xhlcli.context.TokenBudget;
import com.xhlcli.llm.CancellationToken;
import com.xhlcli.llm.LlmClient;
import com.xhlcli.llm.LlmException;
import com.xhlcli.llm.ModelCapabilities;
import com.xhlcli.llm.StreamListener;
import com.xhlcli.model.ChatMessage;
import com.xhlcli.model.ChatResponse;
import com.xhlcli.model.RunResult;
import com.xhlcli.model.RunStatus;
import com.xhlcli.model.TokenUsage;
import com.xhlcli.model.ToolDefinition;
import com.xhlcli.prompt.LayeredPromptAssembler;
import com.xhlcli.team.TeamOrchestrator;
import com.xhlcli.team.TeamPrompts;
import com.xhlcli.team.TeamRole;
import com.xhlcli.team.TeamRunMetrics;
import com.xhlcli.team.TeamRunMetrics.RoleMetrics;
import com.xhlcli.team.eval.EvalReport.Group;
import com.xhlcli.team.eval.EvalReport.Run;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

public final class TeamEvalRunner {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SINGLE_PROMPT = new LayeredPromptAssembler().assembleSystemPrompt();

    private final RunLimits limits;

    public TeamEvalRunner(Duration timeout) {
        limits = new RunLimits(15, timeout);
    }

    public EvalReport run(List<EvalTask> tasks, LlmClient client, String reasoning) throws InterruptedException {
        return run(tasks, "real", client.providerName(), client.modelName(), reasoning, task -> client);
    }

    public EvalReport runMock(List<EvalTask> tasks, String reasoning) throws InterruptedException {
        return run(tasks, "mock", "mock", "deterministic-mock", reasoning, MockEvalClient::new);
    }

    private EvalReport run(List<EvalTask> tasks, String mode, String provider, String model, String reasoning,
                           Function<EvalTask, LlmClient> clients) throws InterruptedException {
        var runs = new java.util.ArrayList<Run>();
        for (EvalTask task : tasks) {
            LlmClient client = clients.apply(task);
            for (Group group : Group.values()) {
                runs.add(runOnce(task, group, client));
            }
        }
        return EvalReport.summarize(mode, clean(provider), clean(model), reasoning, runs);
    }

    Run runOnce(EvalTask task, Group group, LlmClient client) throws InterruptedException {
        return runOnce(task, group, client, null);
    }

    Run runOnce(EvalTask task, Group group, LlmClient client, EvalEvidence evidence) throws InterruptedException {
        String runId = UUID.randomUUID().toString();
        long started = System.nanoTime();
        var token = new CancellationToken();
        var observed = new ObservedClient(client);
        var stopped = new java.util.concurrent.CountDownLatch(1);
        var future = new FutureTask<>(() -> {
            try { return evaluate(task, group, observed, token, runId, evidence); }
            finally { stopped.countDown(); }
        });
        Thread.ofVirtual().name("xhlcli-team-eval").start(future);
        try {
            return future.get(limits.timeout().toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException timeout) {
            Thread.startVirtualThread(token::cancel);
            future.cancel(true);
            if (evidence != null) { evidence.markIncomplete(); stopped.await(2, TimeUnit.SECONDS); }
            return incomplete(task, group, observed, runId, started, RunStatus.CANCELED, true, "已达评测限时");
        } catch (ExecutionException error) {
            return incomplete(task, group, observed, runId, started, RunStatus.FAILED, false, "评测运行异常");
        } catch (InterruptedException interrupted) {
            Thread.startVirtualThread(token::cancel);
            future.cancel(true);
            throw interrupted;
        }
    }

    private Run evaluate(EvalTask task, Group group, ObservedClient client, CancellationToken token, String runId, EvalEvidence evidence)
            throws IOException, InterruptedException {
        var workspace = Files.createTempDirectory("team-eval-run-").toRealPath();
        try (var quiet = new PrintStream(OutputStream.nullOutputStream());
             var scheduler = new ScheduledTimeoutScheduler()) {
            task.setup(workspace);
            if (evidence != null) evidence.start(workspace);
            var tools = EvalWorkspaceTools.create(workspace, "T5_CODE_AND_TEST".equals(task.id()), JSON,
                    evidence == null ? "" : task.id(), evidence == null ? () -> {} : evidence::recordInjectedFault);
            RunResult result;
            TeamRunMetrics metrics = null;
            long wall;
            if (group == Group.REACT_SINGLE) {
                var agent = new ReactAgent(ChatMessage.system(SINGLE_PROMPT), client, tools.executor(),
                        tools.definitions(), limits, scheduler, JSON, Clock.systemUTC(), () -> runId);
                agent.setProjectDirectory(workspace);
                if (evidence != null) agent.setTraceRecorder(evidence);
                agent.setContextAssembler(new ContextAssembler(new TokenBudget(128_000)));
                long started = System.nanoTime();
                result = agent.run(task.prompt(), event -> {}, token);
                wall = elapsedMs(started);
            } else {
                var team = new TeamOrchestrator(client, tools.executor(), tools.definitions(), null, quiet, 2, poolSize(group));
                team.setProjectDirectory(workspace);
                if (evidence != null) team.setTraceRecorder(evidence);
                result = team.run(task.prompt(), event -> {}, token);
                metrics = team.lastRunMetrics();
                wall = metrics.wallClockMs();
            }
            var verification = task.verify(workspace);
            RoleMetrics single = client.metrics(TeamRole.WORKER);
            int calls = metrics == null ? single.calls() : metrics.totalLlmCalls();
            TokenUsage usage = metrics != null ? metrics.totalUsage()
                    : calls == 0 ? TokenUsage.unknown() : single.usage();
            return new Run(task.id(), task.title(), task.category(), group, result.status(), "TIMEOUT".equals(result.reason()),
                    verification.passed(), clean(verification.detail()), wall, calls, usage, metrics);
        } finally {
            try { if (evidence != null) evidence.finish(workspace); }
            finally { EvalJavaCheck.deleteTree(workspace); }
        }
    }

    private static Run incomplete(EvalTask task, Group group, ObservedClient client, String runId, long started,
                                  RunStatus status, boolean timedOut, String detail) {
        long wall = elapsedMs(started);
        RoleMetrics worker = client.metrics(TeamRole.WORKER);
        RoleMetrics planner = client.metrics(TeamRole.PLANNER);
        RoleMetrics reviewer = client.metrics(TeamRole.REVIEWER);
        TeamRunMetrics metrics = group == Group.REACT_SINGLE ? null : new TeamRunMetrics(runId, status, poolSize(group),
                wall, planner, worker, reviewer, 0, 0, 0, 0, 0, 0);
        return new Run(task.id(), task.title(), task.category(), group, status, timedOut, false,
                detail, wall, metrics == null ? worker.calls() : metrics.totalLlmCalls(),
                metrics != null ? metrics.totalUsage() : worker.calls() == 0 ? TokenUsage.unknown() : worker.usage(), metrics);
    }

    private static int poolSize(Group group) {
        return group == Group.TEAM_SERIAL_1W ? 1 : 2;
    }

    private static long elapsedMs(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private static String clean(String text) {
        return SecretRedactor.redact(Objects.requireNonNullElse(text, ""), null)
                .replaceAll("[\\p{Cntrl}`|]", " ");
    }

    /** 记录单 Agent 的实际请求数，并在限时中断时保留各角色已经发出的调用。 */
    private static final class ObservedClient implements LlmClient {
        private static final class Counter {
            int started;
            long nanos;
            RoleMetrics finished = RoleMetrics.empty();

            RoleMetrics snapshot() {
                return new RoleMetrics(started, started == finished.calls() ? finished.usage() : TokenUsage.unknown(),
                        TimeUnit.NANOSECONDS.toMillis(nanos));
            }
        }

        private final LlmClient client;
        private final EnumMap<TeamRole, Counter> counters = new EnumMap<>(TeamRole.class);

        ObservedClient(LlmClient client) {
            this.client = client;
            for (TeamRole role : TeamRole.values()) counters.put(role, new Counter());
        }

        @Override
        public String providerName() { return client.providerName(); }

        @Override
        public String modelName() { return client.modelName(); }

        @Override
        public ModelCapabilities capabilities() { return client.capabilities(); }

        RoleMetrics metrics(TeamRole role) {
            Counter counter = counters.get(role);
            synchronized (counter) {
                return counter.snapshot();
            }
        }

        @Override
        public ChatResponse stream(List<ChatMessage> messages, List<ToolDefinition> tools,
                                   StreamListener listener, CancellationToken token) throws LlmException {
            Counter counter = counters.get(switch (messages.getFirst().content()) {
                case TeamPrompts.PLANNER_PROMPT -> TeamRole.PLANNER;
                case TeamPrompts.REVIEWER_PROMPT -> TeamRole.REVIEWER;
                default -> TeamRole.WORKER;
            });
            synchronized (counter) { counter.started++; }
            long started = System.nanoTime();
            TokenUsage usage = TokenUsage.unknown();
            try {
                ChatResponse result = client.stream(messages, tools, listener, token);
                usage = result.usage();
                return result;
            } catch (LlmException error) {
                // 只保留错误类别，防止供应商错误正文或异常链进入 Agent 日志。
                throw new LlmException(error.type(), "模型调用未完成：" + error.type(), error.retryable(), error.partialResponse());
            } catch (RuntimeException error) {
                throw new IllegalStateException("模型调用异常");
            } finally {
                synchronized (counter) {
                    counter.nanos += System.nanoTime() - started;
                    counter.finished = counter.finished.combine(new RoleMetrics(1, usage, 0));
                }
            }
        }
    }
}
