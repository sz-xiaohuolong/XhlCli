package com.xhlcli.trace;

import java.nio.file.Path;
import java.util.*;

/** CLI 与桌面本地命令共用同一套参数校验与查询。 */
public final class TraceCommands {
    private TraceCommands() {}
    public static String execute(TraceStore store, Path workspace, String arguments) throws java.io.IOException {
        List<String> words = arguments == null || arguments.isBlank() ? new ArrayList<>() : new ArrayList<>(List.of(arguments.strip().split("\\s+")));
        String sub = words.isEmpty() ? "show" : words.removeFirst();
        Map<String,String> options = new HashMap<>(); List<String> positional = new ArrayList<>();
        for (int i=0; i<words.size(); i++) {
            String word = words.get(i);
            if (!word.startsWith("--")) { positional.add(word); continue; }
            if (!Set.of("--raw","--prompt","--failed","--mode","--limit","--format","--days").contains(word)) throw new IllegalArgumentException("未知参数：" + word);
            if (Set.of("--raw","--prompt","--failed").contains(word)) options.put(word, "true");
            else { if (++i >= words.size() || words.get(i).startsWith("--")) throw new IllegalArgumentException("参数缺少值："+word); options.put(word, words.get(i)); }
        }
        Set<String> allowed = switch (sub) {
            case "list" -> Set.of("--failed","--mode","--limit"); case "step" -> Set.of("--raw","--prompt");
            case "export" -> Set.of("--format"); case "clean" -> Set.of("--days"); case "show" -> Set.of();
            default -> throw new IllegalArgumentException("用法：/trace [list|show <runId>|step <n> [runId] [--raw] [--prompt]|export [runId] [--format md|json]|clean [--days N]]");
        };
        if (!allowed.containsAll(options.keySet())) throw new IllegalArgumentException("当前子命令不支持这些参数");
        int max = sub.equals("step") ? 2 : sub.equals("show") || sub.equals("export") ? 1 : 0;
        if (positional.size() > max) throw new IllegalArgumentException("轨迹命令参数过多");
        String directory = workspace == null ? null : workspace.toAbsolutePath().normalize().toString();
        if (sub.equals("list")) {
            String mode = options.get("--mode");
            if (mode != null && !Set.of("react","plan","team").contains(mode.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("模式必须为 react、plan 或 team");
            return TraceFormatter.formatList(store.listRuns(directory, options.containsKey("--failed"), mode, number(options.getOrDefault("--limit","20"), 1)));
        }
        if (sub.equals("clean")) return "已清理 " + store.cleanOlderThan(number(options.getOrDefault("--days","14"),0)) + " 条执行轨迹。";
        if (sub.equals("step") && positional.isEmpty()) throw new IllegalArgumentException("用法：/trace step <n> [runId] [--raw] [--prompt]");
        if (sub.equals("step")) number(positional.getFirst(), 1);
        if (sub.equals("export") && !Set.of("md", "json").contains(options.getOrDefault("--format", "md").toLowerCase(Locale.ROOT)))
            throw new IllegalArgumentException("导出格式必须为 md 或 json");
        String id = positional.size() > (sub.equals("step") ? 1 : 0) ? positional.get(sub.equals("step") ? 1 : 0) : store.latestRunId(directory).orElse(null);
        if (id == null) return "暂无执行轨迹。";
        if (sub.equals("step")) return store.getStepDetail(id, number(positional.getFirst(), 1), options.containsKey("--raw"))
                .map(detail -> TraceFormatter.formatStepDetail(detail, options.containsKey("--raw"), options.containsKey("--prompt"))).orElse("未找到该执行步骤。");
        if (sub.equals("export")) {
            if (workspace == null) throw new IllegalArgumentException("导出需要工作区");
            var result = store.exportRun(id, workspace, options.getOrDefault("--format","md")); return "已导出：" + result.path() + "（" + result.bytes() + " 字节）";
        }
        return store.getRunDetail(id).map(TraceFormatter::formatRunTimeline).orElse("未找到执行轨迹。");
    }
    private static int number(String value, int minimum) {
        try { int number = Integer.parseInt(value); if (number < minimum) throw new NumberFormatException(); return number; }
        catch (NumberFormatException invalid) { throw new IllegalArgumentException("参数必须为不小于 " + minimum + " 的整数"); }
    }
}
