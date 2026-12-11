package com.xhlcli;

import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.stmt.CatchClause;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 根据 AGENTS.md 与 docs/TECH_DESIGN.md 检查可机械验证的架构约束。 */
class RepoArchitectureLintTest {
    private static final Path ROOT = Path.of(System.getProperty("basedir", ".")).toAbsolutePath().normalize();
    private static final Set<String> RUNTIME_DEPENDENCIES = Set.of(
            "okhttp-jvm", "jackson-databind", "jline-reader", "jline-terminal-jni", "jieba-analysis",
            "sqlite-jdbc", "javaparser-core", "jsoup", "org.eclipse.jgit");
    private static final Set<String> ISOLATED_PACKAGES = Set.of(
            "model", "policy", "hitl", "plan", "tool", "parallel", "agent", "team", "context", "memory");
    private static final Set<String> QUIET_PACKAGES = Set.of(
            "model", "tool", "context", "memory", "parallel", "runtime", "agent", "team", "policy");
    private static final Set<String> CONCRETE_CLIENTS = Set.of(
            "DeepSeekClient", "OpenAiClient", "AnthropicClaudeClient", "OllamaClient");

    // 冻结既有债务：只允许这两个类与导入的组合，不按目录或类名通配放行。
    private static final Set<LegacyImport> LEGACY_IMPORTS = Set.of(
            new LegacyImport("com.xhlcli.agent.PlanExecuteAgent", "com.xhlcli.cli.PlanReviewInputParser"),
            new LegacyImport("com.xhlcli.context.HeadroomContextOptimizer", "okhttp3.*"));
    private static final Set<String> LEGACY_CONSOLE_FILES = Set.of(
            "src/main/java/com/xhlcli/agent/PlanExecuteAgent.java",
            "src/main/java/com/xhlcli/team/SubAgent.java",
            "src/main/java/com/xhlcli/team/TeamOrchestrator.java",
            "src/main/java/com/xhlcli/policy/AuditLog.java");
    // 仅冻结六个文件中现有的方法或构造器；同文件新增方法仍受检查。
    private static final Map<String, Set<String>> LEGACY_EMPTY_IO_CATCHES = Map.of(
            "src/main/java/com/xhlcli/llm/OllamaClient.java", Set.of("requireSuccessful(Response)"),
            "src/main/java/com/xhlcli/skill/SkillRegistry.java",
                    Set.of("scanDirectory(Path, PromptSource, Map)"),
            "src/main/java/com/xhlcli/mcp/transport/StdioMcpTransport.java", Set.of("readStdout()", "readStderr()"),
            "src/main/java/com/xhlcli/cli/terminal/TerminalCompleter.java",
                    Set.of("completeProjectPath(String, List)"),
            "src/main/java/com/xhlcli/browser/SensitivePagePolicy.java", Set.of("loadPatterns(Path)"),
            "src/main/java/com/xhlcli/policy/PathGuard.java", Set.of("PathGuard(Path)", "PathGuard(String)"),
            "src/main/java/com/xhlcli/team/eval/EvalWorkspaceTools.java", Set.of("requestApproval(ApprovalRequest)"));
    private static final Set<String> REDACTOR_FILES = Set.of(
            "src/main/java/com/xhlcli/config/SecretRedactor.java",
            "src/main/java/com/xhlcli/config/StreamingSecretRedactor.java");
    private static final Map<String, Pattern> SECRET_PATTERNS = Map.of(
            "AWS 访问密钥", Pattern.compile("AKIA[0-9A-Z]{16}"),
            "GitHub 令牌", Pattern.compile("ghp_[A-Za-z0-9]{30,}"),
            "私钥", Pattern.compile("-----BEGIN (RSA|EC|OPENSSH) PRIVATE KEY-----"));
    private static List<JavaSource> sources;

