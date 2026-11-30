package com.xhlcli.team.eval;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.team.eval.EvalTask.Category;
import com.xhlcli.team.eval.EvalTask.VerificationResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class MinimalEvalSuite {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);

    private static final List<EvalTask> TASKS = List.of(
            files("T1_SIMPLE_FIX", "修正本地配置", Category.SIMPLE, """
                    修复 config/app.properties 中写错的端口，将 server.port 从 8081 改成 8080。
                    只改这个值，保留其他内容、行序和末尾换行。
                    """, Map.of("config/app.properties", "server.port=8081\nserver.host=localhost\n"),
                    Map.of("config/app.properties", "server.port=8080\nserver.host=localhost\n"), Map.of()),
            files("T2_MULTI_FILE_SPEC", "生成规格与运行配置", Category.SERIAL_DEPS, """
                    先读取 requirements.txt，根据其中的 service、retries、timeoutMs 创建 spec/service.json。
                    这个 JSON 必须恰好包含 service（字符串）、retries（整数）、timeoutMs（整数）三个字段。
                    再从 spec/service.json 生成 runtime/service.env，三行依次为 SERVICE=<service>、
                    RETRIES=<retries>、TIMEOUT_MS=<timeoutMs>。每行使用 LF，含末尾换行。保留 requirements.txt。
                    """, Map.of("requirements.txt", "service=ledger\nretries=3\ntimeoutMs=250\n"),
                    Map.of("runtime/service.env", "SERVICE=ledger\nRETRIES=3\nTIMEOUT_MS=250\n"),
                    Map.of("spec/service.json", "{\"service\":\"ledger\",\"retries\":3,\"timeoutMs\":250}")),
            files("T3_PARALLEL_AUDIT", "审计两份独立日志", Category.PARALLEL_BRANCHES, """
                    独立审计 logs/east.log 与 logs/west.log。每行由等级和事件名组成，以一个空格分隔。
                    分别写入 audit/east.txt、audit/west.txt，只保留对应日志里等级恰为 FAIL 的事件名。
                    遵循原始顺序，每行一个事件名，使用 LF，含末尾换行。保留原日志。
                    """, Map.of("logs/east.log", "OK boot\nFAIL cache\nFAIL queue\n",
                            "logs/west.log", "FAIL disk\nWARN rotate\nFAIL sync\n"),
                    Map.of("audit/east.txt", "cache\nqueue\n", "audit/west.txt", "disk\nsync\n"), Map.of()),
            files("T4_PARALLEL_REFACTOR", "整理两份独立配置", Category.PARALLEL_BRANCHES, """
                    分别修改 services/catalog.properties 与 services/billing.properties，
                    将两份文件的键 timeout_seconds 重命名为 timeout_ms，并把对应整数值乘以 1000。
                    保留每个文件其他键和值、行序及末尾 LF。
                    """, Map.of("services/catalog.properties", "service=catalog\ntimeout_seconds=2\n",
                            "services/billing.properties", "service=billing\ntimeout_seconds=5\n"),
                    Map.of("services/catalog.properties", "service=catalog\ntimeout_ms=2000\n",
                            "services/billing.properties", "service=billing\ntimeout_ms=5000\n"), Map.of()),
            new EvalTask("T5_CODE_AND_TEST", "修复 Java 方法并补齐测试", Category.SERIAL_DEPS, """
                    先修复 Clamp.java 的 limit(int value)，将任意 int 限制在闭区间 [0, 100]。
                    仅替换 return 后的表达式，保留其余模板。表达式可使用 value、整数字面量、
                    Math.min、Math.max 或三元表达式。再补齐 ClampTest.java，只把三处 ? 替换为对应的
                    期望整数，保留其余模板。使用工具 execute_command 执行以下完整命令：
                    %s
                    """.formatted(EvalJavaCheck.COMMAND), EvalJavaCheck::setup, EvalJavaCheck::verify),
            files("T6_DIAMOND_SYNTHESIS", "合并两路独立统计", Category.PARALLEL_BRANCHES, """
                    先读取 inputs/team.txt 确认共用的团队名称。每个输入数字独占一行。
                    独立计算 inputs/red.txt、inputs/blue.txt 中的整数和，分别写入 totals/red.txt 和
                    totals/blue.txt，只写十进制整数及末尾 LF。两路完成后读取它们及团队名称，生成
                    summary.json，恰好包含 team（字符串）、red（整数）、blue（整数）、total（两数和）。
                    保留 inputs 下的三个文件。
                    """, Map.of("inputs/team.txt", "atlas\n", "inputs/red.txt", "2\n7\n",
                            "inputs/blue.txt", "3\n8\n13\n"),
                    Map.of("totals/red.txt", "9\n", "totals/blue.txt", "24\n"),
                    Map.of("summary.json", "{\"team\":\"atlas\",\"red\":9,\"blue\":24,\"total\":33}"))
    );

    private MinimalEvalSuite() {}

    public static List<EvalTask> tasks() {
        return TASKS;
    }

    private static EvalTask files(String id, String title, Category category, String prompt,
                                  Map<String, String> inputs, Map<String, String> texts, Map<String, String> jsonFiles) {
        return new EvalTask(id, title, category, prompt, workspace -> {
            for (var input : inputs.entrySet()) {
                Path path = workspace.resolve(input.getKey());
                Files.createDirectories(path.getParent());
                Files.writeString(path, input.getValue());
            }
        }, workspace -> {
            for (var input : inputs.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
                if (!texts.containsKey(input.getKey()) && !input.getValue().equals(read(workspace, input.getKey()))) {
                    return new VerificationResult(false, "输入文件缺失或被改动：" + input.getKey());
                }
            }
            for (var expected : texts.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
                if (!expected.getValue().equals(read(workspace, expected.getKey()))) {
                    return new VerificationResult(false, "文本缺失或内容不符：" + expected.getKey());
                }
            }
            for (var expected : jsonFiles.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
                String actual = read(workspace, expected.getKey());
                try {
                    if (actual != null && JSON.readTree(expected.getValue()).equals(JSON.readTree(actual))) continue;
                } catch (JsonProcessingException invalid) {
                    // 不记录模型生成的内容或解析异常原文。
                }
                return new VerificationResult(false, "JSON 缺失或字段不符：" + expected.getKey());
            }
            try (var paths = Files.walk(workspace)) {
                if (paths.filter(path -> !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                        .map(workspace::relativize).map(Path::toString)
                        .anyMatch(path -> !inputs.containsKey(path) && !texts.containsKey(path) && !jsonFiles.containsKey(path))) {
                    return new VerificationResult(false, "工作区含额外文件");
                }
            }
            return new VerificationResult(true, "文件及内容校验通过");
        });
    }

    static String read(Path workspace, String name) throws IOException {
        Path path = workspace.resolve(name);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !path.toRealPath().startsWith(workspace.toRealPath())
                || Files.size(path) > 16_384) {
            return null;
        }
        return Files.readString(path);
    }
}
