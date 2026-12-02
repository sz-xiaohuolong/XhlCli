package com.xhlcli.context;

public record ContextCompactionPolicy(
        double highWatermarkRatio, double lowWatermarkRatio, int keepRecentGroups,
        int minFoldableChars, int maxSingleToolChars) {

    public ContextCompactionPolicy {
        if (!(highWatermarkRatio > 0 && highWatermarkRatio <= 1)) {
            throw new IllegalArgumentException("压缩触发水位必须在 (0, 1] 内");
        }
        if (!(lowWatermarkRatio > 0 && lowWatermarkRatio <= highWatermarkRatio)) {
            throw new IllegalArgumentException("压缩目标水位必须大于 0，且不高于触发水位");
        }
        if (keepRecentGroups < 1 || minFoldableChars < 0 || maxSingleToolChars < 1024) {
            throw new IllegalArgumentException("至少保留一组消息，折叠长度不能为负，单条工具输出上限至少为 1024 字符");
        }
    }

    public static ContextCompactionPolicy defaults() {
        return new ContextCompactionPolicy(0.80, 0.50, 5, 600, 24_000);
    }
}
