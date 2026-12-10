package com.xhlcli.team.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xhlcli.config.ChatConfig;
import com.xhlcli.config.ChatConfigLoader;
import com.xhlcli.config.ConfigKey;
import com.xhlcli.config.ConfigSource;
import com.xhlcli.llm.DeepSeekClient;
import com.xhlcli.llm.DiagnosticSink;
import com.xhlcli.llm.LlmClient;
import com.xhlcli.llm.LlmProviderRegistry;
import com.xhlcli.llm.ModelDescriptor;
import com.xhlcli.llm.OpenAiClient;
import com.xhlcli.llm.ReasoningOptions;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.RequestBody;
import okio.Buffer;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class RealEvalClient {
    private static final Set<String> PROVIDERS = Set.of("deepseek", "openai", "anthropic", "ollama");
    private static final ObjectMapper JSON = new ObjectMapper();

    private RealEvalClient() {}

    static LlmClient load(Map<String, String> environment, Path project, Path home, String reasoning) throws Exception {
        return load(environment, project, home, reasoning, DiagnosticSink.NO_OP);
    }

    static LlmClient load(Map<String, String> environment, Path project, Path home, String reasoning, DiagnosticSink diagnostics) throws Exception {
        ChatConfig config = ChatConfigLoader.load(new String[0], environment, project, home);
        var user = ChatConfigLoader.readUserConfig(home.resolve(".xhlcli/config.json"));
        var env = new HashMap<>(user.toEnvMap());
        env.putAll(ChatConfigLoader.readDotEnv(project.resolve(".env")));
        env.putAll(environment);

        String provider = "deepseek";
        String model = config.model();
        String[] qualified = model.split(":", 2);
        var registry = new LlmProviderRegistry(env);
        if (qualified.length == 2 && PROVIDERS.contains(qualified[0])) {
            provider = qualified[0];
            model = qualified[1];
        } else if (!config.hasApiKey() && config.source(ConfigKey.MODEL) == ConfigSource.DEFAULT) {
            if (configured(env, "OPENAI_API_KEY")) provider = "openai";
            else if (configured(env, "ANTHROPIC_API_KEY") || configured(env, "CLAUDE_API_KEY")) provider = "anthropic";
            else if (configured(env, "OLLAMA_BASE_URL") || user.providers() != null && user.providers().containsKey("ollama")) {
                provider = "ollama";
            }
            if (!"deepseek".equals(provider)) {
                var settings = user.providers() == null ? null : user.providers().get(provider);
                model = settings != null && settings.model() != null && !settings.model().isBlank()
                        ? settings.model().strip() : registry.findModel(provider).orElseThrow().modelName();
            }
        }
        if (model.isBlank() || env.entrySet().stream().anyMatch(entry ->
                entry.getKey().endsWith("_API_KEY") && entry.getValue() != null && !entry.getValue().isBlank()
                        && config.model().contains(entry.getValue().trim()))) {
            throw new IllegalArgumentException("模型配置无效");
        }

        if ("deepseek".equals(provider)) {
            return compatible(DeepSeekClient.class, withModel(config, config.apiKey(), config.baseUrl(), model),
                    provider, reasoning, diagnostics);
        }
        if ("openai".equals(provider)) {
            String baseUrl = configured(env, "OPENAI_BASE_URL") ? env.get("OPENAI_BASE_URL") : "https://api.openai.com/v1";
            return compatible(OpenAiClient.class, withModel(config, env.get("OPENAI_API_KEY"), URI.create(baseUrl), model),
                    provider, reasoning, diagnostics);
        }
        ModelDescriptor base = registry.findModel(provider).orElseThrow();
        var descriptor = new ModelDescriptor(provider + ":" + model, provider, model, model,
                base.capabilities(), base.configured(), List.of());
        return registry.createClient(descriptor, diagnostics);
    }

    private static boolean configured(Map<String, String> env, String name) {
        return !env.getOrDefault(name, "").isBlank();
    }

    private static ChatConfig withModel(ChatConfig config, String key, URI baseUrl, String model) {
        if (key == null || key.isBlank()) throw new IllegalArgumentException("所选服务缺少 API Key");
        if (model.contains(key.strip())) throw new IllegalArgumentException("模型配置无效");
        return new ChatConfig(key.strip(), model, baseUrl, config.connectTimeout(), config.readTimeout(),
                config.requestTimeout(), config.logLevel(), config.agentSettings(), config.teamMode(), config.sources());
    }

    private static LlmClient compatible(Class<? extends LlmClient> type, ChatConfig config,
                                        String provider, String reasoning, DiagnosticSink diagnostics) throws ReflectiveOperationException {
        Interceptor options = requestOptions(provider, config.model(), reasoning);
        OkHttpClient http = new OkHttpClient.Builder().connectTimeout(config.connectTimeout())
                .readTimeout(config.readTimeout()).callTimeout(config.requestTimeout())
                .protocols(List.of(Protocol.HTTP_1_1)).addInterceptor(options).build();
        return compatible(type, config, http, diagnostics);
    }

    static LlmClient compatible(Class<? extends LlmClient> type, ChatConfig config, OkHttpClient http)
            throws ReflectiveOperationException {
        return compatible(type, config, http, DiagnosticSink.NO_OP);
    }

    private static LlmClient compatible(Class<? extends LlmClient> type, ChatConfig config, OkHttpClient http, DiagnosticSink diagnostics)
            throws ReflectiveOperationException {
        // 现有客户端只在包内开放 HTTP 注入。评测通过该构造器复用序列化、SSE 解析和取消逻辑。
        Class<?> sleeperType = Class.forName("com.xhlcli.llm.AbstractOpenAiCompatibleClient$Sleeper");
        var constructor = type.getDeclaredConstructor(ChatConfig.class, OkHttpClient.class, ObjectMapper.class,
                sleeperType, DiagnosticSink.class);
        constructor.setAccessible(true);
        Object sleeper = Proxy.newProxyInstance(sleeperType.getClassLoader(), new Class<?>[]{sleeperType},
                (proxy, method, args) -> {
                    Thread.sleep((Duration) args[0]);
                    return null;
                });
        return constructor.newInstance(config, http, JSON, sleeper, diagnostics);
    }

    static Interceptor requestOptions(String provider, String model, String reasoning) {
        boolean none = "none".equals(reasoning);
        String name = model.toLowerCase(Locale.ROOT);
        boolean supportsOpenAiNone = name.matches("gpt-5\\.[1-9][0-9]*(?:-.*)?");
        boolean reasoningOnly = name.matches("o[1-9](?:-.*)?|gpt-5(?:-(?:mini|nano|pro))?(?:-\\d.*)?")
                || ReasoningOptions.levels(provider, name).contains("low");
        if (none && "openai".equals(provider) && reasoningOnly && !supportsOpenAiNone) {
            throw new IllegalArgumentException("所选模型不支持关闭推理，请使用 --reasoning default");
        }
        return chain -> {
            var request = chain.request();
            var body = request.body();
            if (body == null) return chain.proceed(request);

            Buffer buffer = new Buffer();
            body.writeTo(buffer);
            if (!(JSON.readTree(buffer.readUtf8()) instanceof ObjectNode json)) {
                throw new IOException("模型请求不是 JSON 对象");
            }
            if (!json.path("stream").asBoolean()) return chain.proceed(request);

            ObjectNode streamOptions = json.withObject("/stream_options");
            if (!streamOptions.has("include_usage")) streamOptions.put("include_usage", true);
            if (none && "deepseek".equals(provider)) json.withObject("/thinking").put("type", "disabled");
            if (none && "openai".equals(provider) && supportsOpenAiNone) json.put("reasoning_effort", "none");

            return chain.proceed(request.newBuilder().method(request.method(),
                    RequestBody.create(JSON.writeValueAsString(json), body.contentType())).build());
        };
    }
}
