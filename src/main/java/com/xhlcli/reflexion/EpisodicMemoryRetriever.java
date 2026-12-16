package com.xhlcli.reflexion;

import java.util.*;

/** 小规模词法 IDF 检索，标签匹配按 1.5 倍计权。 */
public final class EpisodicMemoryRetriever {
    public EpisodicRecallResult recall(List<ReflexionEpisode> episodes, String input, List<String> recent,
                                      int topK, int tokenBudget, double minScore) {
        var query = ReflexionText.terms(input);
        recent.stream().skip(Math.max(0, recent.size() - 3)).forEach(s -> query.addAll(ReflexionText.terms(s)));
        var docs = episodes.stream().map(e -> ReflexionText.terms(e.symptom() + " " + e.rootCause() + " " + e.lesson() + " " + String.join(" ", e.tags()))).toList();
        var weights = new TreeMap<String, Double>();
        for (String term : query) {
            long frequency = docs.stream().filter(d -> d.contains(term)).count();
            weights.put(term, 1 + Math.log((episodes.size() + 1.0) / (frequency + 1.0)));
        }
        double total = weights.values().stream().mapToDouble(Double::doubleValue).sum();
        var matches = new ArrayList<EpisodicRecallResult.Match>();
        for (int i = 0; i < episodes.size() && total > 0; i++) {
            var e = episodes.get(i); var terms = docs.get(i); var tags = ReflexionText.terms(String.join(" ", e.tags()));
            double confidence = switch (e.confidence()) { case HIGH -> 1.15; case MEDIUM -> 1; case LOW -> .85; };
            double score = weights.entrySet().stream().filter(w -> terms.contains(w.getKey()))
                    .mapToDouble(w -> w.getValue() * (tags.contains(w.getKey()) ? 1.5 : 1)).sum() / total * confidence;
            if (score > 0 && score >= minScore) matches.add(new EpisodicRecallResult.Match(e, score));
        }
        matches.sort(Comparator.comparingDouble(EpisodicRecallResult.Match::score).reversed()
                .thenComparing(Comparator.comparing((EpisodicRecallResult.Match m) -> java.time.Instant.parse(m.episode().updatedAt())).reversed())
                .thenComparing(m -> m.episode().id()));
        return EpisodicRecallResult.of(matches.stream().limit(Math.max(0, topK)).toList()).fitBudget(tokenBudget);
    }
}
