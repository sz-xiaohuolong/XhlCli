package com.xhlcli.memory;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 基于单文件 JSONL 的长期记忆存储。
 * 写操作通过进程内按路径锁与跨进程侧车文件锁串行化，并经同目录临时文件原子替换落盘。
 * 仅在当前存储文件内按 scope 与规范化文本跳过重复活跃记录，不做跨项目判重或自动事实冲突消解。
 */
public class LongTermMemory {
    private static final ConcurrentHashMap<Path, ReentrantLock> FILE_LOCKS = new ConcurrentHashMap<>();

    private final Path memoryFile;
    private final Path normalizedFile;
    private final ObjectMapper mapper;
    private final Clock clock;

    public LongTermMemory(Path memoryFile) {
        this(memoryFile, Clock.systemUTC());
    }

    public LongTermMemory(Path memoryFile, Clock clock) {
        this.memoryFile = Objects.requireNonNull(memoryFile, "memoryFile");
        this.normalizedFile = memoryFile.toAbsolutePath().normalize();
        this.mapper = new ObjectMapper();
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * 保存记忆条目；若当前文件中已存在同 scope、同生命周期元数据且规范化内容一致的活跃记录，则跳过并返回 false。
     */
    public boolean save(MemoryEntry entry) {
        return saveWithResult(entry).saved();
    }

    /** 保存或返回重复记录的 ID；判断与写入在同一文件锁内完成。 */
    public SaveResult saveWithResult(MemoryEntry entry) {
        Objects.requireNonNull(entry, "entry");
        checkMemoryPath();
        return withWriteLock(() -> {
            checkMemoryPath();
            List<String> rawLines = Files.exists(normalizedFile)
                    ? Files.readAllLines(normalizedFile, StandardCharsets.UTF_8)
                    : List.of();
            Instant now = clock.instant();
            String normalizedContent = normalizeContent(entry.content());
            for (String line : rawLines) {
                if (line.isBlank()) continue;
                MemoryEntry existing = tryParse(line);
                if (existing != null && isActiveDuplicate(existing, entry, normalizedContent, now)) {
                    return new SaveResult(false, existing.id());
                }
            }
            List<String> updated = new ArrayList<>(rawLines.size() + 1);
            updated.addAll(rawLines);
            updated.add(mapper.writeValueAsString(entry));
            writeLinesAtomically(updated);
            return new SaveResult(true, entry.id());
        });
    }

    public record SaveResult(boolean saved, String id) {}

    private void checkMemoryPath() {
        Path dir = normalizedFile.getParent();
        Path base = dir.getParent();
        // 只检查存储根下的路径；macOS 上工作区本身可能经过 /var 等系统链接。
        if (Files.isSymbolicLink(dir) || (base != null && base.endsWith(".xhlcli")
                && Files.isSymbolicLink(base)) || Files.isSymbolicLink(normalizedFile)
                || Files.isSymbolicLink(lockFile())) {
            throw new IllegalStateException("记忆存储路径不允许符号链接");
        }
    }

    public List<MemoryEntry> loadAll() {
        return new ArrayList<>(read().entries());
    }

    /** 保留逐行诊断；文件级故障不返回不完整快照。 */
    public ReadResult read() {
        ReentrantLock inProcessLock = inProcessLock();
        inProcessLock.lock();
        try {
            List<MemoryEntry> entries = new ArrayList<>();
            List<String> diagnostics = new ArrayList<>();
            try (BufferedReader reader = Files.newBufferedReader(memoryFile, StandardCharsets.UTF_8)) {
                String line;
                int lineNumber = 0;
                while ((line = reader.readLine()) != null) {
                    lineNumber++;
                    if (line.isBlank()) continue;
                    try {
                        MemoryEntry entry = mapper.readValue(line, MemoryEntry.class);
                        if (entry == null) throw new IllegalArgumentException("空记录");
                        entries.add(entry);
                    } catch (Exception e) {
                        // 不将原始内容或异常消息写入诊断，避免泄漏记忆数据。
                        diagnostics.add("第 " + lineNumber + " 行记忆无效，已跳过");
                    }
                }
            } catch (NoSuchFileException e) {
                return new ReadResult(List.of(), List.of(), false);
            } catch (IOException | SecurityException e) {
                return new ReadResult(List.of(), List.of("记忆存储读取失败"), true);
            }
            return new ReadResult(entries, diagnostics, false);
        } finally {
            inProcessLock.unlock();
        }
    }

    public record ReadResult(List<MemoryEntry> entries, List<String> diagnostics, boolean readFailed) {
        public ReadResult {
            entries = List.copyOf(entries);
            diagnostics = List.copyOf(diagnostics);
        }
    }

    public boolean delete(String id) {
        Objects.requireNonNull(id, "id");
        return withWriteLock(() -> {
            if (Files.notExists(normalizedFile)) {
                return false;
            }
            List<String> rawLines = Files.readAllLines(normalizedFile, StandardCharsets.UTF_8);
            List<String> kept = new ArrayList<>(rawLines.size());
            boolean removed = false;
            for (String line : rawLines) {
                if (!line.isBlank()) {
                    MemoryEntry existing = tryParse(line);
                    if (existing != null && existing.id().equals(id)) {
                        removed = true;
                        continue;
                    }
                }
                kept.add(line);
            }
            if (removed) {
                writeLinesAtomically(kept);
            }
            return removed;
        });
    }

    public void clear() {
        withWriteLock(() -> {
            Files.deleteIfExists(normalizedFile);
            return null;
        });
    }

    private MemoryEntry tryParse(String line) {
        try {
            return mapper.readValue(line, MemoryEntry.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isActiveDuplicate(MemoryEntry existing, MemoryEntry candidate,
                                             String normalizedCandidateContent, Instant now) {
        if (existing.supersededBy() != null && !existing.supersededBy().isBlank()) {
            return false;
        }
        if (existing.expiresAt() != null && !Instant.parse(existing.expiresAt()).isAfter(now)) {
            return false;
        }
        return existing.scope().equals(candidate.scope())
                && existing.pinned() == candidate.pinned()
                && Objects.equals(existing.expiresAt(), candidate.expiresAt())
                && Objects.equals(existing.supersededBy(), candidate.supersededBy())
                && normalizeContent(existing.content()).equals(normalizedCandidateContent);
    }

    static String normalizeContent(String content) {
        return content.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    private ReentrantLock inProcessLock() {
        return FILE_LOCKS.computeIfAbsent(normalizedFile, ignored -> new ReentrantLock());
    }

    private Path lockFile() {
        Path parent = normalizedFile.getParent();
        String lockName = "." + normalizedFile.getFileName() + ".lock";
        return parent != null ? parent.resolve(lockName) : Path.of(lockName);
    }

    private <T> T withWriteLock(IoAction<T> action) {
        ReentrantLock inProcessLock = inProcessLock();
        inProcessLock.lock();
        try {
            Path parent = normalizedFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            // 侧车锁文件不删除，避免不同进程锁住不同 inode。
            try (FileChannel lockChannel = FileChannel.open(lockFile(), StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                    java.nio.file.LinkOption.NOFOLLOW_LINKS);
                 FileLock ignored = lockChannel.lock()) {
                return action.run();
            }
        } catch (IOException e) {
            throw new UncheckedIOException("长期记忆写入失败: " + memoryFile, e);
        } finally {
            inProcessLock.unlock();
        }
    }

    private void writeLinesAtomically(List<String> lines) throws IOException {
        Path parent = normalizedFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temp = Files.createTempFile(parent, "." + normalizedFile.getFileName() + ".", ".tmp");
        try {
            StringBuilder payload = new StringBuilder();
            for (String line : lines) {
                payload.append(line).append('\n');
            }
            byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            try {
                Files.move(temp, normalizedFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, normalizedFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @FunctionalInterface
    private interface IoAction<T> {
        T run() throws IOException;
    }
}
