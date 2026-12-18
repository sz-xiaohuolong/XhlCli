package com.xhlcli.cli;

import com.xhlcli.agent.AgentRunner;
import com.xhlcli.agent.ReactAgent;
import com.xhlcli.config.ChatConfig;
import com.xhlcli.context.ContextCompactionReport;
import com.xhlcli.llm.CancellationToken;
import com.xhlcli.render.TerminalRenderer;
import com.xhlcli.render.TerminalStatus;

import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

public final class ChatLoop {
    private final InputReader inputReader;
    private final ChatCommandParser commandParser;
    private final AgentRunner agent;
    private final TerminalRenderer renderer;
    private final ChatConfig config;
    private final com.xhlcli.hitl.HitlHandler hitlHandler;
    private com.xhlcli.cli.terminal.SafeHistory safeHistory;
    private com.xhlcli.memory.MemoryManager memoryManager;
    private final com.xhlcli.learning.LearnWorkflow learnWorkflow;
    private com.xhlcli.context.ContextAssembler contextAssembler;
    private com.xhlcli.memory.ConversationHistoryCompactor compactor;
    private com.xhlcli.tool.local.search.GrepCodeTool grepCodeTool;
    private java.nio.file.Path projectDirectory;
    private com.xhlcli.reflexion.AsyncReflexionEngine reflexionEngine;
    public void setReflexionEngine(com.xhlcli.reflexion.AsyncReflexionEngine engine) { reflexionEngine = engine; }
    private void handleReflexion(String input) {
        try {
            renderer.printMessage(com.xhlcli.reflexion.ReflexionCommands.execute(reflexionEngine,
                    input.strip().replaceFirst("^\\S+", "").strip(),
                    agent instanceof ReactAgent react ? react.lastTrajectory() : null, true));
        } catch (RuntimeException unavailable) { renderer.printMessage("反思管理操作失败，请检查存储路径和权限。"); }
    }
    private com.xhlcli.trace.TraceStore traceStore;
    private com.xhlcli.trace.TraceRecorder traceRecorder = com.xhlcli.trace.TraceRecorder.NO_OP;
    public void setTraceStore(com.xhlcli.trace.TraceStore store) {
        traceStore = store; traceRecorder = new com.xhlcli.trace.DefaultTraceRecorder(store);
        if (agent instanceof ReactAgent react) react.setTraceRecorder(traceRecorder);
        if (planAgent != null) planAgent.setTraceRecorder(traceRecorder);
        if (teamOrchestrator != null) teamOrchestrator.setTraceRecorder(traceRecorder);
    }
    private void handleTrace(String input) {
        if (traceStore == null) { renderer.printMessage("当前会话未配置执行轨迹。"); return; }
        try { renderer.printMessage(com.xhlcli.trace.TraceCommands.execute(traceStore, projectDirectory,
                input.strip().replaceFirst("^/[^\\s]+\\s*", ""))); }
        catch (Exception failure) { renderer.printMessage("轨迹查询失败：" + failure.getMessage()); }
    }
    private void traceHint(com.xhlcli.model.RunResult result) {
        if (result.status() == com.xhlcli.model.RunStatus.FAILED || result.status() == com.xhlcli.model.RunStatus.LIMIT_REACHED)
            renderer.printMessage("提示：输入 /trace 查看本次执行轨迹");
    }
    private com.xhlcli.agent.PlanExecuteAgent planAgent;
    private com.xhlcli.team.TeamOrchestrator teamOrchestrator;
    private com.xhlcli.config.TeamMode teamMode;
    private final com.xhlcli.team.TeamRouter teamRouter = new com.xhlcli.team.TeamRouter();
    private com.xhlcli.llm.LlmClient currentClient;
    private com.xhlcli.llm.LlmProviderRegistry providerRegistry;
    private com.xhlcli.llm.DiagnosticSink diagnostics;
    private com.xhlcli.browser.BrowserConnector browserConnector;

    public void setSafeHistory(com.xhlcli.cli.terminal.SafeHistory safeHistory) { this.safeHistory = safeHistory; }
    public TerminalRenderer getRenderer() { return this.renderer; }

    public void setMemoryManager(com.xhlcli.memory.MemoryManager manager) { this.memoryManager = manager; }
    public void setContextAssembler(com.xhlcli.context.ContextAssembler assembler) { this.contextAssembler = assembler; }
    public void setCompactor(com.xhlcli.memory.ConversationHistoryCompactor compactor) { this.compactor = compactor; }
    public void setGrepCodeTool(com.xhlcli.tool.local.search.GrepCodeTool grepCodeTool) { this.grepCodeTool = grepCodeTool; }
    public void setProjectDirectory(java.nio.file.Path projectDirectory) {
        this.projectDirectory = projectDirectory;
        if (agent instanceof ReactAgent react) react.setProjectDirectory(projectDirectory);
        if (planAgent != null) planAgent.setProjectDirectory(projectDirectory);
        if (teamOrchestrator != null) teamOrchestrator.setProjectDirectory(projectDirectory);
    }
    public void setPlanAgent(com.xhlcli.agent.PlanExecuteAgent planAgent) { this.planAgent = planAgent; if (planAgent != null) { planAgent.setTraceRecorder(traceRecorder); if (projectDirectory != null) planAgent.setProjectDirectory(projectDirectory); } }
    public void setTeamOrchestrator(com.xhlcli.team.TeamOrchestrator teamOrchestrator) { this.teamOrchestrator = teamOrchestrator; if (teamOrchestrator != null) { teamOrchestrator.setTraceRecorder(traceRecorder); if (projectDirectory != null) teamOrchestrator.setProjectDirectory(projectDirectory); } }
    public void setLlmClient(com.xhlcli.llm.LlmClient client) { this.currentClient = client; }
    public void setProviderRegistry(com.xhlcli.llm.LlmProviderRegistry registry) { this.providerRegistry = registry; }
    public void setDiagnostics(com.xhlcli.llm.DiagnosticSink diagnostics) { this.diagnostics = diagnostics; }
    public void setBrowserConnector(com.xhlcli.browser.BrowserConnector browserConnector) { this.browserConnector = browserConnector; }
    public com.xhlcli.browser.BrowserConnector getBrowserConnector() { return this.browserConnector; }
    public com.xhlcli.llm.LlmClient getLlmClient() { return this.currentClient; }
    private com.xhlcli.snapshot.SnapshotService snapshotService;
    public void setSnapshotService(com.xhlcli.snapshot.SnapshotService snapshotService) { this.snapshotService = snapshotService; }
    public com.xhlcli.snapshot.SnapshotService getSnapshotService() { return this.snapshotService; }
    private com.xhlcli.runtime.task.DurableTaskManager durableTaskManager;
    public void setDurableTaskManager(com.xhlcli.runtime.task.DurableTaskManager durableTaskManager) { this.durableTaskManager = durableTaskManager; }
    public com.xhlcli.runtime.task.DurableTaskManager getDurableTaskManager() { return this.durableTaskManager; }

