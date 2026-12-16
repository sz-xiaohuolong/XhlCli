package com.xhlcli.reflexion;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

/** 项目情景记忆配置；无效环境配置回到默认值。 */
public record ReflexionSettings(boolean enabled, int maxEpisodes, int topK, int tokenBudget,
                                double minScore, Duration reflectionTimeout, Path storageOverride) {
    public ReflexionSettings {
        if (maxEpisodes < 1 || maxEpisodes > 500 || topK < 1 || topK > 10
                || tokenBudget < 100 || tokenBudget > 4000 || !Double.isFinite(minScore)
                || minScore < 0 || minScore > 1 || reflectionTimeout == null
                || reflectionTimeout.isNegative() || reflectionTimeout.isZero())
            throw new IllegalArgumentException("无效的反思配置");
    }
    public static ReflexionSettings defaults() {
        return new ReflexionSettings(true, 50, 3, 600, .15, Duration.ofSeconds(30), null);
    }
    public static ReflexionSettings fromEnvironment(Map<String, String> env) {
        String dir = System.getProperty("xhlcli.reflexion.dir");
        if (dir == null || dir.isBlank()) dir = env.get("XHLCLI_REFLEXION_DIR");
        return new ReflexionSettings(!"false".equalsIgnoreCase(env.get("XHLCLI_REFLEXION_ENABLED")),
                integer(env, "MAX_EPISODES", 50, 1, 500), integer(env, "TOP_K", 3, 1, 10),
                integer(env, "TOKEN_BUDGET", 600, 100, 4000), score(env.get("XHLCLI_REFLEXION_MIN_SCORE")),
                Duration.ofSeconds(30), dir == null || dir.isBlank() ? null : Path.of(dir));
    }
    private static int integer(Map<String, String> env, String key, int fallback, int min, int max) {
        try { int n = Integer.parseInt(env.get("XHLCLI_REFLEXION_" + key)); return n >= min && n <= max ? n : fallback; }
        catch (NumberFormatException invalid) { return fallback; }
    }
    private static double score(String value) {
        try { double n = Double.parseDouble(value); return Double.isFinite(n) && n >= 0 && n <= 1 ? n : .15; }
        catch (NullPointerException | NumberFormatException invalid) { return .15; }
    }
}
