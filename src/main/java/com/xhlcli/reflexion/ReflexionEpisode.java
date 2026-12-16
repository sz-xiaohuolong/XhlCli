package com.xhlcli.reflexion;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 时间以 ISO 字符串持久化，复用现有 Jackson，不引入时间模块依赖。 */
public record ReflexionEpisode(String id, String workspace, String runId, String createdAt, String updatedAt,
        EvaluationVerdict.Outcome outcome, double score, String symptom, String rootCause, String lesson,
        List<String> tags, Confidence confidence, int hitCount) {
    public enum Confidence { HIGH, MEDIUM, LOW }
    public ReflexionEpisode {
        id = ReflexionText.safe(id, 128); workspace = ReflexionText.safe(workspace, 4096); runId = ReflexionText.safe(runId, 128);
        Instant.parse(createdAt); Instant.parse(updatedAt);
        symptom = ReflexionText.safe(symptom, 600); rootCause = ReflexionText.safe(rootCause, 600); lesson = ReflexionText.safe(lesson, 300);
        tags = tags.stream().limit(12).map(t -> ReflexionText.safe(t, 80)).filter(t -> !t.isBlank()).toList();
        if (lesson.isBlank() || confidence == null || outcome == null || !Double.isFinite(score) || score < 0 || score > 1 || hitCount < 1)
            throw new IllegalArgumentException("无效的反思教训");
    }
    public static ReflexionEpisode create(ReflexionTrajectory t, EvaluationVerdict v, String symptom, String cause,
                                          String lesson, List<String> tags, Confidence confidence) {
        String now = Instant.now().toString();
        return new ReflexionEpisode("rfx-" + UUID.randomUUID(), t.workspace(), t.runId(), now, now,
                v.outcome(), v.score(), symptom, cause, lesson, tags, confidence, 1);
    }
}