    private void printContext() {
        if (agent instanceof ReactAgent react) {
            var usage = react.contextUsage();
            if (usage != null) {
                renderer.printMessage("上下文窗口（Context Window）：" + usage.window());
                renderer.printMessage(String.format(Locale.ROOT,
                        "校准系数 %.3f，历史估算 %d Token，总请求估算 %d Token，占用 %.1f%%",
                        usage.calibrationFactor(), usage.historyTokens(), usage.requestTokens(), usage.ratio() * 100));
            } else {
                renderer.printMessage("当前会话未配置上下文预算。");
            }
            var policy = react.compactionPolicy();
            renderer.printMessage(String.format(Locale.ROOT, "压缩触发水位 %.0f%%，目标水位 %.0f%%",
                    policy.highWatermarkRatio() * 100, policy.lowWatermarkRatio() * 100));
            renderer.printMessage(ContextCompactionReport.describe(react.lastCompactionReport()));
            renderer.printMessage(com.xhlcli.context.ContextOptimizationReport.describe(
                    react.contextOptimizationEnabled(), react.lastContextOptimization()));
            var recalled = react.lastMemoryRecall();
            if (recalled == null) renderer.printMessage("主对话尚无本轮记忆召回记录。");
            else printRecall("主对话最近一轮实际注入", recalled);
        } else if (contextAssembler != null) {
            renderer.printMessage("Context Window: " + contextAssembler.getBudget().getContextWindow());
            renderer.printMessage("Available for conversation: " + contextAssembler.getBudget().getAvailableForConversation());
        } else {
            renderer.printMessage("当前会话未配置上下文预算。");
        }
    }

    private void compactHistory() {
        if (!(agent instanceof ReactAgent react)) {
            renderer.printMessage("当前会话不支持历史压缩。");
            return;
        }
        var token = new CancellationToken();
        if (!activeResponse.compareAndSet(null, token)) {
            renderer.printMessage("当前请求仍在执行，请结束后再压缩历史。");
            return;
        }
        try {
            renderer.printMessage(ContextCompactionReport.describe(react.compactHistoryNow(token)));
        } finally {
            activeResponse.compareAndSet(token, null);
        }
    }

    private void saveMemory(String input) {
        if (memoryManager != null) {
            String trimmed = input.trim();
            int firstSpace = trimmed.indexOf(' ');
            if (firstSpace == -1 || firstSpace == trimmed.length() - 1) {
                renderer.printMessage("用法: /save [--global] <记忆内容>");
                return;
            }
            String content = trimmed.substring(firstSpace + 1).trim();
            try {
                if (content.startsWith("--global")) {
                    String fact = content.substring("--global".length()).trim();
                    if (fact.isBlank()) {
                        renderer.printMessage("用法: /save --global <记忆内容>");
                        return;
                    }
                    boolean saved = memoryManager.saveGlobal(fact, "user");
                    renderer.printMessage((saved ? "已保存全局长期记忆: " : "该全局长期记忆已存在，未重复保存: ") + fact);
                } else {
                    if (content.isBlank()) {
                        renderer.printMessage("用法: /save <记忆内容>");
                        return;
                    }
                    boolean saved = memoryManager.saveProject(content, "user");
                    renderer.printMessage((saved ? "已保存项目长期记忆: " : "该项目长期记忆已存在，未重复保存: ") + content);
                }
            } catch (java.io.UncheckedIOException e) {
                renderer.printMessage("保存长期记忆失败: " + e.getMessage());
            }
        } else {
            renderer.printMessage("记忆管理器未初始化。");
        }
    }

    private void manageMemory(String input) {
        if (memoryManager != null) {
            String[] parts = input.trim().split("\\s+");
            if (parts.length < 2) {
                renderer.printMessage("用法: /memory <list|search <query>|recall <问题>|delete <id>|clear>");
                return;
            }
            String subcmd = parts[1].toLowerCase(java.util.Locale.ROOT);
            switch (subcmd) {
                case "recall" -> {
                    String[] queryParts = input.trim().split("\\s+", 3);
                    if (queryParts.length < 3 || queryParts[2].isBlank()) {
                        renderer.printMessage("用法: /memory recall <问题>");
                        return;
                    }
                    var settings = agent instanceof com.xhlcli.agent.ReactAgent react
                            ? react.memoryRecallSettings() : com.xhlcli.memory.MemoryRecallSettings.defaults();
                    printRecall("记忆召回预览（实际请求可能因剩余预算继续裁减）",
                            memoryManager.recall(settings.query(queryParts[2], java.util.List.of())));
                }
                case "list" -> {
                    var list = memoryManager.loadAll();
                    if (list.isEmpty()) {
                        renderer.printMessage("当前没有保存任何长期记忆。");
                    } else {
                        renderer.printMessage("=== 长期记忆列表 (" + list.size() + " 条) ===");
                        list.forEach(e -> renderer.printMessage("- [" + e.id() + "] [" + e.scope() + "] " + e.content()));
                    }
                }
                case "search" -> {
                    if (parts.length < 3) {
                        renderer.printMessage("用法: /memory search <关键词>");
                        return;
                    }
                    String query = input.trim().substring(input.trim().indexOf(parts[2]));
                    var results = memoryManager.search(query);
                    if (results.isEmpty()) {
                        renderer.printMessage("未找到与 \"" + query + "\" 相关的记忆。");
                    } else {
                        renderer.printMessage("=== 搜索结果 (" + results.size() + " 条) ===");
                        results.forEach(e -> renderer.printMessage("- [" + e.id() + "] [" + e.scope() + "] " + e.content()));
                    }
                }
                case "delete" -> {
                    if (parts.length < 3) {
                        renderer.printMessage("用法: /memory delete <id>");
                        return;
                    }
                    String id = parts[2];
                    try {
                        boolean deleted = memoryManager.delete(id);
                        if (deleted) {
                            renderer.printMessage("已成功删除记忆 [" + id + "]。");
                        } else {
                            renderer.printMessage("未找到 ID 为 [" + id + "] 的记忆。");
                        }
                    } catch (java.io.UncheckedIOException e) {
                        renderer.printMessage("删除长期记忆失败: " + e.getMessage());
                    }
                }
                case "clear" -> {
                    try {
                        memoryManager.clearAll();
                        renderer.printMessage("已清空所有长期记忆。");
                    } catch (java.io.UncheckedIOException e) {
                        renderer.printMessage("清空长期记忆失败: " + e.getMessage());
                    }
                }
                default -> renderer.printMessage("未知子命令。用法: /memory <list|search <query>|recall <问题>|delete <id>|clear>");
            }
        } else {
            renderer.printMessage("记忆管理器未初始化。");
        }
    }

