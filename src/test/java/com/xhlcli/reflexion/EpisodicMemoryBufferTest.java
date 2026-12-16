package com.xhlcli.reflexion;

import com.xhlcli.context.*;
import com.xhlcli.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class EpisodicMemoryBufferTest {
    @TempDir Path project;
    static ReflexionTrajectory trajectory(Path project) {
        return new ReflexionTrajectory("run", project.toAbsolutePath().normalize().toString(), "maven 构建参数检查", RunStatus.FAILED,
                "MAX_ITERATIONS", 2, List.of(), "构建失败", Instant.now());
    }
    static ReflexionEpisode episode(Path project, String lesson) {
        return ReflexionEpisode.create(trajectory(project), new DeterministicTrajectoryEvaluator().evaluate(trajectory(project)),
                "maven 参数无效", "需核对项目构建参数 " + lesson, lesson, List.of("maven", "构建参数"), ReflexionEpisode.Confidence.HIGH);
    }
    @Test void atomicPersistenceReloadAndPrivateMode() throws Exception {
        var buffer = new EpisodicMemoryBuffer(project, ReflexionSettings.defaults());
        var saved = buffer.appendOrMerge(episode(project, "先检查 maven 构建参数"));
        assertEquals(saved, new EpisodicMemoryBuffer(project, ReflexionSettings.defaults()).findEpisode(saved.id()).orElseThrow());
        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(buffer.storageFile()));
        try (var files = Files.list(buffer.storageFile().getParent())) { assertFalse(files.anyMatch(p -> p.toString().endsWith(".tmp"))); }
        assertTrue(buffer.deleteEpisode(saved.id())); assertFalse(buffer.deleteEpisode(saved.id()));
        buffer.appendOrMerge(saved); buffer.clearEpisodes(); assertTrue(buffer.listEpisodes(50).isEmpty());
    }
    @Test void secretsAreRedactedOnWriteReadAndShow() throws Exception {
        String key = "sk-" + "testfixture".repeat(4), bearer = "fixture-credential-123456789";
        String privateKey = "-----BEGIN PRIVATE KEY-----\nfixture-private-material\n-----END PRIVATE KEY-----";
        var buffer = new EpisodicMemoryBuffer(project, ReflexionSettings.defaults());
        var e = episode(project, key + " Bearer " + bearer + " " + privateKey);
        buffer.appendOrMerge(e);
        String persisted = Files.readString(buffer.storageFile());
        for (String secret : List.of(key, bearer, "fixture-private-material")) assertFalse(persisted.contains(secret));
        // 直接写入带结构化敏感字段的旧记录，加载时也必须脱敏。
        var tree = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(e);
        ((com.fasterxml.jackson.databind.node.ObjectNode)tree).put("rootCause", "{\"api_key\":\"old-sensitive-value\"}");
        Files.writeString(buffer.storageFile(), tree + "\n");
        assertFalse(buffer.listEpisodes(1).getFirst().rootCause().contains("old-sensitive-value"));
    }
    @Test void mergesDuplicatesAndEvictsOldestUpdatedEpisode() throws Exception {
        var settings = new ReflexionSettings(true, 2, 3, 600, .15, Duration.ofSeconds(1), null);
        var buffer = new EpisodicMemoryBuffer(project, settings);
        var first = episode(project, "alpha 独立教训"); buffer.appendOrMerge(first);
        assertEquals(2, buffer.appendOrMerge(first).hitCount());
        // 不同根因和现象防止相似性合并。
        for (int i = 1; i <= 2; i++) {
            String time = Instant.now().plusSeconds(i).toString();
            buffer.appendOrMerge(new ReflexionEpisode("rfx-"+i, first.workspace(), "run", time, time, first.outcome(), 0,
                    "distinct symptom " + i, "different root " + i, "独立经验 " + i, List.of("t"+i), first.confidence(), 1));
        }
        assertEquals(2, buffer.listEpisodes(50).size()); assertTrue(buffer.findEpisode(first.id()).isEmpty());
    }
    @Test void highlySimilarCausesMergeAndKeepStableId() throws Exception {
        var buffer = new EpisodicMemoryBuffer(project, ReflexionSettings.defaults());
        var a = episode(project, "先核对 maven 参数"); buffer.appendOrMerge(a);
        var b = new ReflexionEpisode("rfx-other", a.workspace(), "next", a.createdAt(), a.updatedAt(), a.outcome(), 0,
                a.symptom(), a.rootCause(), "换一种措辞核对 maven 参数", a.tags(), a.confidence(), 1);
        var merged = buffer.appendOrMerge(b);
        assertEquals(a.id(), merged.id()); assertEquals(2, merged.hitCount()); assertEquals(b.lesson(), merged.lesson());
    }
    @Test void rejectsFileDirectoryAndLockSymlinks() throws Exception {
        Path outside = project.resolve("safe"); Files.createDirectories(outside);
        var settings = new ReflexionSettings(true, 50, 3, 600, .15, Duration.ofSeconds(1), project.resolve("link"));
        Files.createSymbolicLink(project.resolve("link"), outside);
        assertThrows(java.io.IOException.class, () -> new EpisodicMemoryBuffer(project, settings).listEpisodes(5));
        var normal = new EpisodicMemoryBuffer(project, ReflexionSettings.defaults()); normal.listEpisodes(5);
        Files.createSymbolicLink(normal.storageFile(), outside.resolve("target"));
        assertThrows(java.io.IOException.class, () -> normal.appendOrMerge(episode(project, "教训")));
        Files.delete(normal.storageFile()); Files.createDirectory(normal.storageFile());
        assertThrows(java.io.IOException.class, () -> normal.listEpisodes(5));
        Files.delete(normal.storageFile()); Files.delete(normal.storageFile().resolveSibling("episodes.lock"));
        Files.createSymbolicLink(normal.storageFile().resolveSibling("episodes.lock"), outside.resolve("lock"));
        assertThrows(java.io.IOException.class, () -> normal.listEpisodes(5));
    }
    @Test void multipleInstancesSerializeUpdatesAndOverrideRemainsProjectIsolated() throws Exception {
        var buffer = new EpisodicMemoryBuffer(project, ReflexionSettings.defaults());
        try (var pool = Executors.newFixedThreadPool(4)) {
            var futures = new ArrayList<Future<?>>();
            for (int i=0;i<16;i++) futures.add(pool.submit(() -> { new EpisodicMemoryBuffer(project, ReflexionSettings.defaults()).appendOrMerge(episode(project, "相同教训")); return null; }));
            for(var future:futures) future.get(5, TimeUnit.SECONDS);
        }
        assertEquals(16, buffer.listEpisodes(50).getFirst().hitCount());
        var shared = new ReflexionSettings(true, 50, 3, 600, .15, Duration.ofSeconds(1), project.resolve("shared"));
        var another = new EpisodicMemoryBuffer(project.resolve("another"), shared);
        new EpisodicMemoryBuffer(project, shared).appendOrMerge(episode(project, "当前项目经验"));
        assertTrue(another.listEpisodes(50).isEmpty()); another.clearEpisodes();
        assertEquals(1, new EpisodicMemoryBuffer(project, shared).listEpisodes(50).size());
    }
    /** 子进程入口仅供验证文件锁，复用当前测试 JVM 的类路径。 */
    public static class ProcessWriter {
        public static void main(String[] args) throws Exception {
            Path project = Path.of(args[0]);
            var buffer = new EpisodicMemoryBuffer(project, ReflexionSettings.defaults());
            for (int i = 0; i < 8; i++) buffer.appendOrMerge(episode(project, "跨进程相同教训"));
        }
    }
    @Test void fileLockSerializesSeparateJvmWriters() throws Exception {
        var processes = new ArrayList<Process>();
        try {
            for (int i = 0; i < 2; i++) processes.add(new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Djava.io.tmpdir=" + System.getProperty("java.io.tmpdir"),
                    "-cp", System.getProperty("java.class.path"), ProcessWriter.class.getName(), project.toString())
                    .redirectErrorStream(true).redirectOutput(project.resolve("writer-" + i + ".log").toFile()).start());
            for (var process : processes) { assertTrue(process.waitFor(10, TimeUnit.SECONDS)); assertEquals(0, process.exitValue()); }
            var entries = new EpisodicMemoryBuffer(project, ReflexionSettings.defaults()).listEpisodes(50);
            assertEquals(1, entries.size()); assertEquals(16, entries.getFirst().hitCount());
        } finally { processes.forEach(Process::destroyForcibly); }
    }
    @Test void mergingOlderEpisodeDoesNotOverwriteNewerEvidence() throws Exception {
        var buffer = new EpisodicMemoryBuffer(project, ReflexionSettings.defaults());
        var first = episode(project, "相同教训");
        String future = Instant.parse(first.updatedAt()).plusSeconds(60).toString();
        var newer = new ReflexionEpisode("newer",first.workspace(),"new-run",first.createdAt(),future,first.outcome(),0,
                "较新证据",first.rootCause(),first.lesson(),first.tags(),first.confidence(),1);
        buffer.appendOrMerge(newer);var merged=buffer.appendOrMerge(first);
        assertEquals("new-run",merged.runId());assertEquals(future,merged.updatedAt());assertEquals("较新证据",merged.symptom());assertEquals(2,merged.hitCount());
    }
    @Test void relevanceChineseEnglishTagsConfidenceAndStrictBudgets() {
        var first = episode(project, "先检查 maven 构建参数");
        var other = episode(project, "无关渲染配置");
        other = new ReflexionEpisode(other.id(), other.workspace(), other.runId(), other.createdAt(), other.updatedAt(), other.outcome(), 0,
                "图像", "渲染", "无关渲染配置", List.of("blender"), ReflexionEpisode.Confidence.LOW, 1);
        var recall = new EpisodicMemoryRetriever().recall(List.of(other, first), "maven 构建参数", List.of(), 1, 600, .15);
        assertEquals(first.id(), recall.selected().getFirst().episode().id());
        assertTrue(recall.estimatedTokens() <= 600); assertTrue(recall.fitBudget(5).selected().isEmpty());
        assertTrue(new EpisodicMemoryRetriever().recall(List.of(first), "完全无关天气", List.of(), 3, 600, .15).selected().isEmpty());
        var tagged = new ReflexionEpisode("tagged", first.workspace(), "r", first.createdAt(), first.updatedAt(), first.outcome(), 0,
                "maven", "maven", "maven", List.of("maven"), ReflexionEpisode.Confidence.HIGH, 1);
        var plain = new ReflexionEpisode("plain", first.workspace(), "r", first.createdAt(), first.updatedAt(), first.outcome(), 0,
                "maven", "maven", "maven", List.of("other"), ReflexionEpisode.Confidence.LOW, 1);
        var ranked = new EpisodicMemoryRetriever().recall(List.of(plain, tagged), "maven", List.of(), 2, 1000, 0);
        assertEquals("tagged", ranked.selected().getFirst().episode().id());
        assertEquals(1.5 * 1.15 / .85, ranked.selected().getFirst().score()/ranked.selected().getLast().score(), 1e-6);
    }
    @Test void contextUsesCalibratedHardBudgetWithoutChangingHistory() {
        var history = new ArrayList<>(List.of(ChatMessage.system("规则"), ChatMessage.user("任务")));
        var recall = EpisodicRecallResult.of(List.of(new EpisodicRecallResult.Match(episode(project,"先核对 maven 参数"),1)));
        var budget = new TokenBudget(500, 50, 0, 0); budget.restoreCalibration(2.5);
        var assembled = new ContextAssembler(budget).withCalibratedReflexion(history,List.of(),recall);
        assertTrue(budget.remainingHardBudget(assembled.messages(), List.of()) >= 0); assertEquals(2,history.size());
        if (!assembled.recall().selected().isEmpty()) assertEquals(ChatMessage.Role.USER, assembled.messages().get(1).role());
        var tiny = new ContextAssembler(new TokenBudget(10,0,0,0)).withCalibratedReflexion(history,List.of(),recall);
        assertTrue(tiny.recall().selected().isEmpty());
        assertDoesNotThrow(() -> new ContextAssembler(new TokenBudget(1,0,0,0)).withCalibratedReflexion(history,List.of(),recall));
    }
    @Test void settingsValidateAndReadEnvironment() {
        var settings = ReflexionSettings.fromEnvironment(Map.of("XHLCLI_REFLEXION_ENABLED","false","XHLCLI_REFLEXION_MAX_EPISODES","4","XHLCLI_REFLEXION_TOP_K","99","XHLCLI_REFLEXION_MIN_SCORE","NaN"));
        assertFalse(settings.enabled()); assertEquals(4,settings.maxEpisodes()); assertEquals(3,settings.topK()); assertEquals(.15,settings.minScore());
        assertThrows(IllegalArgumentException.class, () -> new ReflexionSettings(true,0,3,600,.15,Duration.ofSeconds(1),null));
    }
    @Test void corruptedJsonlLineIsSkippedWithoutBreakingValidEpisodes() throws Exception {
        var buffer = new EpisodicMemoryBuffer(project, ReflexionSettings.defaults());
        var saved = buffer.appendOrMerge(episode(project, "保持有效教训可读"));
        Files.writeString(buffer.storageFile(), "{not-valid-json\n", StandardOpenOption.APPEND);
        var loaded = buffer.listEpisodes(10);
        assertEquals(1, loaded.size());
        assertEquals(saved.id(), loaded.getFirst().id());
    }
}