    @BeforeAll
    static void parseProductionSources() throws IOException {
        assertTrue(Files.isRegularFile(ROOT.resolve("pom.xml")), "必须从项目根目录运行测试");
        ParserConfiguration previous = StaticJavaParser.getParserConfiguration();
        StaticJavaParser.setConfiguration(new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));
        try {
            sources = new ArrayList<>();
            for (Path path : filesUnder("src/main/java")) {
                if (path.toString().endsWith(".java")) {
                    // 解析失败直接使测试失败，禁止跳过无法解析的文件。
                    sources.add(new JavaSource(relative(path), StaticJavaParser.parse(path)));
                }
            }
            assertFalse(sources.isEmpty(), "生产 Java 源码扫描结果不能为空");
        } finally {
            StaticJavaParser.setConfiguration(previous);
        }
    }

    @Test
    void pomKeepsJava21EntrypointsAndDependencyAllowlist() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        Document pom = factory.newDocumentBuilder().parse(ROOT.resolve("pom.xml").toFile());

        assertEquals(List.of("21"), xmlValues(pom, "/project/properties/maven.compiler.release"),
                "Java 编译版本必须保持为 21");
        String plugins = "/project/build/plugins/plugin";
        assertEquals(List.of("com.xhlcli.cli.Main"), xmlValues(pom,
                plugins + "[artifactId='maven-jar-plugin']/configuration/archive/manifest/mainClass"),
                "普通 JAR 必须使用统一入口");
        assertEquals(List.of("com.xhlcli.cli.Main"), xmlValues(pom,
                plugins + "[artifactId='maven-shade-plugin']/executions/execution/configuration/transformers/"
                        + "transformer[@implementation='org.apache.maven.plugins.shade.resource.ManifestResourceTransformer']/mainClass"),
                "Fat JAR 必须使用统一入口");
        List<String> dependencies = xmlValues(pom,
                "/project/dependencies/dependency[not(normalize-space(scope)='test')]/artifactId");
        assertEquals(RUNTIME_DEPENDENCIES, new HashSet<>(dependencies), "非测试直接依赖必须严格匹配白名单");
        assertEquals(RUNTIME_DEPENDENCIES.size(), dependencies.size(), "非测试直接依赖不能重复声明");
    }

    @Test
    void ciRunsRequiredVerificationCommands() throws IOException {
        List<String> lines = Files.readAllLines(ROOT.resolve(".github/workflows/ci.yml"));
        Set<String> commands = new HashSet<>();
        // 只读取 run 字段及其缩进块，注释、步骤名称等位置出现命令不能算执行。
        Pattern run = Pattern.compile("^(\\s*)(?:-\\s+)?run:\\s*(.*)$");
        for (int i = 0; i < lines.size(); i++) {
            var match = run.matcher(lines.get(i));
            if (!match.matches()) {
                continue;
            }
            String value = match.group(2).strip();
            if (value.matches("[|>][+-]?(?:\\s+#.*)?")) {
                int indentation = match.group(1).length();
                while (i + 1 < lines.size()) {
                    String next = lines.get(i + 1);
                    if (!next.isBlank() && next.length() - next.stripLeading().length() <= indentation) {
                        break;
                    }
                    commands.add(next.strip());
                    i++;
                }
            } else {
                commands.add(unquote(value));
            }
        }
        for (String command : List.of("./mvnw --batch-mode verify", "npm test", "npm run build")) {
            assertTrue(commands.contains(command), "CI 缺少执行命令：" + command);
        }
    }

    @Test
    void gitignoreKeepsBuildOutputsSecretsAndLocalStateIgnored() throws IOException {
        List<String> rules = Files.readAllLines(ROOT.resolve(".gitignore")).stream()
                .map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .map(line -> line.startsWith("/") ? line.substring(1) : line).toList();
        for (String rule : List.of("target/", ".env", ".xhlcli/", ".evidence/", "desktop/dist/", "desktop/release/")) {
            assertTrue(rules.contains(rule), ".gitignore 缺少规则：" + rule);
            assertFalse(rules.contains("!" + rule) || rules.contains("!/" + rule),
                    ".gitignore 不能取消忽略：" + rule);
        }
    }

    @Test
    void sourceTreeDoesNotUsePreviewTaskScope() throws IOException {
        // 拆开名称，避免测试自身成为源码全量文本检查的命中项。
        String forbidden = "Structured" + "TaskScope";
        List<String> violations = new ArrayList<>();
        for (Path path : filesUnder("src")) {
            if (asciiContent(path).contains(forbidden)) {
                violations.add(relative(path));
            }
        }
        assertNoViolations("src/ 中禁止出现预览任务作用域 API", violations);
    }

    @Test
    void domainImportsRespectLayerIsolationWithFrozenLegacyExceptions() {
        List<String> violations = new ArrayList<>();
        for (JavaSource source : sources) {
            if (!inPackages(source, ISOLATED_PACKAGES)) {
                continue;
            }
            for (ImportDeclaration imported : source.unit().getImports()) {
                String name = imported.getNameAsString();
                boolean forbidden = Stream.of("org.jline", "okhttp3", "org.sqlite", "com.xhlcli.cli", "com.xhlcli.desktop")
                        .anyMatch(prefix -> inNamespace(name, prefix))
                        || CONCRETE_CLIENTS.stream().anyMatch(client -> inNamespace(name, "com.xhlcli.llm." + client));
                String exactImport = (imported.isStatic() ? "static " : "") + name + (imported.isAsterisk() ? ".*" : "");
                if (forbidden && !LEGACY_IMPORTS.contains(new LegacyImport(source.className(), exactImport))) {
                    violations.add(location(source, imported) + " 禁止导入 " + exactImport);
                }
            }
        }
        assertNoViolations("领域层新增了基础设施或入口层依赖", violations);
    }

    @Test
    void corePackagesDoNotWriteToGlobalConsoleStreams() {
        List<String> violations = new ArrayList<>();
        for (JavaSource source : sources) {
            if (!inPackages(source, QUIET_PACKAGES) || LEGACY_CONSOLE_FILES.contains(source.path())) {
                continue;
            }
            for (FieldAccessExpr access : source.unit().findAll(FieldAccessExpr.class)) {
                String scope = access.getScope().toString();
                if ((scope.equals("System") || scope.equals("java.lang.System")) && isConsoleStream(access.getNameAsString())) {
                    violations.add(location(source, access) + " 禁止使用全局控制台流");
                }
            }
            for (ImportDeclaration imported : source.unit().getImports()) {
                if (!imported.isStatic()) {
                    continue;
                }
                String name = imported.getNameAsString();
                if (name.equals("java.lang.System.out") || name.equals("java.lang.System.err")) {
                    violations.add(location(source, imported) + " 禁止静态导入全局控制台流");
                } else if (imported.isAsterisk() && name.equals("java.lang.System")) {
                    for (NameExpr reference : source.unit().findAll(NameExpr.class)) {
                        if (isConsoleStream(reference.getNameAsString())) {
                            violations.add(location(source, reference) + " 禁止通过静态通配导入使用控制台流");
                        }
                    }
                }
            }
        }
        assertNoViolations("核心包新增了直接控制台输出", violations);
    }

    @Test
    void ioExceptionsAreNotSilentlySwallowedOutsideFrozenLegacyMethods() {
        List<String> violations = new ArrayList<>();
        for (JavaSource source : sources) {
            for (CatchClause caught : source.unit().findAll(CatchClause.class)) {
                boolean catchesIo = caught.getParameter().getType().findAll(ClassOrInterfaceType.class).stream()
                        .map(ClassOrInterfaceType::getNameWithScope)
                        .anyMatch(name -> name.equals("IOException") || name.equals("java.io.IOException"));
                boolean empty = caught.getBody().getStatements().stream().allMatch(statement -> statement.isEmptyStmt());
                if (catchesIo && empty) {
                    String signature = caught.findAncestor(CallableDeclaration.class)
                            .map(callable -> callable.getSignature().asString()).orElse("<初始化块>");
                    if (!LEGACY_EMPTY_IO_CATCHES.getOrDefault(source.path(), Set.of()).contains(signature)) {
                        violations.add(location(source, caught) + " 空 IOException 捕获：" + signature);
                    }
                }
            }
        }
        assertNoViolations("新增了静默吞掉 IOException 的代码", violations);
    }

    @Test
    void productionAndScriptFilesDoNotContainUnredactedSecrets() throws IOException {
        List<String> violations = new ArrayList<>();
        for (String directory : List.of("src/main", "src/test", "desktop/src", "desktop/electron", "scripts")) {
            for (Path path : filesUnder(directory)) {
                String relative = relative(path);
                if (isTestFile(relative) || REDACTOR_FILES.contains(relative)) {
                    continue;
                }
                String content = asciiContent(path);
                for (var pattern : SECRET_PATTERNS.entrySet()) {
                    var matcher = pattern.getValue().matcher(content);
                    while (matcher.find()) {
                        long line = content.substring(0, matcher.start()).chars().filter(c -> c == '\n').count() + 1;
                        // 只报告文件、行号和类型，失败消息不得再次泄露命中的凭据。
                        violations.add(relative + ":" + line + " 包含未脱敏的" + pattern.getKey());
                    }
                }
            }
        }
        assertNoViolations("源码中出现疑似真实凭据", violations);
    }

    @Test
    void readmeLocalLinksAndImagesResolve() throws IOException {
        String readme = Files.readString(ROOT.resolve("README.md"), StandardCharsets.UTF_8);
        List<String> broken = new ArrayList<>();
        Pattern linkPattern = Pattern.compile("(?:\\[[^\\]]*\\]\\(([^)]+)\\)|\\b(?:src|href)=[\"']([^\"']+)[\"'])");
        var matcher = linkPattern.matcher(readme);
        while (matcher.find()) {
            String target = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            if (target == null || target.isBlank() || target.startsWith("#")
                    || target.startsWith("http://") || target.startsWith("https://") || target.startsWith("mailto:")) {
                continue;
            }
            String clean = target.split("#", 2)[0].split("\\?", 2)[0].strip();
            if (!clean.isEmpty() && !Files.exists(ROOT.resolve(clean).normalize())) {
                broken.add(target);
            }
        }
        assertNoViolations("README.md 存在失效的本地文件或图片链接", broken);
    }

    private static List<String> xmlValues(Document document, String expression) throws Exception {
        NodeList nodes = (NodeList) XPathFactory.newInstance().newXPath()
                .evaluate(expression, document, XPathConstants.NODESET);
        List<String> values = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            values.add(nodes.item(i).getTextContent().strip());
        }
        return values;
    }

    private static List<Path> filesUnder(String directory) throws IOException {
        Path root = ROOT.resolve(directory);
        assertTrue(Files.isDirectory(root), "扫描目录不存在：" + directory);
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(Files::isRegularFile).sorted().toList();
        }
    }

    private static String relative(Path path) {
        return ROOT.relativize(path).toString().replace('\\', '/');
    }

    private static String asciiContent(Path path) throws IOException {
        // 规则只含 ASCII；保留所有字节以覆盖资源文件，不因非 UTF-8 文件跳过检查。
        return Files.readString(path, StandardCharsets.ISO_8859_1);
    }

    private static boolean inPackages(JavaSource source, Set<String> packages) {
        String name = source.unit().getPackageDeclaration().map(declaration -> declaration.getNameAsString()).orElse("");
        return !inNamespace(name, "com.xhlcli.team.eval")
                && packages.stream().anyMatch(part -> inNamespace(name, "com.xhlcli." + part));
    }

    private static boolean inNamespace(String name, String namespace) {
        return name.equals(namespace) || name.startsWith(namespace + ".");
    }

    private static boolean isConsoleStream(String name) {
        return name.equals("out") || name.equals("err");
    }

    private static boolean isTestFile(String path) {
        String filename = path.substring(path.lastIndexOf('/') + 1);
        return path.startsWith("src/test/") || path.contains("/__tests__/")
                || filename.endsWith("Test.java") || filename.matches(".*\\.(test|spec)\\.[cm]?[jt]sx?")
                || (filename.endsWith(".py") && (filename.startsWith("test_") || filename.endsWith("_test.py")));
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("'") && value.endsWith("'")))) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    private static String location(JavaSource source, Node node) {
        return source.path() + ":" + node.getBegin().map(position -> position.line).orElse(1);
    }

    private static void assertNoViolations(String message, List<String> violations) {
        assertTrue(violations.isEmpty(), () -> message + "\n" + String.join("\n", violations));
    }

    private record LegacyImport(String sourceClass, String importedName) {}

    private record JavaSource(String path, CompilationUnit unit) {
        String className() {
            String filename = path.substring(path.lastIndexOf('/') + 1, path.length() - ".java".length());
            return unit.getPackageDeclaration().map(declaration -> declaration.getNameAsString() + ".").orElse("") + filename;
        }
    }
}
