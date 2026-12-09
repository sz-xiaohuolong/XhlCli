package com.xhlcli.trace;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Locale;

public final class TraceExporter {
    private final TraceStore store;
    public TraceExporter(TraceStore store) { this.store = store; }
    public record ExportResult(Path path, long bytes) {}
    public ExportResult exportRun(String runId, Path workspace, String format) throws IOException {
        TraceStore.validateRunId(runId);
        String ext = format == null ? "md" : format.toLowerCase(Locale.ROOT);
        if (!ext.equals("md") && !ext.equals("json")) throw new IllegalArgumentException("导出格式必须为 md 或 json");
        TraceRunDetail detail = store.getRunDetail(runId).orElseThrow(() -> new IllegalArgumentException("未找到执行轨迹：" + runId));
        Path root = workspace.toRealPath(), evidence = root.resolve(".evidence");
        if (Files.isSymbolicLink(evidence)) throw new IllegalArgumentException(".evidence 不能是符号链接");
        Files.createDirectories(evidence);
        if (!evidence.toRealPath().startsWith(root)) throw new IllegalArgumentException("导出路径必须在工作区内");
        Path destination = evidence.resolve("trace-" + runId + "." + ext).normalize();
        if (!destination.getParent().equals(evidence) || Files.isSymbolicLink(destination)) throw new IllegalArgumentException("不安全的导出路径");
        String text;
        if (ext.equals("json")) {
            ObjectNode report = TraceStore.MAPPER.valueToTree(detail);
            var steps = report.putArray("stepDetails");
            detail.steps().forEach(step -> store.getStepDetail(runId, step.stepNumber(), true).ifPresent(value -> steps.add(TraceStore.MAPPER.valueToTree(value))));
            text = TraceStore.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(store.sanitize(report, false));
        } else {
            StringBuilder report = new StringBuilder(TraceFormatter.formatRunTimeline(detail));
            for (var step : detail.steps()) store.getStepDetail(runId, step.stepNumber(), true).ifPresent(value -> report.append("\n\n").append(TraceFormatter.formatStepDetail(value, true, true)));
            text = store.redact(report.toString());
        }
        Path temporary;
        try { temporary = Files.createTempFile(evidence, ".trace-", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))); }
        catch (UnsupportedOperationException unsupported) { temporary = Files.createTempFile(evidence, ".trace-", ".tmp"); }
        try {
            Files.writeString(temporary, text);
            try { Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
        return new ExportResult(destination, Files.size(destination));
    }
}
