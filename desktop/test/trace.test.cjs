const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');

test('trace-utils 正确格式化耗时、Token、状态与占比',async()=>{
  const utils=await import('../src/trace-utils.mjs');
  assert.equal(utils.formatDuration(42),'42ms');
  assert.equal(utils.formatDuration(1420),'1.42s');
  assert.equal(utils.formatDuration(72000),'1m 12s');
  assert.equal(utils.formatDuration(-1),'—');

  assert.equal(utils.formatTokens(3240,186,true),'3,240 in / 186 out');
  assert.equal(utils.formatTokens(0,0,false),'未知');
  assert.equal(utils.formatCompactTokens(3240,186,true),'3.4k tok');
  assert.equal(utils.formatCompactTokens(0,0,false),'未知');

  assert.deepEqual(utils.traceStatusMeta('COMPLETED'),{label:'已完成',tone:'ok'});
  assert.deepEqual(utils.traceStatusMeta('FAILED'),{label:'失败',tone:'err'});
  assert.deepEqual(utils.traceStatusMeta('LIMIT_REACHED'),{label:'达到上限',tone:'warn'});
  assert.equal(utils.approverLabel('hitl'),'人工审批');
  assert.equal(utils.approverLabel('policy'),'策略拦截');

  assert.equal(utils.stepDurationRatio(500,1000),50);
  assert.equal(utils.stepDurationRatio(1,10000),4);
  assert.equal(utils.stepDurationRatio(0,1000),0);
});

test('formatStepCopyText 生成包含四问结构的脱敏文本且诚实标注无显式思考',async()=>{
  const utils=await import('../src/trace-utils.mjs');
  const text=utils.formatStepCopyText({
    runId:'run_123',
    stepNumber:2,
    status:'ERROR',
    durationMs:4120,
    inputTokens:4680,
    outputTokens:312,
    tokensKnown:true,
    context:{messageCount:6,estimatedTokens:4500,usageRatio:0.044,calibrationFactor:1.05,recalledMemoryCount:1,compactionStatus:'NOT_NEEDED'},
    decision:{hasReasoning:false,reasoningContent:'',assistantText:'准备运行单测',toolCalls:[{id:'c1',name:'execute_command',argumentsJson:'{"command":"./mvnw test"}'}]},
    observations:[{toolName:'execute_command',status:'EXECUTION_ERROR',durationMs:4120,approver:'hitl',summary:'exit=1'}],
    nextReaction:'下一轮根据断言失败修复边界条件'
  });
  assert.match(text,/## 1\. 输入上下文构成/);
  assert.match(text,/该模型未返回显式思考内容/);
  assert.match(text,/execute_command/);
  assert.match(text,/人工审批/);
  assert.match(text,/## 4\. 模型看到结果后的下一步/);
});

test('Electron 主进程白名单放行 traces.* 私有 RPC',()=>{
  const source=fs.readFileSync(path.join(__dirname,'../electron/main.cjs'),'utf8');
  for(const method of ['traces.list','traces.get','traces.step','traces.export']){
    assert.ok(source.includes(`'${method}'`),`main.cjs 应允许 ${method}`);
  }
});
