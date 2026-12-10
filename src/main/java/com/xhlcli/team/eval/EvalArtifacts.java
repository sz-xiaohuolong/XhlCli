package com.xhlcli.team.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.xhlcli.config.ChatConfigLoader;
import com.xhlcli.config.SecretRedactor;
import com.xhlcli.trace.TraceStore;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.UnaryOperator;

/** 评测产物的路径检查、脱敏与原子写入。 */
final class EvalArtifacts {
    private EvalArtifacts() {}

    static UnaryOperator<String> redactor(Map<String, String> environment, Path project, Path home)
            throws com.xhlcli.config.ConfigurationException {
        var values = new HashMap<>(ChatConfigLoader.readUserConfig(home.resolve(".xhlcli/config.json")).toEnvMap());
        values.putAll(ChatConfigLoader.readDotEnv(project.resolve(".env")));
        values.putAll(environment);
        var secrets = values.entrySet().stream().filter(e -> e.getKey().matches("(?i).*(API_KEY|TOKEN|PASSWORD|SECRET)$"))
                .map(Map.Entry::getValue).filter(value -> value != null && !value.isBlank()).toList();
        return text -> {
            String safe = TraceStore.redactStructured(text, value -> SecretRedactor.redact(value, null));
            for (String secret : secrets) safe = safe.replace(secret, "***");
            return safe;
        };
    }

    static Path directory(Path path) throws IOException {
        Path absolute = path.toAbsolutePath().normalize();
        rejectLinks(absolute);
        Files.createDirectories(absolute);
        rejectLinks(absolute);
        return absolute.toRealPath();
    }

    static void writeJson(Path path, Object value, UnaryOperator<String> redactor) throws IOException {
        JsonNode node = AgentEvaluationPipeline.JSON.valueToTree(value);
        write(path, AgentEvaluationPipeline.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(node) + "\n", redactor);
    }

    static void write(Path path, String value, UnaryOperator<String> redactor) throws IOException {
        Path parent = directory(path.toAbsolutePath().normalize().getParent());
        Path target = parent.resolve(path.getFileName());
        if (Files.isSymbolicLink(target) || Files.exists(target, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(target)) {
            throw new IOException("评测产物必须是普通文件");
        }
        Path temporary;
        try { temporary = Files.createTempFile(parent, ".eval-", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))); }
        catch (UnsupportedOperationException unsupported) { temporary = Files.createTempFile(parent, ".eval-", ".tmp"); }
        try {
            Files.writeString(temporary, redactor.apply(value));
            try { Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
    }

    private static void rejectLinks(Path absolute) throws IOException {
        for (Path current = absolute; current != null; current = current.getParent()) {
            // macOS 的 /var、/tmp 是系统提供的别名，JUnit 与 JDK 临时目录会使用它们。
            boolean systemAlias = (current.equals(Path.of("/var")) || current.equals(Path.of("/tmp")))
                    && Files.isSymbolicLink(current) && current.toRealPath().startsWith(Path.of("/private"));
            if (Files.isSymbolicLink(current) && !systemAlias) throw new IOException("评测输出路径不能经过符号链接");
        }
    }

    static String hash(byte[] value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException("缺少 SHA-256", impossible); }
    }
}