    private void printRecall(String title, com.xhlcli.memory.MemoryRecallResult result) {
        renderer.printMessage(title + "：" + result.selected().size() + " 条，估算 " + result.estimatedTokens() + " Token");
        if (result.readFailed()) renderer.printMessage("记忆读取或召回失败，本轮不注入动态记忆。");
        else if (result.selected().isEmpty()) renderer.printMessage("没有满足相关性、条数和预算条件的记忆。");
        if (result.budgetLimited()) renderer.printMessage("记忆已因预算节选或减少。");
        for (var match : result.selected()) {
            renderer.printMessage(String.format(java.util.Locale.ROOT, "- [%s/%s] 分数 %.3f，命中 %s%s",
                    match.entry().scope(), match.entry().id(), match.score(), match.matchedTerms(),
                    match.entry().pinned() ? "（固定）" : ""));
            renderer.printMessage((match.excerpted() ? "（节选）" : "") + match.excerpt());
        }
        result.diagnostics().forEach(renderer::printMessage);
    }

    private void handleHistory(String input) {
        if (safeHistory == null) {
            renderer.printMessage("历史记录未初始化。");
            return;
        }
        String[] parts = input.trim().split("\\s+");
        String subcmd = parts.length > 1 ? parts[1].toLowerCase(java.util.Locale.ROOT) : "list";
        switch (subcmd) {
            case "list" -> {
                int limit = 20;
                if (parts.length > 2) {
                    try {
                        limit = Integer.parseInt(parts[2]);
                    } catch (NumberFormatException ignored) {}
                }
                var list = safeHistory.listRecent(limit);
                if (list.isEmpty()) {
                    renderer.printMessage("当前没有任何历史输入记录。");
                } else {
                    renderer.printMessage("=== 最近输入历史 (共 " + list.size() + " 条) ===");
                    for (int i = 0; i < list.size(); i++) {
                        renderer.printMessage(String.format("%3d  %s", i + 1, list.get(i)));
                    }
                }
            }
            case "clear" -> {
                safeHistory.clearAll();
                renderer.printMessage("✅ 已清空本地历史记录（含磁盘文件与内存）。");
            }
            default -> renderer.printMessage("未知子命令。用法: /history [list [limit]|clear]");
        }
    }

    private void searchText(String input) {
        if (grepCodeTool == null) {
            renderer.printMessage("代码搜索工具未初始化。");
            return;
        }
        String trimmed = input.trim();
        int firstSpace = trimmed.indexOf(' ');
        if (firstSpace == -1 || firstSpace == trimmed.length() - 1) {
            renderer.printMessage("用法: /search-text <关键词/正则>");
            return;
        }
        String query = trimmed.substring(firstSpace + 1).trim();
        try {
            com.fasterxml.jackson.databind.node.ObjectNode args = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
            args.put("pattern", query);
            var output = grepCodeTool.execute(args, new CancellationToken());
            renderer.printMessage(output.summary());
        } catch (Exception e) {
            renderer.printMessage("搜索失败: " + e.getMessage());
        }
    }

    private void handleIndex(String input) {
        String projPath = projectDirectory != null ? projectDirectory.toAbsolutePath().normalize().toString() : ".";
        String trimmed = input.trim();
        String[] parts = trimmed.split("\\s+");
        com.xhlcli.rag.CodeIndex indexer = new com.xhlcli.rag.CodeIndex(renderer::printMessage);
        if (parts.length > 1) {
            String sub = parts[1].toLowerCase(java.util.Locale.ROOT);
            if ("status".equals(sub)) {
                var stats = indexer.getStatus(projPath);
                renderer.printMessage(String.format("📊 索引状态：已索引 %d 个文件，%d 个代码块，%d 条代码关系",
                        stats.fileCount(), stats.chunkCount(), stats.relationCount()));
                return;
            } else if ("clean".equals(sub)) {
                indexer.clean(projPath);
                return;
            } else {
                projPath = parts[1];
            }
        }
        indexer.index(projPath);
    }

    private void searchSemantic(String input) {
        String trimmed = input.trim();
        int firstSpace = trimmed.indexOf(' ');
        if (firstSpace == -1 || firstSpace == trimmed.length() - 1) {
            renderer.printMessage("用法: /search <自然语言查询或关键词>");
            return;
        }
        String query = trimmed.substring(firstSpace + 1).trim();
        String projPath = projectDirectory != null ? projectDirectory.toAbsolutePath().normalize().toString() : ".";
        renderer.printMessage("🔍 检索: " + query);
        try (com.xhlcli.rag.CodeRetriever retriever = new com.xhlcli.rag.CodeRetriever(projPath)) {
            var stats = retriever.getStats();
            if (stats.chunkCount() == 0) {
                renderer.printMessage("⚠️ 代码库尚未索引，请先使用 /index 命令构建索引。");
                return;
            }
            var results = retriever.hybridSearch(query, 5);
            if (results.isEmpty()) {
                renderer.printMessage("📭 未找到与查询相关的代码。");
            } else {
                renderer.printMessage(com.xhlcli.rag.SearchResultFormatter.formatForCli(query, results));
            }
        } catch (Exception e) {
            renderer.printMessage("❌ 检索失败: " + e.getMessage());
        }
    }

    private void handlePlan(String input) {
        if (planAgent == null) {
            renderer.printMessage("Plan 模式未配置或不可用。");
            return;
        }
        String trimmed = input.trim();
        int firstSpace = trimmed.indexOf(' ');
        String goal;
        if (firstSpace == -1 || firstSpace == trimmed.length() - 1) {
            try {
                goal = inputReader.readLine("Plan 任务目标 > ");
            } catch (Exception e) {
                return;
            }
        } else {
            goal = trimmed.substring(firstSpace + 1).trim();
        }

        if (goal.isBlank()) {
            renderer.printMessage("任务目标不能为空。用法: /plan <任务描述>");
            return;
        }

        CancellationToken token = new CancellationToken();
        if (!activeResponse.compareAndSet(null, token)) {
            throw new IllegalStateException("A response is already active");
        }
        renderer.updateStatus(new TerminalStatus("Plan", "Executing", config.model()));
        String turnId = com.xhlcli.snapshot.SnapshotService.generateTurnId("plan");
        String summary = com.xhlcli.snapshot.SnapshotService.generateSummary("plan", goal);
        if (snapshotService != null) {
            snapshotService.snapshotBeforeTurn(turnId, summary);
        }
        try {
            traceHint(planAgent.run(goal, renderer::accept, token));
        } finally {
            if (snapshotService != null) {
                snapshotService.snapshotAfterTurnAsync(turnId, summary);
            }
            renderer.updateStatus(new TerminalStatus("IDLE", "Ready", config.model()));
            activeResponse.compareAndSet(token, null);
        }
    }

