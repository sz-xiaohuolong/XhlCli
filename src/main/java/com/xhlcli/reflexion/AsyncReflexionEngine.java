package com.xhlcli.reflexion;

import com.xhlcli.llm.CancellationToken;
import com.xhlcli.llm.LlmClient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.logging.Logger;

/** 每个项目的有界后台队列；后台失败只更新状态，不影响前台返回。 */
public final class AsyncReflexionEngine implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(AsyncReflexionEngine.class.getName());
    private final ReflexionSettings settings;
    private final EpisodicMemoryBuffer buffer;
    private final EpisodicMemoryRetriever retriever = new EpisodicMemoryRetriever();
    private final TrajectoryEvaluator evaluator;
    private final SelfReflector reflector;
    private final ThreadPoolExecutor worker;
    private final Object idle = new Object();
    private final Set<CancellationToken> active = ConcurrentHashMap.newKeySet();
    private final AtomicLong submitted = new AtomicLong(), skipped = new AtomicLong(), reflected = new AtomicLong(),
            failed = new AtomicLong(), injected = new AtomicLong(), dropped = new AtomicLong();
    private int pending;
    private volatile boolean closed;
    private volatile boolean closing;
    private volatile String lastSummary = "尚未评估";

    public AsyncReflexionEngine(Path project, ReflexionSettings settings, Supplier<LlmClient> clients) {
        this(project, settings, new DeterministicTrajectoryEvaluator(), new LlmSelfReflector(clients, settings.reflectionTimeout()));
    }
    public AsyncReflexionEngine(Path project, ReflexionSettings settings, TrajectoryEvaluator evaluator, SelfReflector reflector) {
        this.settings = settings; this.evaluator = evaluator; this.reflector = reflector;
        buffer = new EpisodicMemoryBuffer(project, settings);
        worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(32), r -> {
            Thread thread = new Thread(r, "xhlcli-reflexion-worker"); thread.setDaemon(true); return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    }
    public boolean isEnabled() { return settings.enabled() && !closed; }
    public EpisodicRecallResult recallForTask(String input, List<String> recent, int availableTokenBudget) {
        if (!isEnabled() || availableTokenBudget <= 0) return EpisodicRecallResult.empty();
        try {
            return retriever.recall(buffer.listEpisodes(settings.maxEpisodes()), input, recent, settings.topK(),
                    Math.min(availableTokenBudget, settings.tokenBudget()), settings.minScore());
        } catch (IOException | RuntimeException unavailable) {
            lastSummary = "情景记忆读取失败"; LOG.warning(lastSummary); return EpisodicRecallResult.empty();
        }
    }
    public void recordInjection(EpisodicRecallResult recall) { if (!recall.selected().isEmpty()) injected.incrementAndGet(); }
    public boolean submitAsync(ReflexionTrajectory trajectory) {
        synchronized (idle) {
            if (!isEnabled() || closing) return false;
            submitted.incrementAndGet();
            Runnable task = () -> {
                try { reflectNow(trajectory); }
                finally { synchronized (idle) { pending--; idle.notifyAll(); } }
            };
            if (worker.getQueue().remainingCapacity() == 0 && worker.getQueue().poll() != null) {
                pending--; dropped.incrementAndGet();
            }
            pending++;
            try { worker.execute(task); return true; }
            catch (RejectedExecutionException stopped) { pending--; dropped.incrementAndGet(); idle.notifyAll(); return false; }
        }
    }
    public Optional<ReflexionEpisode> reflectNow(ReflexionTrajectory trajectory) {
        if (!isEnabled()) return Optional.empty();
        var token = new CancellationToken(); active.add(token);
        try {
            if (closed) return Optional.empty();
            var verdict = evaluator.evaluate(trajectory); lastSummary = verdict.summary();
            if (!verdict.shouldReflect()) { skipped.incrementAndGet(); return Optional.empty(); }
            var episode = reflector.reflect(trajectory, verdict, token);
            if (token.isCancelled() || closed) return Optional.empty();
            if (episode.isEmpty()) { failed.incrementAndGet(); lastSummary = "反思未生成可用教训"; return Optional.empty(); }
            var saved = buffer.appendOrMerge(episode.get()); reflected.incrementAndGet();
            lastSummary = "已保存教训 " + saved.id(); return Optional.of(saved);
        } catch (Exception unavailable) {
            failed.incrementAndGet(); lastSummary = "反思或教训写入失败"; LOG.warning(lastSummary); return Optional.empty();
        } finally { active.remove(token); }
    }
    public boolean awaitIdle(Duration timeout) {
        long deadline = System.nanoTime() + Math.max(0, timeout.toNanos());
        synchronized (idle) {
            while (pending > 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) return false;
                try { TimeUnit.NANOSECONDS.timedWait(idle, remaining); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return false; }
            }
            return true;
        }
    }
    public ReflexionStats stats() {
        synchronized (idle) { return new ReflexionStats(submitted.get(), skipped.get(), reflected.get(), failed.get(), injected.get(), pending, dropped.get(), lastSummary); }
    }
    @FunctionalInterface private interface IoOperation<T> { T run() throws IOException; }
    private <T> T io(IoOperation<T> operation) {
        try { return operation.run(); }
        catch (IOException unavailable) { throw new UncheckedIOException("情景记忆存储不可用", unavailable); }
    }
    public List<ReflexionEpisode> listEpisodes(int limit) { return io(() -> buffer.listEpisodes(limit)); }
    public Optional<ReflexionEpisode> findEpisode(String id) { return io(() -> buffer.findEpisode(id)); }
    public boolean deleteEpisode(String id) { return io(() -> buffer.deleteEpisode(id)); }
    public void clearEpisodes() { io(() -> { buffer.clearEpisodes(); return null; }); }
    @Override public void close() {
        synchronized (idle) {
            if (closed || closing) return;
            closing = true;
            // 禁止继续入队，但让已提交的任务在两秒内正常写入。
            worker.shutdown();
        }
        boolean drained = awaitIdle(Duration.ofSeconds(2));
        synchronized (idle) { closed = true; }
        active.forEach(CancellationToken::cancel);
        if (!drained) {
            var abandoned = worker.shutdownNow();
            synchronized (idle) { pending -= abandoned.size(); dropped.addAndGet(abandoned.size()); idle.notifyAll(); }
        }
    }
}
