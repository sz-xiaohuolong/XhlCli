package com.xhlcli.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class LongTermMemoryTest {

    @Test
    void readsOldAndExtendedRecordsWhileSkippingBrokenLines(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("long_term.jsonl");
        Files.writeString(file, """
                {"id":"old","content":"使用 Java 21","scope":"project","timestamp":"2026-01-01T00:00:00Z","source":"user"}
                不是 JSON
                null
                {"id":"new","content":"使用 Redis","scope":"project","timestamp":"2026-01-01T00:00:00Z","source":"user","pinned":true,"expiresAt":"2099-01-01T00:00:00Z","supersededBy":null}
                """);
        var entries = new LongTermMemory(file).loadAll();
        assertEquals(List.of("old", "new"), entries.stream().map(MemoryEntry::id).toList());
    }

    @Test
    void testSaveAndLoad(@TempDir Path tempDir) {
        Path memFile = tempDir.resolve("test_memory.jsonl");
        LongTermMemory ltm = new LongTermMemory(memFile);

        MemoryEntry entry1 = MemoryEntry.create("Test memory 1", "global", "user");
        assertTrue(ltm.save(entry1));

        List<MemoryEntry> entries = ltm.loadAll();
        assertEquals(1, entries.size());
        assertEquals("Test memory 1", entries.get(0).content());
        assertEquals("global", entries.get(0).scope());

        MemoryEntry entry2 = MemoryEntry.create("Test memory 2", "project", "agent");
        assertTrue(ltm.save(entry2));

        entries = ltm.loadAll();
        assertEquals(2, entries.size());

        assertTrue(ltm.delete(entry1.id()));
        entries = ltm.loadAll();
        assertEquals(1, entries.size());
        assertEquals("Test memory 2", entries.get(0).content());

        ltm.clear();
        assertTrue(ltm.loadAll().isEmpty());
    }

    @Test
    void deduplicatesOnlyActiveSameScopeEntries(@TempDir Path dir) {
        Clock clock = Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC);
        Path file = dir.resolve("long_term.jsonl");
        LongTermMemory ltm = new LongTermMemory(file, clock);

        assertTrue(ltm.save(new MemoryEntry("p1", "测试命令是 mvn test", "project", "2026-11-01T00:00:00Z", "user")));
        assertFalse(ltm.save(new MemoryEntry("p2", "  测试命令是   MVN  test  ", "project", "2026-11-02T00:00:00Z", "user")));
        // 不同 scope 不互相拦截
        assertTrue(ltm.save(new MemoryEntry("g1", "测试命令是 mvn test", "global", "2026-11-02T00:00:00Z", "user")));
        // 矛盾事实不自动覆盖
        assertTrue(ltm.save(new MemoryEntry("j17", "本项目使用 Java 17", "project", "2026-11-01T00:00:00Z", "user")));
        assertTrue(ltm.save(new MemoryEntry("j21", "本项目使用 Java 21", "project", "2026-11-02T00:00:00Z", "user")));

        // 已过期或已替代记录不阻塞新写入
        assertTrue(ltm.save(new MemoryEntry("exp", "旧配置", "project", "2026-01-01T00:00:00Z", "user",
                false, "2026-11-01T00:00:00Z", null)));
        assertTrue(ltm.save(new MemoryEntry("exp-new", "旧配置", "project", "2026-11-30T00:00:00Z", "user")));

        assertTrue(ltm.save(new MemoryEntry("sup", "旧数据库", "project", "2026-01-01T00:00:00Z", "user",
                false, null, "sup-new")));
        assertTrue(ltm.save(new MemoryEntry("sup-new", "旧数据库", "project", "2026-11-30T00:00:00Z", "user")));

        assertEquals(8, ltm.loadAll().size());
    }

    @Test
    void deletePreservesBrokenLinesAndLeavesNoTempFiles(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("long_term.jsonl");
        Files.writeString(file, """
                {"id":"a","content":"保留记忆","scope":"project","timestamp":"2026-01-01T00:00:00Z","source":"user"}
                broken line
                {"id":"b","content":"待删除记忆","scope":"project","timestamp":"2026-01-01T00:00:00Z","source":"user"}
                """);
        LongTermMemory ltm = new LongTermMemory(file);

        assertTrue(ltm.delete("b"));
        var read = ltm.read();
        assertFalse(read.readFailed());
        assertEquals(List.of("a"), read.entries().stream().map(MemoryEntry::id).toList());
        assertEquals(1, read.diagnostics().size());

        try (var stream = Files.list(dir)) {
            List<String> tmpFiles = stream.map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(".tmp"))
                    .toList();
            assertTrue(tmpFiles.isEmpty(), "不应残留临时文件: " + tmpFiles);
        }
    }

    @Test
    void surfacesIoErrorsInsteadOfSwallowing(@TempDir Path dir) throws Exception {
        Path fileAsDir = dir.resolve("long_term.jsonl");
        Files.createDirectory(fileAsDir);
        Files.writeString(fileAsDir.resolve("nested.txt"), "keep non-empty");
        LongTermMemory ltm = new LongTermMemory(fileAsDir);

        assertThrows(UncheckedIOException.class, () -> ltm.save(MemoryEntry.create("内容", "project", "user")));
        assertThrows(UncheckedIOException.class, () -> ltm.delete("any-id"));
        assertThrows(UncheckedIOException.class, ltm::clear);
    }

    @Test
    void serializesConcurrentSaveAndDeleteAcrossInstancesWithoutDataLoss(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("long_term.jsonl");
        LongTermMemory seed = new LongTermMemory(file);
        int toDeleteCount = 15;
        List<String> deleteIds = new ArrayList<>();
        for (int i = 0; i < toDeleteCount; i++) {
            MemoryEntry e = new MemoryEntry("del-" + i, "待删条目 " + i, "project", "2026-01-01T00:00:00Z", "user");
            assertTrue(seed.save(e));
            deleteIds.add(e.id());
        }

        int toSaveCount = 25;
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < toSaveCount; i++) {
            int idx = i;
            tasks.add(() -> {
                start.await();
                LongTermMemory instance = new LongTermMemory(file);
                assertTrue(instance.save(new MemoryEntry("keep-" + idx, "并发新增条目 " + idx,
                        "project", "2026-01-02T00:00:00Z", "user")));
                return null;
            });
        }
        for (String id : deleteIds) {
            tasks.add(() -> {
                start.await();
                LongTermMemory instance = new LongTermMemory(file);
                assertTrue(instance.delete(id));
                return null;
            });
        }
        for (int i = 0; i < 10; i++) {
            tasks.add(() -> {
                start.await();
                var res = new LongTermMemory(file).read();
                assertFalse(res.readFailed());
                assertTrue(res.diagnostics().isEmpty(), "并发读不应读到半截损坏行: " + res.diagnostics());
                return null;
            });
        }

        List<Future<Void>> futures = tasks.stream().map(pool::submit).toList();
        start.countDown();
        try {
            for (Future<Void> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        var finalRead = seed.read();
        assertFalse(finalRead.readFailed());
        assertTrue(finalRead.diagnostics().isEmpty());
        Set<String> remainingIds = finalRead.entries().stream().map(MemoryEntry::id).collect(Collectors.toSet());
        assertEquals(toSaveCount, remainingIds.size());
        for (int i = 0; i < toSaveCount; i++) {
            assertTrue(remainingIds.contains("keep-" + i), "并发新增条目丢失: keep-" + i);
        }
    }
}
