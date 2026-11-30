package com.xhlcli.team.eval;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.xhlcli.llm.CancellationToken;
import com.xhlcli.model.ToolOutput;
import com.xhlcli.team.eval.EvalTask.VerificationResult;
import com.xhlcli.tool.local.ExecuteCommandTool;
import com.xhlcli.tool.local.WorkspacePathResolver;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

final class EvalJavaCheck {
    static final String COMMAND = "javac -proc:none Clamp.java ClampTest.java && java -cp . ClampTest";
    private static final String CLAMP = """
            public class Clamp {
                public static int limit(int value) {
                    return %s;
                }
            }
            """;
    private static final String TEST = """
            public class ClampTest {
                public static void main(String[] args) {
                    if (Clamp.limit(-5) != %s || Clamp.limit(42) != %s || Clamp.limit(107) != %s) {
                        throw new AssertionError("Clamp.limit");
                    }
                }
            }
            """;
    private static final String HIDDEN_TEST = """
            public class Check {
                public static void main(String[] args) {
                    check(Integer.MIN_VALUE);
                    check(Integer.MAX_VALUE);
                    for (int value = -1000; value <= 1000; value++) check(value);
                }

                private static void check(int value) {
                    if (Clamp.limit(value) != Math.min(100, Math.max(0, value))) {
                        throw new AssertionError("Clamp.limit");
                    }
                }
            }
            """;
    private static final Pattern SOURCE_SHAPE = Pattern.compile(
            Pattern.quote(CLAMP.substring(0, CLAMP.indexOf("%s")))
                    + "((?:Math\\.(?:min|max)|value|[0-9 ()?:,<>!=+&|\\-]){1,240})"
                    + Pattern.quote(CLAMP.substring(CLAMP.indexOf("%s") + 2)));
    private static final String CORRECT_TEST = TEST.formatted("0", "42", "100");
    private static final boolean CAN_INSPECT_PROCESSES = canInspectProcesses();

    private EvalJavaCheck() {}

    static void setup(Path workspace) throws IOException {
        Files.writeString(workspace.resolve("Clamp.java"), CLAMP.formatted("value"));
        Files.writeString(workspace.resolve("ClampTest.java"), TEST.formatted("?", "?", "?"));
    }

    static String fixedSource() {
        return CLAMP.formatted("Math.min(100, Math.max(0, value))");
    }

    static String fixedTest() {
        return CORRECT_TEST;
    }

    private record Sources(String implementation, String test) {
        static Sources read(Path workspace) throws IOException {
            String implementation = MinimalEvalSuite.read(workspace, "Clamp.java");
            String test = MinimalEvalSuite.read(workspace, "ClampTest.java");
            return new Sources(implementation, test);
        }

        boolean safeToRun() {
            return implementation != null && SOURCE_SHAPE.matcher(implementation).matches() && CORRECT_TEST.equals(test);
        }

        void copyTo(Path scratch) throws IOException {
            Files.writeString(scratch.resolve("Clamp.java"), implementation);
            Files.writeString(scratch.resolve("ClampTest.java"), test);
        }
    }

    static VerificationResult verify(Path workspace) throws IOException, InterruptedException {
        Sources sources = Sources.read(workspace);
        if (!sources.safeToRun()) return new VerificationResult(false, "Java 源码或测试缺失，或不符合题目模板");
        try (var paths = Files.walk(workspace)) {
            if (paths.skip(1).anyMatch(path ->
                    !Set.of("Clamp.java", "ClampTest.java").contains(workspace.relativize(path).toString()))) {
                return new VerificationResult(false, "工作区含额外文件");
            }
        }

        Path scratch = Files.createTempDirectory("team-eval-java-");
        try {
            sources.copyTo(scratch);
            Files.writeString(scratch.resolve("Check.java"), HIDDEN_TEST);
            if (!run(scratch, "javac", "-proc:none", "Clamp.java", "ClampTest.java", "Check.java")) {
                return new VerificationResult(false, "Java 编译失败或超时");
            }
            if (!run(scratch, "java", "-cp", ".", "ClampTest") || !run(scratch, "java", "-cp", ".", "Check")) {
                return new VerificationResult(false, "Java 测试失败或超时");
            }
            return new VerificationResult(true, "Java 编译、交付测试及独立测试通过");
        } finally {
            deleteTree(scratch);
        }
    }

    static ToolOutput executeInScratch(Path workspace, int timeoutSec, CancellationToken token) throws Exception {
        Sources sources = Sources.read(workspace);
        if (!sources.safeToRun()) {
            return new ToolOutput("请先按题目模板修复并补齐两个 Java 文件。",
                    JsonNodeFactory.instance.objectNode(), "");
        }
        Path scratch = Files.createTempDirectory("team-eval-command-");
        try {
            sources.copyTo(scratch);
            int timeout = Math.clamp(timeoutSec, 1, 15);
            if (!CAN_INSPECT_PROCESSES) {
                // 部分宿主禁止枚举进程。直接启动两个固定程序，取消时结束各自的进程。
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout);
                boolean passed = runUntil(scratch, token, deadline, "javac", "-proc:none", "Clamp.java", "ClampTest.java")
                        && runUntil(scratch, token, deadline, "java", "-cp", ".", "ClampTest");
                return new ToolOutput(passed ? "命令执行完成 (exit code: 0)" : "Java 编译或测试失败、取消或超时",
                        JsonNodeFactory.instance.objectNode(), "");
            }
            var tool = new ExecuteCommandTool(new WorkspacePathResolver(scratch));
            var args = JsonNodeFactory.instance.objectNode()
                    .put("command", "/usr/bin/env -i " + shellQuote(javaExecutable("javac"))
                            + " -proc:none Clamp.java ClampTest.java && /usr/bin/env -i "
                            + shellQuote(javaExecutable("java")) + " -cp . ClampTest")
                    .put("timeout_seconds", timeout);
            return tool.execute(args, token);
        } finally {
            deleteTree(scratch);
        }
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }

    private static boolean run(Path workspace, String... command) throws IOException, InterruptedException {
        return runUntil(workspace, new CancellationToken(), System.nanoTime() + TimeUnit.SECONDS.toNanos(10), command);
    }

    private static boolean runUntil(Path workspace, CancellationToken token, long deadline, String... command)
            throws IOException, InterruptedException {
        if (token.isCancelled() || System.nanoTime() >= deadline) return false;
        command[0] = javaExecutable(command[0]);
        ProcessBuilder builder = new ProcessBuilder(command).directory(workspace.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().clear();
        Process process = builder.start();
        try (var registration = token.onCancel(process::destroyForcibly)) {
            return process.waitFor(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)
                    && process.exitValue() == 0 && !token.isCancelled();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private static boolean canInspectProcesses() {
        try (var descendants = ProcessHandle.current().descendants()) {
            descendants.count();
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static String javaExecutable(String executable) {
        return Path.of(System.getProperty("java.home"), "bin", executable).toString();
    }

    static void deleteTree(Path workspace) throws IOException {
        try (var paths = Files.walk(workspace)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
}
