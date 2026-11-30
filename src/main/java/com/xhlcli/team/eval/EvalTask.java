package com.xhlcli.team.eval;

import java.io.IOException;
import java.nio.file.Path;

public record EvalTask(String id, String title, Category category, String prompt,
                       Setup initializer, Verifier verifier) {
    public enum Category { SIMPLE, SERIAL_DEPS, PARALLEL_BRANCHES }

    public record VerificationResult(boolean passed, String detail) {}

    @FunctionalInterface
    public interface Setup {
        void run(Path workspace) throws IOException;
    }

    @FunctionalInterface
    public interface Verifier {
        VerificationResult run(Path workspace) throws IOException, InterruptedException;
    }

    public void setup(Path workspace) throws IOException {
        initializer.run(workspace);
    }

    public VerificationResult verify(Path workspace) throws IOException, InterruptedException {
        return verifier.run(workspace);
    }
}
