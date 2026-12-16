package com.xhlcli.reflexion;

@FunctionalInterface
public interface TrajectoryEvaluator {
    EvaluationVerdict evaluate(ReflexionTrajectory trajectory);
}