    private void handleTeam(String input) {
        if (teamOrchestrator == null) {
            renderer.printMessage("TeamOrchestrator 未就绪。");
            return;
        }

        String trimmed = input.trim();
        int firstSpace = trimmed.indexOf(' ');
        String goal;
        if (firstSpace == -1 || firstSpace == trimmed.length() - 1) {
            try {
                goal = inputReader.readLine("Team 任务目标 > ");
            } catch (Exception e) {
                return;
            }
        } else {
            goal = trimmed.substring(firstSpace + 1).trim();
        }

        if (goal.isBlank()) {
            renderer.printMessage("任务目标不能为空。用法: /team <任务描述>");
            return;
        }

        if (goal.length() <= 6 && (goal.contains("你好") || goal.contains("hi") || goal.contains("测试") || goal.contains("1+1"))) {
            renderer.printMessage("💡 提示：检测到极简任务，Multi-Agent 团队协同更适合多模块重构与跨文件复杂任务。已启动协同处理...");
        }

        executeTurn(goal, true);
    }

    private void handleModel(String input) {
        String trimmed = input.trim();
        String[] parts = trimmed.split("\\s+");
        String subcmd = parts.length > 1 ? parts[1].toLowerCase(java.util.Locale.ROOT) : "list";

        if (providerRegistry == null) {
            renderer.printMessage("模型注册中心未初始化。");
            return;
        }

        switch (subcmd) {
            case "list" -> {
                var models = providerRegistry.listModels();
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("🤖 可用模型与 Provider 矩阵：");
                renderer.printMessage("-----------------------------------------------------------------------------------------");
                for (var m : models) {
                    boolean isCurrent = currentClient != null && (m.id().equalsIgnoreCase(currentClient.providerName() + ":" + currentClient.modelName()) || m.matches(currentClient.modelName()));
                    String marker = isCurrent ? "[✓]" : "[ ]";
                    String window = (m.capabilities().maxContextWindow() / 1000) + "k";
                    String tools = m.capabilities().supportsTools() ? "Yes" : "No";
                    String status = m.provider().equals("ollama") ? "Local" : (m.configured() ? "Configured" : "Missing Key");
                    renderer.printMessage(String.format("%s %-36s Provider: %-10s Window: %-5s Tools: %-4s Status: %s",
                            marker, m.id(), m.provider(), window, tools, status));
                }
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("💡 提示：使用 '/model use <model_or_alias>' 切换模型，使用 '/model status' 查看当前详情。");
            }
            case "status" -> {
                if (currentClient == null) {
                    renderer.printMessage("当前无活动模型。");
                    return;
                }
                var caps = currentClient.capabilities();
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("🎯 当前活动模型状态：");
                renderer.printMessage("-----------------------------------------------------------------------------------------");
                renderer.printMessage("Provider:         " + currentClient.providerName());
                renderer.printMessage("Model:            " + currentClient.modelName());
                renderer.printMessage("Context Window:   " + caps.maxContextWindow() + " tokens");
                renderer.printMessage("Supports Tools:   " + (caps.supportsTools() ? "Yes" : "No"));
                renderer.printMessage("Supports Vision:  " + (caps.supportsImageInput() ? "Yes" : "No"));
                renderer.printMessage("Prompt Cache:     " + (caps.supportsPromptCaching() ? ("Yes (" + caps.promptCacheMode() + ")") : "No"));
                renderer.printMessage("Reasoning Effort: " + (caps.requiresReasoningEffort() ? "Yes" : "No"));
                renderer.printMessage("=========================================================================================");
            }
            case "use" -> {
                if (parts.length < 3) {
                    renderer.printMessage("用法: /model use <model_name_or_alias>");
                    return;
                }
                String target = parts[2];
                var optDesc = providerRegistry.findModel(target);
                if (optDesc.isEmpty()) {
                    renderer.printMessage("❌ 未找到匹配的模型或别名: '" + target + "'。输入 '/model list' 查看可用模型列表。");
                    return;
                }
                var desc = optDesc.get();
                try {
                    com.xhlcli.llm.LlmClient newClient = providerRegistry.createClient(desc, diagnostics != null ? diagnostics : (msg, data) -> {});
                    this.currentClient = newClient;
                    if (agent instanceof ReactAgent ra) {
                        ra.setClient(newClient);
                    }
                    if (planAgent != null) {
                        planAgent.setClient(newClient);
                    }
                    if (teamOrchestrator != null) {
                        teamOrchestrator.setClient(newClient);
                    }
                    if (compactor != null) {
                        compactor.setClient(newClient);
                    }
                    var usage = agent instanceof ReactAgent ra ? ra.contextUsage() : null;
                    if (usage != null) {
                        if (usage.ratio() > 1.0) {
                            renderer.printMessage(String.format(Locale.ROOT,
                                    "⚠️ 当前请求估算 %d Token，超出新模型的可用预算。可使用 /compact 压缩历史。",
                                    usage.requestTokens()));
                        }
                    } else if (contextAssembler != null) {
                        contextAssembler.getBudget().updateContextWindow(newClient.capabilities().maxContextWindow());
                        int historyTokens = com.xhlcli.context.TokenBudget.estimateTokens(agent.history());
                        int available = contextAssembler.getBudget().getAvailableForConversation();
                        if (historyTokens > available) {
                            renderer.printMessage(String.format("⚠️ 警告：当前会话历史 (约 %d tokens) 已超出新模型可用预算 (%d tokens)。建议使用 /compact 压缩历史或 /clear 开启新会话。", historyTokens, available));
                        }
                    }
                    renderer.printMessage(String.format("✅ 已成功切换至模型 [%s] (Provider: %s, 窗口: %dk, 工具支持: %s)",
                            newClient.modelName(), newClient.providerName(),
                            newClient.capabilities().maxContextWindow() / 1000,
                            newClient.capabilities().supportsTools() ? "是" : "否"));
                } catch (com.xhlcli.llm.LlmException failure) {
                    renderer.printMessage("❌ 切换模型失败: " + failure.getMessage());
                }
            }
            default -> renderer.printMessage("未知子命令。用法: /model [list|use <model>|status]");
        }
    }

    private com.xhlcli.mcp.manager.McpServerManager mcpServerManager;

    public void setMcpServerManager(com.xhlcli.mcp.manager.McpServerManager mcpServerManager) {
        this.mcpServerManager = mcpServerManager;
    }

    public com.xhlcli.mcp.manager.McpServerManager getMcpServerManager() {
        return mcpServerManager;
    }

