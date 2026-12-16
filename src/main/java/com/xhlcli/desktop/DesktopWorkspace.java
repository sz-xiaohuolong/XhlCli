package com.xhlcli.desktop;

import com.xhlcli.mcp.config.McpConfigLoader;
import com.xhlcli.mcp.manager.McpServerManager;
import com.xhlcli.skill.SkillRegistry;
import com.xhlcli.tool.ToolRegistry;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** 工作目录共享的扩展状态；跨轮次保留启停状态，应用退出时释放连接。 */
final class DesktopWorkspace implements AutoCloseable {
    final SkillRegistry skills;
    private final Path home,workspace;
    private final DesktopConfig config;
    private McpServerManager mcp;
    private com.xhlcli.reflexion.AsyncReflexionEngine reflexion;
    private boolean ownsReflexion;
    private final java.util.Set<com.xhlcli.reflexion.AsyncReflexionEngine> activeReflexion = new java.util.HashSet<>();
    synchronized com.xhlcli.reflexion.AsyncReflexionEngine reflexion() throws Exception {
        if (reflexion == null) {
            reflexion = new com.xhlcli.reflexion.AsyncReflexionEngine(workspace,
                    com.xhlcli.reflexion.ReflexionSettings.fromEnvironment(config.environment(workspace)),
                    () -> { throw new IllegalStateException("本地管理命令不调用模型"); });
            ownsReflexion = true;
        }
        return reflexion;
    }
    synchronized void setReflexion(com.xhlcli.reflexion.AsyncReflexionEngine engine) {
        if (ownsReflexion && reflexion != null) {
            reflexion.close();
            ownsReflexion = false;
        }
        activeReflexion.add(engine);
        reflexion = engine;
    }
    DesktopWorkspace(Path home,Path workspace,DesktopConfig config) {
        this.home=home;this.workspace=workspace;this.config=config;
        skills=DesktopSkills.registry(home,workspace);
        skills.scanAndReload();
    }
    synchronized void releaseReflexion(com.xhlcli.reflexion.AsyncReflexionEngine engine) {
        activeReflexion.remove(engine);
        if (reflexion == engine) {
            reflexion = activeReflexion.stream().findFirst().orElse(null);
            ownsReflexion = false;
        }
    }
    boolean awaitReflexion(java.time.Duration timeout) {
        java.util.List<com.xhlcli.reflexion.AsyncReflexionEngine> engines;
        synchronized (this) { engines = java.util.List.copyOf(activeReflexion); }
        long deadline = System.nanoTime() + timeout.toNanos();
        for (var engine : engines) if (!engine.awaitIdle(java.time.Duration.ofNanos(Math.max(0, deadline - System.nanoTime())))) return false;
        return true;
    }
    SkillRegistry skillView(){return DesktopSkills.registry(home,workspace);}
    synchronized McpServerManager mcp() throws Exception {
        if(mcp==null) {
            var loaded=new McpConfigLoader(DesktopJson.MAPPER).load(home.resolve(".xhlcli/mcp.json"),workspace.resolve(".xhlcli/mcp.json"),config.environment(workspace));
            mcp=new McpServerManager(new ToolRegistry(List.of()),workspace,DesktopJson.MAPPER);
            mcp.registerServers(loaded);mcp.startAll(Duration.ofSeconds(3));
        }
        return mcp;
    }
    synchronized void reloadMcp() throws Exception {if(mcp!=null)mcp.close();mcp=null;mcp();}
    @Override public synchronized void close(){activeReflexion.forEach(com.xhlcli.reflexion.AsyncReflexionEngine::close);activeReflexion.clear();if(reflexion!=null)reflexion.close();if(mcp!=null)mcp.close();}
}
