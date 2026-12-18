# Phase 21：`/learn` 主动学习验收

对应[需求与验收编号](../prd/phase-21-active-learning.md) · [技术设计](../specs/2026-12-18-phase-21-active-learning-design.md) · [实施计划](../plans/2026-12-18-phase-21-active-learning.md)。

## 2026-12-18 验收结果

| 操作 | 实际结果 |
|---|---|
| `./mvnw -q test` | 904 项中 903 项通过，0 失败，0 错误。未设置 `XHLCLI_HEADROOM_TEST_URL`，跳过 1 项 `HeadroomLiveTest`。 |
| 在 `desktop/` 执行 `npm test` | 36 项通过。命令补全可区分生成预览和无需模型的确认、取消、帮助。 |
| `./mvnw -q package -DskipTests`，再运行 `python3 scripts/learn_acceptance.py` | 通过。三个 CLI 进程、一个 `DesktopMain` 进程，共 10 个本地模拟模型请求。验证项目记忆重启后召回，未选规则和依据未传入后续对话，旧确认在清空或重启后失效，另一项目只收到全局规则。 |
| 在 `desktop/` 执行 `npm run package` | 构建成功。已原地更新 Apple 芯片 Mac 应用，内置 JAR 与验收 JAR 的 SHA-256 一致。未执行 Electron 图形窗口点击测试。 |

初次审查用四个失败断言复现了预览进入后续聊天、理由随规则落盘、命令输出被当作学习材料、符号链接重定向记忆写入的问题。修正后，[学习流程测试](../../src/test/java/com/xhlcli/learning/LearnWorkflowTest.java)和[桌面命令测试](../../src/test/java/com/xhlcli/desktop/DesktopCommandsTest.java)覆盖上述回归。前者还检查取消、错误格式、敏感文本和同一规则不同理由的去重。

## 用户怎么检查

1. 打开一个测试项目，用普通对话告诉 Agent：“以后调整 AtlasWidget 的样式时，只改前端，不动后端接口。”等回答结束。即使这次没有执行错误，也可以继续。
2. 输入 `/learn 修改范围`。检查每条规则是否符合刚才的原意、理由是否有对话依据、保存范围是否为项目。若不合适，用 `/learn cancel` 丢弃。用 `/memory list` 检查没有新增记忆。
3. 重新生成，复制新预览里的保存命令，只选择你认可的编号。核对返回的记忆 ID，再输入 `/memory recall AtlasWidget`，检查召回预览。旧批次的确认命令此时不能生效。
4. 在同一项目新开聊天，提出相关任务。检查实际请求中是否有这条记忆。切到另一个项目重复同样的问题，不应出现项目专属规则。若确实需要跨项目使用，在原会话输入 `/learn --global`，再次核对并确认。
5. 使用 `/memory delete <记忆ID>` 逐条清理测试数据。`/memory clear` 会清空当前项目和全局记忆，不适合只清理这次试用。

## 可重复的自动检查

在仓库根目录执行：

```bash
./mvnw -q test
./mvnw -q package -DskipTests
python3 scripts/learn_acceptance.py
```

[验收脚本](../../scripts/learn_acceptance.py)在独立用户目录里创建两个项目。它只用本机模拟服务替代模型接口，运行真正的 CLI 和桌面 Java 后端，结束时清理临时目录。摘要保存在 `.evidence/verify-xhlcli/learn-e2e/summary.json`。

| 检查位置 | 要排除的误判 |
|---|---|
| 模型请求 | 生成预览时看到了本轮对话和关注点，但不能调用工具；保存时不应再次向模型提问。 |
| `long_term.jsonl` | 预览、取消、无效选择、过期编号、跨会话确认都不能写入。合法确认只写入选中的规则和正确范围。 |
| 新进程的模型请求 | 在另一个进程真正发送的用户参考消息中找到已保存的规则；确认未选中的内容、提炼理由和其他项目的规则没有混入。 |

这套检查能验证记忆是否按预期保存和传递。真实模型提炼的规则是否准确、是否能减少长期重复犯错，需要另做真实任务评测。