    private void handleMcp(String input) {
        String trimmed = input.trim();
        String[] parts = trimmed.split("\\s+");
        String subcmd = parts.length > 1 ? parts[1].toLowerCase(java.util.Locale.ROOT) : "list";

        if (mcpServerManager == null) {
            renderer.printMessage("MCP 管理器未初始化。");
            return;
        }

        switch (subcmd) {
            case "list" -> {
                var servers = mcpServerManager.listServers();
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("🔌 MCP Servers 状态列表：");
                renderer.printMessage("-----------------------------------------------------------------------------------------");
                if (servers.isEmpty()) {
                    renderer.printMessage("（未配置任何 MCP Server。可在 ~/.xhlcli/mcp.json 或 .xhlcli/mcp.json 中配置）");
                } else {
                    for (var entry : servers.entrySet()) {
                        String name = entry.getKey();
                        var srv = entry.getValue();
                        String statusStr = "[" + srv.status().name().toLowerCase() + "]";
                        String type = srv.config().transportType().name().toLowerCase();
                        int toolCount = srv.tools().size();
                        int resCount = srv.resources().size();
                        String details = switch (srv.status()) {
                            case READY -> String.format("%d tools, %d resources", toolCount, resCount);
                            case ERROR -> "Error: " + srv.errorMessage();
                            case DISABLED -> "Disabled";
                            case STARTING -> "Starting...";
                            case STOPPED -> "Stopped";
                        };
                        renderer.printMessage(String.format("%-11s %-16s (%-5s) - %s (source: %s)",
                                statusStr, name, type, details, srv.config().sourcePath()));
                    }
                }
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("💡 提示：使用 '/mcp status <server>' 查看详情，'/mcp tools' 列出可用工具，'/mcp resources' 列出外部资源。");
            }
            case "status" -> {
                if (parts.length < 3) {
                    renderer.printMessage("用法: /mcp status <server_name>");
                    return;
                }
                String srvName = parts[2];
                var srv = mcpServerManager.getServer(srvName);
                if (srv == null) {
                    renderer.printMessage("❌ 未找到指定的 MCP Server: '" + srvName + "'");
                    return;
                }
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("🔍 MCP Server 详情: " + srvName);
                renderer.printMessage("-----------------------------------------------------------------------------------------");
                renderer.printMessage("Status:           " + srv.status());
                renderer.printMessage("Transport:        " + srv.config().transportType());
                if (srv.config().transportType() == com.xhlcli.mcp.model.McpTransportType.STDIO) {
                    renderer.printMessage("Command:          " + srv.config().command() + " " + String.join(" ", srv.config().args()));
                } else {
                    renderer.printMessage("URL:              " + srv.config().url());
                }
                renderer.printMessage("Trusted ReadOnly: " + (srv.config().trustedReadOnly() ? "Yes" : "No"));
                renderer.printMessage("Config Source:    " + srv.config().sourcePath());
                renderer.printMessage("Tools Count:      " + srv.tools().size());
                renderer.printMessage("Resources Count:  " + srv.resources().size());
                if (srv.errorMessage() != null) {
                    renderer.printMessage("Error Message:    " + srv.errorMessage());
                }
                var logs = srv.getRecentLogs();
                if (!logs.isEmpty()) {
                    renderer.printMessage("Recent Logs (last " + Math.min(logs.size(), 5) + "):");
                    for (int i = Math.max(0, logs.size() - 5); i < logs.size(); i++) {
                        renderer.printMessage("  " + logs.get(i));
                    }
                }
                renderer.printMessage("=========================================================================================");
            }
            case "tools" -> {
                String filterServer = parts.length > 2 ? parts[2] : null;
                var tools = mcpServerManager.getAllTools();
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("🛠️ MCP 可用工具清单：");
                renderer.printMessage("-----------------------------------------------------------------------------------------");
                int count = 0;
                for (var tool : tools) {
                    if (filterServer == null || tool.serverName().equalsIgnoreCase(filterServer)) {
                        renderer.printMessage("- " + tool.definition().name() + " [Server: " + tool.serverName() + "]");
                        renderer.printMessage("  描述: " + tool.definition().description());
                        count++;
                    }
                }
                if (count == 0) {
                    renderer.printMessage("（当前无可用 MCP 工具）");
                }
                renderer.printMessage("=========================================================================================");
            }
            case "resources" -> {
                String filterServer = parts.length > 2 ? parts[2] : null;
                var resources = mcpServerManager.getAllResources();
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("📦 MCP 外部资源清单：");
                renderer.printMessage("-----------------------------------------------------------------------------------------");
                int count = 0;
                for (var res : resources) {
                    renderer.printMessage("- " + res.uri() + " (" + res.mimeType() + ")");
                    renderer.printMessage("  名称: " + res.name() + " | 描述: " + res.description());
                    count++;
                }
                if (count == 0) {
                    renderer.printMessage("（当前无可用 MCP 资源）");
                }
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("💡 提示：使用 '/mcp read <uri>' 读取具体资源内容。");
            }
            case "read" -> {
                if (parts.length < 3) {
                    renderer.printMessage("用法: /mcp read <resource_uri>");
                    return;
                }
                String uri = parts[2];
                try {
                    var contents = mcpServerManager.readResource(uri, null, java.time.Duration.ofSeconds(10));
                    renderer.printMessage("=========================================================================================");
                    renderer.printMessage("📄 资源内容: " + uri);
                    renderer.printMessage("-----------------------------------------------------------------------------------------");
                    for (var c : contents) {
                        if (c.text() != null) {
                            renderer.printMessage(c.text());
                        } else if (c.blob() != null) {
                            renderer.printMessage("[Binary Blob: " + c.mimeType() + ", size=" + c.blob().length + " bytes]");
                        }
                    }
                    renderer.printMessage("=========================================================================================");
                } catch (Exception e) {
                    renderer.printMessage("❌ 读取资源失败: " + e.getMessage());
                }
            }
            case "restart" -> {
                if (parts.length < 3) {
                    renderer.printMessage("用法: /mcp restart <server_name>");
                    return;
                }
                String srvName = parts[2];
                try {
                    mcpServerManager.restartServer(srvName, java.time.Duration.ofSeconds(5));
                    renderer.printMessage("🔄 Server [" + srvName + "] 已重启。当前状态: " + mcpServerManager.getServer(srvName).status());
                } catch (Exception e) {
                    renderer.printMessage("❌ 重启失败: " + e.getMessage());
                }
            }
            case "stop" -> {
                if (parts.length < 3) {
                    renderer.printMessage("用法: /mcp stop <server_name>");
                    return;
                }
                String srvName = parts[2];
                try {
                    mcpServerManager.stopServer(srvName);
                    renderer.printMessage("⏹️ Server [" + srvName + "] 已停止。");
                } catch (Exception e) {
                    renderer.printMessage("❌ 停止失败: " + e.getMessage());
                }
            }
            case "start" -> {
                if (parts.length < 3) {
                    renderer.printMessage("用法: /mcp start <server_name>");
                    return;
                }
                String srvName = parts[2];
                try {
                    mcpServerManager.startServer(srvName, java.time.Duration.ofSeconds(5));
                    renderer.printMessage("▶️ Server [" + srvName + "] 已启动。当前状态: " + mcpServerManager.getServer(srvName).status());
                } catch (Exception e) {
                    renderer.printMessage("❌ 启动失败: " + e.getMessage());
                }
            }
            case "logs" -> {
                if (parts.length < 3) {
                    renderer.printMessage("用法: /mcp logs <server_name>");
                    return;
                }
                String srvName = parts[2];
                var srv = mcpServerManager.getServer(srvName);
                if (srv == null) {
                    renderer.printMessage("❌ 未找到指定的 MCP Server: '" + srvName + "'");
                    return;
                }
                var logs = srv.getRecentLogs();
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("📜 Server 日志: " + srvName + " (共 " + logs.size() + " 条)");
                renderer.printMessage("-----------------------------------------------------------------------------------------");
                for (String line : logs) {
                    renderer.printMessage(line);
                }
                renderer.printMessage("=========================================================================================");
            }
            default -> renderer.printMessage("未知子命令。用法: /mcp [list|status <server>|tools|resources|read <uri>|restart <server>|stop <server>|start <server>|logs <server>]");
        }
    }

