package com.xhlcli.context;

import java.util.Locale;

public record ContextCompactionReport(
        Status status, int beforeTokens, int afterTokens, int foldedToolCount, int overflowedToolCount,
        int summarizedGroups, double usageRatioBefore, double usageRatioAfter, String detail) {

    public enum Status {
        NOT_NEEDED, FOLDED_ONLY, COMPACTED, PARTIAL_FALLBACK, FAILED_PRESERVED
    }

    public static String describe(ContextCompactionReport report) {
        if (report == null) {
            return "上下文压缩：尚无压缩记录";
        }
        String status = switch (report.status()) {
            case NOT_NEEDED -> "无需压缩";
            case FOLDED_ONLY -> "已折叠工具输出";
            case COMPACTED -> "已生成历史摘要";
            case PARTIAL_FALLBACK -> "已折叠工具输出，保留其余历史";
            case FAILED_PRESERVED -> "压缩未完成，已保留历史";
        };
        return String.format(Locale.ROOT,
                "上下文压缩：%s，估算 Token %d → %d，占用 %.1f%% → %.1f%%，折叠 %d 条，溢出 %d 条，摘要 %d 组。%s",
                status, report.beforeTokens(), report.afterTokens(), report.usageRatioBefore() * 100,
                report.usageRatioAfter() * 100, report.foldedToolCount(), report.overflowedToolCount(),
                report.summarizedGroups(), report.detail());
    }
}
