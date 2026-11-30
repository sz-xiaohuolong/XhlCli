package com.xhlcli.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MemoryManagerTest {

    @Test
    void testMemoryManagerScopes(@TempDir Path globalDir, @TempDir Path projectDir) {
        MemoryManager manager = new MemoryManager(globalDir, projectDir);
        
        manager.saveGlobal("Global rules", "user");
        manager.saveProject("Project specific config", "user");
        
        List<MemoryEntry> all = manager.loadAll();
        assertEquals(2, all.size());
        
        List<MemoryEntry> searchResult = manager.search("project");
        assertEquals(1, searchResult.size());
        assertEquals("Project specific config", searchResult.get(0).content());
        
        assertTrue(manager.delete(searchResult.get(0).id()));
        assertEquals(1, manager.loadAll().size());
        
        manager.clearAll();
        assertTrue(manager.loadAll().isEmpty());
    }

    @Test
    void deduplicatesWithinScopeWithoutBlockingOtherProjectsOrGlobalUpgrade(@TempDir Path dir) {
        Path globalDir = dir.resolve("global");
        MemoryManager projectA = new MemoryManager(globalDir, dir.resolve("project-a"));
        MemoryManager projectB = new MemoryManager(globalDir, dir.resolve("project-b"));

        assertTrue(projectA.saveProject("测试命令是 mvn test", "user"));
        assertFalse(projectA.saveProject("测试命令是  MVN  test", "user"));

        // 项目 B 与项目 A 物理分文件隔离，保存相同内容不受项目 A 影响
        assertTrue(projectB.saveProject("测试命令是 mvn test", "user"));
        assertEquals(1, projectA.loadAll().size());
        assertEquals(1, projectB.loadAll().size());

        // 同内容可升级保存为 global，且同 scope 重复写入去重
        assertTrue(projectA.saveGlobal("测试命令是 mvn test", "user"));
        assertFalse(projectB.saveGlobal("测试命令是 mvn test", "user"));
        assertEquals(2, projectA.loadAll().size());
        assertEquals(2, projectB.loadAll().size());
    }
}