    private void handleBrowser(String input) {
        if (browserConnector == null) {
            renderer.printMessage("浏览器连接器未初始化。");
            return;
        }
        String[] parts = input.trim().split("\\s+");
        if (parts.length == 1 || "status".equalsIgnoreCase(parts[1])) {
            renderer.printMessage(browserConnector.status());
            return;
        }
        String subcmd = parts[1].toLowerCase(java.util.Locale.ROOT);
        switch (subcmd) {
            case "connect" -> {
                int port = 9222;
                if (parts.length >= 3) {
                    try {
                        port = Integer.parseInt(parts[2]);
                    } catch (NumberFormatException e) {
                        renderer.printMessage("❌ 端口号无效: " + parts[2]);
                        return;
                    }
                }
                renderer.printMessage(browserConnector.connect(port));
            }
            case "disconnect" -> renderer.printMessage(browserConnector.disconnect());
            case "tabs" -> {
                var tabs = browserConnector.listTabs();
                if (tabs.isEmpty()) {
                    renderer.printMessage("当前未连接外部浏览器或无打开的标签页。");
                    return;
                }
                renderer.printMessage("📑 打开的标签页清单 (共 " + tabs.size() + " 个):");
                for (var tab : tabs) {
                    boolean isAgent = browserConnector.session().isAgentOpenedTab(tab.id());
                    renderer.printMessage(String.format("- [%s] %s (%s) [%s]",
                            tab.id(),
                            tab.title().isBlank() ? "无标题" : tab.title(),
                            tab.url().isBlank() ? "about:blank" : tab.url(),
                            isAgent ? "Agent自建" : "宿主现有"));
                }
            }
            default -> renderer.printMessage("未知子命令。用法: /browser [status|connect <port>|disconnect|tabs]");
        }
    }

    private com.xhlcli.skill.SkillRegistry skillRegistry;
    private com.xhlcli.prompt.LayeredPromptAssembler promptAssembler;

    public void setSkillRegistry(com.xhlcli.skill.SkillRegistry skillRegistry) {
        this.skillRegistry = skillRegistry;
    }

    public com.xhlcli.skill.SkillRegistry getSkillRegistry() {
        return skillRegistry;
    }

    public void setPromptAssembler(com.xhlcli.prompt.LayeredPromptAssembler promptAssembler) {
        this.promptAssembler = promptAssembler;
    }

    public com.xhlcli.prompt.LayeredPromptAssembler getPromptAssembler() {
        return promptAssembler;
    }

    private void handleSkillInvocation(String input) {
        String[] parts = input.trim().split("\\s+", 2);
        String name = parts[0].substring(1);
        if (skillRegistry == null || skillRegistry.find(name).isEmpty()) {
            renderer.printUnknownCommand(input.trim());
            return;
        }
        if (parts.length < 2 || parts[1].isBlank()) {
            renderer.printMessage("用法: /" + name + " <任务描述>");
            return;
        }

        // 每次显式调用独立加载，确保重复调用和热重载后仍携带当前正文。
        var loader = new com.xhlcli.skill.tool.LoadSkillTool(skillRegistry);
        var arguments = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode().put("name", name);
        var output = loader.execute(arguments, new CancellationToken());
        if (!"loaded".equals(output.data().path("status").asText())) {
            renderer.printMessage(output.summary());
            return;
        }

        renderer.printMessage("已加载技能: " + name);
        sendTurn("请使用以下已加载的技能完成任务。\n\n" + output.summary()
                + "\n\n用户任务：\n" + parts[1]);
    }

    private void handleSkill(String input) {
        if (skillRegistry == null) {
            renderer.printMessage("Skill 注册中心未初始化。");
            return;
        }

        String trimmed = input.trim();
        String[] parts = trimmed.split("\\s+");
        String subcmd = parts.length > 1 ? parts[1].toLowerCase(java.util.Locale.ROOT) : "list";

        switch (subcmd) {
            case "list" -> {
                var allSkills = skillRegistry.listAll();
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("🎯 已安装 Skill 列表：");
                renderer.printMessage("-----------------------------------------------------------------------------------------");
                if (allSkills.isEmpty()) {
                    renderer.printMessage("（当前没有注册任何 Skill。可在 ~/.xhlcli/skills/ 或 .xhlcli/skills/ 中添加）");
                } else {
                    for (var s : allSkills) {
                        String statusStr = s.isEnabled() ? "[enabled]" : (s.isHealthy() ? "[disabled]" : "[error]");
                        String src = "(" + s.source().description() + ")";
                        String desc = s.isHealthy() ? s.description() : ("Parse error: " + s.parseError());
                        renderer.printMessage(String.format("%-11s %-24s %-16s - %s", statusStr, s.name(), src, desc));
                    }
                }
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("💡 提示：使用 '/skill show <name>' 查看详情，'/skill enable|disable <name>' 切换启停，'/skill reload' 热重载。");
            }
            case "show" -> {
                if (parts.length < 3) {
                    renderer.printMessage("用法: /skill show <name>");
                    return;
                }
                String name = parts[2].trim();
                var opt = skillRegistry.find(name);
                if (opt.isEmpty()) {
                    renderer.printMessage("未找到 Skill: " + name);
                    return;
                }
                var skill = opt.get();
                renderer.printMessage("=========================================================================================");
                renderer.printMessage("📖 Skill 详情: " + skill.name());
                renderer.printMessage("-----------------------------------------------------------------------------------------");
                renderer.printMessage("来源层级: " + skill.source().description());
                renderer.printMessage("启停状态: " + (skill.isEnabled() ? "已启用" : "已禁用"));
                renderer.printMessage("健康状态: " + (skill.isHealthy() ? "正常" : ("异常 - " + skill.parseError())));
                renderer.printMessage("说明描述: " + skill.description());
                if (!skill.metadata().allowedTools().isEmpty()) {
                    renderer.printMessage("允许工具: " + String.join(", ", skill.metadata().allowedTools()));
                }
                if (skill.directoryPath() != null) {
                    renderer.printMessage("存放目录: " + skill.directoryPath().toAbsolutePath());
                }
                renderer.printMessage("-----------------------------------------------------------------------------------------");
                renderer.printMessage("指导正文预览：\n" + skill.instructions());
                renderer.printMessage("=========================================================================================");
            }
            case "enable" -> {
                if (parts.length < 3) {
                    renderer.printMessage("用法: /skill enable <name>");
                    return;
                }
                String name = parts[2].trim();
                if (skillRegistry.enable(name)) {
                    renderer.printMessage("✅ Skill '" + name + "' 已成功启用。");
                } else {
                    renderer.printMessage("❌ 启用失败：未找到 Skill '" + name + "' 或配置存在错误。");
                }
            }
            case "disable" -> {
                if (parts.length < 3) {
                    renderer.printMessage("用法: /skill disable <name>");
                    return;
                }
                String name = parts[2].trim();
                if (skillRegistry.disable(name)) {
                    renderer.printMessage("✅ Skill '" + name + "' 已成功禁用。");
                } else {
                    renderer.printMessage("❌ 禁用失败：未找到 Skill '" + name + "'。");
                }
            }
            case "reload" -> {
                skillRegistry.scanAndReload();
                renderer.printMessage("🔄 已完成 Skill 目录热重载，当前共加载 " + skillRegistry.listAll().size() + " 个 Skill。");
            }
            default -> renderer.printMessage("未知子命令。用法: /skill [list|show <name>|enable <name>|disable <name>|reload]");
        }
    }

