package com.xhlcli.reflexion;

import com.xhlcli.llm.CancellationToken;
import java.util.Optional;

@FunctionalInterface
public interface SelfReflector {
    Optional<ReflexionEpisode> reflect(ReflexionTrajectory trajectory, EvaluationVerdict verdict, CancellationToken token);
}
