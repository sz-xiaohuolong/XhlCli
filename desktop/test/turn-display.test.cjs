const {test}=require('node:test');
const assert=require('node:assert/strict');
const display=import('../src/turn-display.mjs');

test('审批只能响应当前等待中的工具，不复用旧请求、不代替计划',async()=>{
  const {pendingApproval}=await display;
  const request={type:'approval.request',data:{id:'a',request:{toolName:'execute_command'}}};
  const turn={status:'approval',events:[request]};
  assert.equal(pendingApproval(turn).id,'a');
  for(const status of ['running','completed','canceling','plan_review','interrupted'])assert.equal(pendingApproval({...turn,status}),null);
  for(const type of ['approval.resolved','approval.automatic'])assert.equal(pendingApproval({...turn,events:[request,{type,data:{id:'a'}}]}),null);
  assert.equal(pendingApproval({...turn,events:[request,{type:'approval.request',data:{id:'p',request:{toolName:'plan.execute'}}}]}),null);
});

test('工具合并不跨越失败、正文、计划或仍在执行的操作',async()=>{
  const {groupTools,toolSummary}=await display;
  const ok={type:'tool',call:{name:'read_file'},result:{status:'SUCCESS'}};
  for(const boundary of [{type:'text'},{type:'plan'},{type:'tool'},{...ok,result:{status:'ERROR'}}]){
    const groups=groupTools([ok,ok,boundary,ok]);
    assert.equal(groups.length,3);assert.equal(groups[1],boundary);
    assert.equal(toolSummary(groups[0].items),'读取 2 次');
    assert.deepEqual(groups[2].items,[ok]);
  }
});

test('文件跳转只允许唯一匹配，包括根目录同名与子目录同名',async()=>{
  const {fileIndex}=await display;
  for(const paths of [['a.ts','src/a.ts','src/b.ts'],['src/a.ts','a.ts','src/b.ts']]){
    const index=fileIndex(paths.map(path=>({path})));
    assert.equal(index.get('a.ts'),null); assert.equal(index.get('./a.ts'),'a.ts');
    assert.equal(index.get('src/a.ts'),'src/a.ts');assert.equal(index.get('b.ts'),'src/b.ts');
    assert.equal(index.get('../b.ts'),undefined);
  }
});

test('行数排除文件头；二进制和截断不能冒充无改动',async()=>{
  const {diffStats,hasChanges}=await display;
  const file={diff:'--- a/a\n+++ b/a\n@@ -1 +1,2 @@\n-x\n+y\n+z\n'};
  assert.deepEqual(diffStats([file]),{added:2,removed:1});
  for(const diff of ['', 'Binary files differ',file.diff+'差异过长，已截断显示。'])assert.equal(diffStats([file,{diff}]),null);
  assert.equal(hasChanges({before:'a',after:'b'}),true);
  assert.equal(hasChanges({before:'a',after:'b',changeCount:0}),false);
});
