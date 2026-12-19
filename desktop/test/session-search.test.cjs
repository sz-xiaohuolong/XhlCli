const {test}=require('node:test');
const assert=require('node:assert/strict');
const search=import('../src/session-search.mjs');

test('会话搜索按真实活动时间排序，支持标题、项目和归档筛选',async()=>{
  const {searchSessions}=await search;
  const projects=[{id:'a',name:'XhlCLI'},{id:'b',name:'笔记'}];
  const sessions=[
    {id:'1',projectId:'a',title:'旧任务',updatedAt:'2026-12-17T12:00:00Z',pinned:true},
    {id:'2',projectId:'b',title:'搜索 UI',updatedAt:'2026-12-19T12:00:00Z'},
    {id:'3',projectId:'a',title:'搜索框',archived:true,updatedAt:'2026-12-19T13:00:00Z'},
    {id:'4',projectId:'a',title:'近期任务',updatedAt:'2026-12-18T12:00:00Z'},
    {id:'5',projectId:'b',title:'时间未知'}
  ];
  const ids=options=>searchSessions(sessions,projects,options).map(item=>item.id);
  assert.deepEqual(ids(),['2','4','1','5']);
  assert.deepEqual(ids({query:' xhlCLI '}),['4','1']);
  assert.deepEqual(ids({query:'搜索',filter:'all'}),['3','2']);
  assert.deepEqual(ids({filter:'archived'}),['3']);
  assert.deepEqual(ids({filter:'pinned'}),['1']);
  assert.deepEqual(ids({filter:'all',projectId:'a'}),['3','4','1']);
  assert.deepEqual(ids({query:'不存在'}),[]);
  assert.deepEqual(sessions.map(item=>item.id),['1','2','3','4','5']);
});

test('会话时间正确显示分钟、小时、天以及缺失值',async()=>{
  const {sessionAge}=await search;
  const now=Date.parse('2026-12-19T12:00:00Z');
  assert.equal(sessionAge(now-1000,now),'刚刚');
  assert.equal(sessionAge(now-5*60000,now),'5分钟前');
  assert.equal(sessionAge('2026-12-18T17:00:00Z',now),'19小时前');
  assert.equal(sessionAge('2026-12-16T12:00:00Z',now),'3天前');
  assert.equal(sessionAge(undefined,now),'—');
  assert.equal(sessionAge('invalid',now),'—');
});