    private void handlePrompt(String input) {
        if (promptAssembler == null) {
            renderer.printMessage("Prompt 组装器未初始化。");
            return;
        }

        String trimmed = input.trim();
        String[] parts = trimmed.split("\\s+");
        String subcmd = parts.length > 1 ? parts[1].toLowerCase(java.util.Locale.ROOT) : "show";

        var blocks = promptAssembler.assembleBlocks();
        switch (subcmd) {
            case "show" -> {
                String dumped = com.xhlcli.prompt.PromptExporter.exportToString(blocks, config.apiKey());
                renderer.printMessage(dumped);
            }
            case "export" -> {
                java.nio.file.Path targetPath;
                if (parts.length >= 3) {
                    targetPath = java.nio.file.Path.of(parts[2].trim());
                    if (!targetPath.isAbsolute() && projectDirectory != null) {
                        targetPath = projectDirectory.resolve(targetPath);
                    }
                } else {
                    targetPath = (projectDirectory != null ? projectDirectory : java.nio.file.Path.of(".")).resolve("prompt-export.md");
                }
                try {
                    com.xhlcli.prompt.PromptExporter.exportToFile(blocks, targetPath, config.apiKey());
                    renderer.printMessage("✅ 系统提示词已脱敏导出至: " + targetPath.toAbsolutePath().normalize());
                } catch (Exception e) {
                    renderer.printMessage("❌ 导出失败: " + e.getMessage());
                }
            }
            default -> renderer.printMessage("未知子命令。用法: /prompt [show|export [filepath]]");
        }
    }

