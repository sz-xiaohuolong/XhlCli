package com.xhlcli.reflexion;

import java.time.Duration;
import java.util.Locale;
import java.util.stream.Collectors;

/** CLI 与桌面共用的本地管理操作，调用方负责呈现结果。 */
public final class ReflexionCommands {
    private ReflexionCommands() {}
    public static final String USAGE = "用法：/reflexion [list [N]|status|show <id>|delete <id>|clear|wait|run]";
    public static String execute(AsyncReflexionEngine engine, String arguments, ReflexionTrajectory last, boolean allowRun) {
        if (engine == null) return "当前会话未配置反思引擎。";
        String[] parts = arguments.strip().isEmpty() ? new String[]{"list"} : arguments.strip().split("\\s+");
        String sub = parts[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "list": {
                if (parts.length > 2) return USAGE;
                int limit = 10;
                if (parts.length == 2) {
                    try { limit = Integer.parseInt(parts[1]); }
                    catch (NumberFormatException invalid) { return USAGE; }
                    if (limit < 1 || limit > 500) return USAGE;
                }
                var entries = engine.listEpisodes(limit);
                return entries.isEmpty() ? "暂无反思教训。" : entries.stream()
                        .map(e -> "- [" + e.id() + "] [" + e.confidence() + "] " + e.lesson() + "（命中 " + e.hitCount() + " 次）")
                        .collect(Collectors.joining("\n"));
            }
            case "show":
                if (parts.length != 2) return USAGE;
                return engine.findEpisode(parts[1]).map(e -> "ID：" + e.id() + "\n现象：" + e.symptom()
                        + "\n根因：" + e.rootCause() + "\n避坑建议：" + e.lesson() + "\n标签：" + e.tags()
                        + "\n置信度：" + e.confidence() + "\n历史状态：" + e.outcome() + "\n命中次数：" + e.hitCount()).orElse("没有找到该教训。");
            case "delete":
                if (parts.length != 2) return USAGE;
                return engine.deleteEpisode(parts[1]) ? "已删除指定教训。" : "没有找到该教训。";
            case "clear":
                if (parts.length != 1) return USAGE;
                engine.clearEpisodes(); return "已清空当前项目的反思教训。";
            case "wait":
                if (parts.length != 1) return USAGE;
                return engine.awaitIdle(Duration.ofSeconds(30)) ? "反思队列已排空。" : "等待超时，后台仍有反思任务。";
            case "status": {
                if (parts.length != 1) return USAGE;
                var s = engine.stats();
                return "反思引擎：" + (engine.isEnabled() ? "开启" : "关闭") + "\n已提交：" + s.submitted() + "，已跳过：" + s.skipped()
                        + "，已写入：" + s.reflected() + "，失败：" + s.failed() + "，已注入：" + s.injected()
                        + "，待处理：" + s.pending() + "，已丢弃：" + s.dropped() + "\n最近状态：" + s.lastSummary();
            }
            case "run":
                if (!allowRun || parts.length != 1) return USAGE;
                if (last == null) return "尚无可反思的执行轨迹。";
                return engine.reflectNow(last).map(e -> "已保存教训：" + e.id()).orElse("本轮无需反思或未生成可用教训。");
            default: return USAGE;
        }
    }
}
