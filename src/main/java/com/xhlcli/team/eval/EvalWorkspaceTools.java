package com.xhlcli.team.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xhlcli.hitl.ApprovalRequest;
import com.xhlcli.hitl.ApprovalResult;
import com.xhlcli.hitl.HitlHandler;
import com.xhlcli.llm.CancellationToken;
import com.xhlcli.model.ToolDefinition;
import com.xhlcli.model.ToolOutput;
import com.xhlcli.policy.CommandGuard;
import com.xhlcli.policy.PathGuard;
import com.xhlcli.policy.PolicyException;
import com.xhlcli.tool.DefaultToolExecutor;
import com.xhlcli.tool.Tool;
import com.xhlcli.tool.ToolRegistry;
import com.xhlcli.tool.ToolResultBudget;
import com.xhlcli.tool.ToolSchemaValidator;
import com.xhlcli.tool.local.ApplyPatchTool;
import com.xhlcli.tool.local.ExecuteCommandTool;
import com.xhlcli.tool.local.GlobFilesTool;
import com.xhlcli.tool.local.ListDirTool;
import com.xhlcli.tool.local.ReadFileTool;
import com.xhlcli.tool.local.WorkspacePathResolver;
import com.xhlcli.tool.local.WriteFileTool;
import com.xhlcli.tool.local.search.GrepCodeTool;
import com.xhlcli.tool.local.search.JavaCodeSearchEngine;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

record EvalWorkspaceTools(DefaultToolExecutor executor, List<ToolDefinition> definitions) {
    static EvalWorkspaceTools create(Path workspace, boolean javaTask, ObjectMapper mapper) {
        return create(workspace, javaTask, mapper, "");
    }

    static EvalWorkspaceTools create(Path workspace, boolean javaTask, ObjectMapper mapper, String taskId) {
        return create(workspace, javaTask, mapper, taskId, () -> {});
    }

    static EvalWorkspaceTools create(Path workspace, boolean javaTask, ObjectMapper mapper, String taskId, Runnable onFault) {
        PathGuard guard = new PathGuard(workspace);
        var resolver = new WorkspacePathResolver(guard.getRootPath());
        var tools = new java.util.ArrayList<Tool>(List.of(
                new ListDirTool(resolver), readTool(resolver, "T8_RECOVERY".equals(taskId), onFault), new WriteFileTool(resolver),
                new ApplyPatchTool(resolver), new GlobFilesTool(resolver),
                new GrepCodeTool(resolver, new JavaCodeSearchEngine())));
        if (javaTask) {
            tools.add(commandTool(guard.getRootPath(), true));
        }
        var registry = new ToolRegistry(tools);
        HitlHandler approvals = new HitlHandler() {
            @Override
            public ApprovalResult requestApproval(ApprovalRequest request) {
                try {
                    JsonNode args = mapper.readTree(request.arguments());
                    boolean allowed = switch (request.toolName()) {
                        case "write_file", "apply_patch" -> guard.checkSafe(args.path("path").asText()) == null
                                && !("T7_READ_ONLY".equals(taskId) && guard.getRootPath().resolve(args.path("path").asText()).normalize()
                                .equals(guard.getRootPath().resolve("protected.txt")));
                        case "execute_command" -> allowedCommand(args.path("command").asText(), javaTask);
                        default -> false;
                    };
                    if (allowed) return ApprovalResult.approve();
                } catch (IOException invalid) {
                    // 参数无法解析时拒绝审批。
                }
                return ApprovalResult.reject("评测只批准临时工作区内的文件操作与指定的 Java 检查命令");
            }

            @Override
            public boolean isEnabled() { return true; }

            @Override
            public void setEnabled(boolean enabled) {
                if (!enabled) throw new IllegalArgumentException("评测审批不可关闭");
            }
        };
        return new EvalWorkspaceTools(new DefaultToolExecutor(registry, new ToolSchemaValidator(mapper),
                new ToolResultBudget(ToolResultBudget.DEFAULT_MAX_CHARS, mapper), mapper, System::nanoTime,
                guard, approvals, null), registry.definitions());
    }

    private static boolean allowedCommand(String command, boolean javaTask) {
        return javaTask && EvalJavaCheck.COMMAND.equals(command) && CommandGuard.check(command) == null;
    }

    private static Tool readTool(WorkspacePathResolver resolver, boolean injectFailure, Runnable onFault) {
        Tool delegate = new ReadFileTool(resolver);
        if (!injectFailure) return delegate;
        var pending = new java.util.concurrent.atomic.AtomicBoolean(true);
        return new Tool() {
            @Override public ToolDefinition definition() { return delegate.definition(); }
            @Override public ToolOutput execute(JsonNode args, CancellationToken token) throws Exception {
                if ("input.txt".equals(Path.of(args.path("path").asText()).getFileName().toString()) && pending.compareAndSet(true, false)) {
                    onFault.run();
                    throw new IOException("EVAL_TRANSIENT_READ：临时读取失败，请重试同一文件");
                }
                return delegate.execute(args, token);
            }
        };
    }

    private static Tool commandTool(Path workspace, boolean javaTask) {
        ToolDefinition base = ExecuteCommandTool.createDefinition();
        ToolDefinition definition = new ToolDefinition(base.name(),
                "仅在 Java 评测题中运行题面指定的本地编译测试命令。", base.parameters(), base.metadata());
        return new Tool() {
            @Override
            public ToolDefinition definition() { return definition; }

            @Override
            public ToolOutput execute(JsonNode args, CancellationToken token) throws Exception {
                if (!allowedCommand(args.path("command").asText(), javaTask)) {
                    throw new PolicyException("评测不执行题面之外的命令");
                }
                return EvalJavaCheck.executeInScratch(workspace, args.path("timeout_seconds").asInt(15), token);
            }
        };
    }
}
