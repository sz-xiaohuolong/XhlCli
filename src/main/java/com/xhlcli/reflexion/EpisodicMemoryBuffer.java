package com.xhlcli.reflexion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.trace.TraceStore;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/** 锁文件独立于原子替换的数据文件，保证多个实例与多个进程互斥。 */
public final class EpisodicMemoryBuffer {
    private static final Logger LOG = Logger.getLogger(EpisodicMemoryBuffer.class.getName());
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Map<Path, Object> LOCKS = new ConcurrentHashMap<>();
    private final Path checkAnchor, directory, file, lockFile;
    private final String workspace;
    private final int maxEpisodes;

    public EpisodicMemoryBuffer(Path project, ReflexionSettings settings) {
        Path root = project.toAbsolutePath().normalize();
        workspace = TraceStore.workspaceKey(root.toString());
        if (settings.storageOverride() == null) {
            checkAnchor = root;
            directory = root.resolve(".xhlcli/reflexion").normalize();
        } else {
            directory = settings.storageOverride().toAbsolutePath().normalize();
            checkAnchor = directory.getParent();
        }
        file = directory.resolve("episodes.jsonl"); lockFile = directory.resolve("episodes.lock");
        maxEpisodes = settings.maxEpisodes();
    }
    public Path storageFile() { return file; }
    public List<ReflexionEpisode> listEpisodes(int limit) throws IOException {
        return locked(entries -> entries.stream().filter(this::belongs)
                .sorted(Comparator.comparing((ReflexionEpisode e) -> Instant.parse(e.updatedAt())).reversed())
                .limit(Math.max(0, limit)).toList(), false);
    }
    public Optional<ReflexionEpisode> findEpisode(String id) throws IOException {
        return listEpisodes(maxEpisodes).stream().filter(e -> e.id().equals(id)).findFirst();
    }
    public ReflexionEpisode appendOrMerge(ReflexionEpisode episode) throws IOException {
        if (!belongs(episode)) throw new IllegalArgumentException("教训不属于当前工作区");
        // 即使调用方来自磁盘或手工构造，也在写入边界重新执行全部字段脱敏并统一工作区规范路径。
        ReflexionEpisode normalized = new ReflexionEpisode(episode.id(), workspace, episode.runId(), episode.createdAt(),
                episode.updatedAt(), episode.outcome(), episode.score(), episode.symptom(), episode.rootCause(),
                episode.lesson(), episode.tags(), episode.confidence(), episode.hitCount());
        ReflexionEpisode safe = MAPPER.readValue(MAPPER.writeValueAsString(normalized), ReflexionEpisode.class);
        return locked(entries -> {
            ReflexionEpisode merged = safe;
            for (var old : List.copyOf(entries)) {
                if (belongs(old) && (normalize(old.lesson()).equals(normalize(safe.lesson()))
                        || ReflexionText.similarity(old.symptom() + " " + old.rootCause(), safe.symptom() + " " + safe.rootCause()) >= .75)) {
                    var latest = Instant.parse(safe.updatedAt()).isBefore(Instant.parse(old.updatedAt())) ? old : safe;
                    merged = new ReflexionEpisode(old.id(), workspace, latest.runId(), old.createdAt(), latest.updatedAt(),
                            latest.outcome(), latest.score(), latest.symptom(), latest.rootCause(), latest.lesson(), latest.tags(),
                            latest.confidence(), (int) Math.min(Integer.MAX_VALUE, (long) old.hitCount() + safe.hitCount()));
                    entries.remove(old); break;
                }
            }
            entries.add(merged);
            var own = entries.stream().filter(this::belongs).sorted(Comparator.comparing(e -> Instant.parse(e.updatedAt()))).toList();
            for (int i = 0; i < own.size() - maxEpisodes; i++) entries.remove(own.get(i));
            return merged;
        }, true);
    }
    public boolean deleteEpisode(String id) throws IOException {
        return locked(entries -> entries.removeIf(e -> belongs(e) && e.id().equals(id)), true);
    }
    public void clearEpisodes() throws IOException { locked(entries -> entries.removeIf(this::belongs), true); }
    private boolean belongs(ReflexionEpisode e) { return workspace.equals(TraceStore.workspaceKey(e.workspace())); }
    private static String normalize(String text) { return text.toLowerCase(Locale.ROOT).replaceAll("\\s+", ""); }
    @FunctionalInterface private interface Operation<T> { T apply(List<ReflexionEpisode> entries) throws IOException; }
    private <T> T locked(Operation<T> action, boolean write) throws IOException {
        synchronized (LOCKS.computeIfAbsent(file, ignored -> new Object())) {
            validatePaths();
            Files.createDirectories(directory);
            validatePaths();
            try (var channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                 var lock = channel.lock()) {
                privateMode(lockFile); validatePaths();
                var entries = new ArrayList<ReflexionEpisode>();
                if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                    privateMode(file);
                    try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                            Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS), java.nio.charset.StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (line.isBlank()) continue;
                            try { entries.add(MAPPER.readValue(line, ReflexionEpisode.class)); }
                            catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException malformed) {
                                LOG.warning("跳过损坏的情景记忆行");
                            }
                        }
                    }
                }
                T result = action.apply(entries);
                if (write) replace(entries);
                return result;
            }
        }
    }
    private void replace(List<ReflexionEpisode> entries) throws IOException {
        Path temporary;
        try { temporary = Files.createTempFile(directory, "episodes-", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))); }
        catch (UnsupportedOperationException unsupported) { temporary = Files.createTempFile(directory, "episodes-", ".tmp"); }
        try {
            privateMode(temporary);
            try (var writer = Files.newBufferedWriter(temporary, java.nio.charset.StandardCharsets.UTF_8, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                for (var episode : entries) { writer.write(MAPPER.writeValueAsString(episode)); writer.newLine(); }
            }
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) { channel.force(true); }
            validatePaths();
            try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
    }
    private void validatePaths() throws IOException {
        // 只检查存储锚点之下的相对目录段与数据/锁文件，避免误拒 macOS /var -> /private/var 等系统根软链。
        for (Path current = directory; current != null && !current.equals(checkAnchor); current = current.getParent()) {
            rejectLink(current);
        }
        rejectLink(file); rejectLink(lockFile);
        for (Path target : List.of(file, lockFile)) {
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("反思数据与锁必须是普通文件");
        }
    }
    private static void rejectLink(Path path) throws IOException {
        if (Files.isSymbolicLink(path)) throw new IOException("反思存储路径不允许符号链接");
    }
    private static void privateMode(Path path) throws IOException {
        try { Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------")); }
        catch (UnsupportedOperationException unsupported) { /* 非 POSIX 平台依赖宿主文件权限。 */ }
    }
}