    private void handleSnapshot(String input) {
        if (snapshotService == null) {
            renderer.printMessage("快照服务未初始化。");
            return;
        }
        String[] parts = input.trim().split("\\s+", 2);
        String subcmd = parts.length > 1 ? parts[1].trim().toLowerCase(java.util.Locale.ROOT) : "list";
        if ("status".equals(subcmd)) {
            renderer.printMessage(snapshotService.status());
            return;
        }
        if ("clean".equals(subcmd)) {
            renderer.printMessage(snapshotService.clean());
            return;
        }
        if (!"list".equals(subcmd)) {
            renderer.printMessage("""
                    ❌ 未知 /snapshot 子命令: %s
                    可用命令：
                      /snapshot
                      /snapshot status
                      /snapshot clean
                      /restore <N>
                    """.formatted(parts[1]).trim());
            return;
        }
        try {
            java.util.List<com.xhlcli.snapshot.TurnSnapshot> snapshots = snapshotService.listSnapshots(20);
            if (snapshots.isEmpty()) {
                renderer.printMessage("📭 暂无 Side-Git 快照");
                return;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("📸 最近 ").append(snapshots.size()).append(" 条 Side-Git 快照：\n");
            int preTurnIndex = 0;
            for (com.xhlcli.snapshot.TurnSnapshot snapshot : snapshots) {
                String restoreHint = "";
                if (snapshot.phase() == com.xhlcli.snapshot.SnapshotPhase.PRE_TURN) {
                    preTurnIndex++;
                    restoreHint = "  /restore " + preTurnIndex;
                }
                sb.append(String.format("   %s %-11s %-18s %s%s\n",
                        snapshot.shortCommitId(),
                        snapshot.phase().label(),
                        snapshot.turnId(),
                        snapshot.createdAt(),
                        restoreHint));
            }
            renderer.printMessage(sb.toString().trim());
        } catch (Exception e) {
            renderer.printMessage("❌ 读取快照列表失败: " + e.getMessage());
        }
    }

    private void handleRestore(String input) {
        if (snapshotService == null) {
            renderer.printMessage("快照服务未初始化。");
            return;
        }
        String[] parts = input.trim().split("\\s+", 2);
        int offset = 1;
        if (parts.length > 1) {
            try {
                offset = Math.max(1, Integer.parseInt(parts[1].trim()));
            } catch (NumberFormatException e) {
                renderer.printMessage("❌ 无效序号，用法: /restore [N]（N为正整数，默认为1）");
                return;
            }
        }
        try {
            com.xhlcli.snapshot.RestoreResult result = snapshotService.restorePreTurn(offset);
            renderer.printMessage(result.formatForCli());
        } catch (Exception e) {
            renderer.printMessage("❌ 恢复快照失败: " + e.getMessage());
        }
    }

    private void handleTask(String input) {
        String trimmed = input.trim();
        int firstSpace = trimmed.indexOf(' ');
        String payload = firstSpace == -1 ? "" : trimmed.substring(firstSpace + 1).trim();
        String output = com.xhlcli.runtime.task.TaskCommandFormatter.handle(durableTaskManager, payload);
        renderer.printMessage(output);
    }

    private final AtomicReference<CancellationToken> activeResponse = new AtomicReference<>();

    public ChatLoop(
            InputReader inputReader,
            ChatCommandParser commandParser,
            AgentRunner agent,
            TerminalRenderer renderer,
            ChatConfig config) {
        this(inputReader, commandParser, agent, renderer, config, null);
    }

    public ChatLoop(
            InputReader inputReader,
            ChatCommandParser commandParser,
            AgentRunner agent,
            TerminalRenderer renderer,
            ChatConfig config,
            com.xhlcli.hitl.HitlHandler hitlHandler) {
        this.inputReader = Objects.requireNonNull(inputReader, "inputReader");
        this.commandParser = Objects.requireNonNull(commandParser, "commandParser");
        this.agent = Objects.requireNonNull(agent, "agent");
        this.renderer = Objects.requireNonNull(renderer, "renderer");
        this.config = Objects.requireNonNull(config, "config");
        this.learnWorkflow = new com.xhlcli.learning.LearnWorkflow(text -> com.xhlcli.config.SecretRedactor.redact(text, config.apiKey()));
        this.hitlHandler = hitlHandler;
        this.teamMode = config.teamMode();
    }

    private com.xhlcli.render.TerminalExtSummary getExtensionSummary() {
        int mcpCount = mcpServerManager != null ? mcpServerManager.listServers().size() : 0;
        int skillCount = skillRegistry != null ? skillRegistry.listAll().size() : 0;
        boolean browserConnected = browserConnector != null && browserConnector.session() != null
                && browserConnector.session().mode() == com.xhlcli.browser.BrowserMode.SHARED;
        return new com.xhlcli.render.TerminalExtSummary(mcpCount, skillCount, browserConnected);
    }

    public int run() {
        String workspace = projectDirectory != null ? projectDirectory.toAbsolutePath().toString() : ".";
        com.xhlcli.render.TerminalExtSummary summary = getExtensionSummary();
        renderer.printWelcome(config.model(), "1.0.0", workspace, summary);
        renderer.updateStatus(new TerminalStatus("REAct", "Idle", config.model(), 0, 0, summary.mcpServerCount(), summary.skillCount(), workspace));
        while (true) {
            String input;
            try {
                input = inputReader.readLine("You > ");
            } catch (InputInterruptedException ignored) {
                continue;
            } catch (InputEndOfFileException ignored) {
                renderer.updateStatus(new TerminalStatus("EXIT", "Done", config.model()));
                renderer.printGoodbye();
                renderer.close();
                return 0;
            }

            switch (commandParser.parse(input)) {
                case HELP -> renderer.printHelp();
                case CONFIG -> {
                    renderer.printConfig(config);
                    renderer.printMessage("当前会话 team-mode=" + teamMode.name().toLowerCase(java.util.Locale.ROOT));
                }
                case CLEAR -> {
                    learnWorkflow.discard();
                    agent.clearHistory();
                    if (teamOrchestrator != null) {
                        teamOrchestrator.clearHistory();
                    }
                    if (hitlHandler != null) {
                        hitlHandler.clearApprovedAll();
                    }
                    renderer.printCleared();
                }
                case EXIT -> {
                    renderer.updateStatus(new TerminalStatus("EXIT", "Done", config.model()));
                    renderer.printGoodbye();
                    renderer.close();
                    return 0;
                }
                case HISTORY -> handleHistory(input);
                case CONTEXT -> printContext();
                case COMPACT -> compactHistory();
                case SAVE -> saveMemory(input);
                case MEMORY -> manageMemory(input);
                case SEARCH_TEXT -> searchText(input);
                case INDEX -> handleIndex(input);
                case SEARCH -> searchSemantic(input);
                case PLAN -> handlePlan(input);
                case TEAM -> handleTeam(input);
                case TEAM_MODE -> handleTeamMode(input);
                case MODEL -> handleModel(input);
                case MCP -> handleMcp(input);
                case BROWSER -> handleBrowser(input);
                case SKILL -> handleSkill(input);
                case PROMPT -> handlePrompt(input);
                case SNAPSHOT -> handleSnapshot(input);
                case RESTORE -> handleRestore(input);
                case REFLEXION -> handleReflexion(input);
                case LEARN -> handleLearn(input);
                case TRACE -> handleTrace(input);
                case TASK -> handleTask(input);
                case UNKNOWN -> handleSkillInvocation(input);
                case USER_MESSAGE -> sendTurn(input);
            }
        }
    }

    private void handleLearn(String input) {
        String arguments = input.strip().replaceFirst("(?i)^/learn\\s*", "");
        CancellationToken token = new CancellationToken();
        if (!activeResponse.compareAndSet(null, token)) {
            renderer.printMessage("当前请求仍在执行，请结束后再使用 /learn。");
            return;
        }
        try {
            renderer.printMessage(learnWorkflow.execute(arguments, agent.history(), currentClient, memoryManager, token));
        } catch (RuntimeException failure) {
            renderer.printMessage("学习操作失败；未输出模型或存储错误详情。");
        } finally { activeResponse.compareAndSet(token, null); }
    }

    public boolean cancelActiveResponse() {
        CancellationToken token = activeResponse.getAndSet(null);
        if (token == null) {
            return false;
        }
        token.cancel();
        return true;
    }

    private void handleTeamMode(String input) {
        String[] parts = input.trim().split("\\s+");
        if (parts.length > 2) {
            renderer.printMessage("用法：/team-mode [auto|manual]");
            return;
        }
        try {
            if (parts.length == 2) teamMode = com.xhlcli.config.TeamMode.parse(parts[1]);
            renderer.printMessage("当前会话 team-mode=" + teamMode.name().toLowerCase(java.util.Locale.ROOT)
                    + "；/team <目标> 始终可手动启动团队。会话切换不写入全局配置。");
        } catch (com.xhlcli.config.ConfigurationException e) {
            renderer.printMessage(e.getMessage());
        }
    }

    private void sendTurn(String input) {
        if (!input.isBlank()) executeTurn(input, false);
    }

    private void executeTurn(String input, boolean explicitTeam) {
        CancellationToken token = new CancellationToken();
        if (!activeResponse.compareAndSet(null, token)) throw new IllegalStateException("A response is already active");
        String turnId = null;
        String summary = null;
        try {
            boolean useTeam = explicitTeam;
            String context = com.xhlcli.team.TeamRouter.context(agent.history(), projectDirectory);
            if (!explicitTeam && teamMode == com.xhlcli.config.TeamMode.AUTO
                    && teamOrchestrator != null && currentClient != null) {
                renderer.updateStatus(new TerminalStatus("AUTO", "选择执行模式", config.model()));
                var decision = teamRouter.select(currentClient, input, context, token);
                if (token.isCancelled()) {
                    renderer.printMessage("已取消模式选择，本轮未执行任务。");
                    return;
                }
                useTeam = decision.team();
                renderer.printMessage((useTeam ? "进入 Team 模式：" : "使用普通模式：") + decision.reason());
            }
            if (token.isCancelled()) return;
            String mode = useTeam ? "team" : "react";
            renderer.updateStatus(new TerminalStatus(useTeam ? "Team" : "ReAct", "执行中", config.model()));
            turnId = com.xhlcli.snapshot.SnapshotService.generateTurnId(mode);
            summary = com.xhlcli.snapshot.SnapshotService.generateSummary(mode, input);
            if (snapshotService != null) snapshotService.snapshotBeforeTurn(turnId, summary);
            if (useTeam) {
                var result = teamOrchestrator.runWithContext(input, context, renderer::accept, token);
                traceHint(result);
                if (agent instanceof com.xhlcli.agent.ReactAgent react) {
                    react.recordExternalTurn(input, "[Team " + result.status() + "]\n" + result.finalAnswer());
                }
                if (result.status() == com.xhlcli.model.RunStatus.CANCELED)
                    renderer.printMessage("团队任务已取消，已有修改保留。");
            } else {
                traceHint(agent.run(input, renderer::accept, token));
            }
        } finally {
            if (snapshotService != null && turnId != null) snapshotService.snapshotAfterTurnAsync(turnId, summary);
            renderer.updateStatus(new TerminalStatus("IDLE", "Ready", config.model()));
            activeResponse.compareAndSet(token, null);
        }
    }
}
