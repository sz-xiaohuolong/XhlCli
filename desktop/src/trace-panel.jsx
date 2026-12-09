import React,{useEffect,useState} from 'react';
import './trace-panel.css';
import {Activity,AlertCircle,ArrowLeft,ChevronLeft,ChevronRight,Copy,Download,LoaderCircle,RefreshCw,X} from 'lucide-react';
import {approverLabel,formatCompactTokens,formatDuration,formatStepCopyText,formatTokens,loadTraceWidth,prettyJson,saveTraceWidth,stepDurationRatio,traceStatusMeta} from './trace-utils.mjs';

const api=window.xhl;
const WIDTH_OPTIONS=[
  {id:'standard',label:'标准'},
  {id:'wide',label:'加宽'},
  {id:'full',label:'全屏'}
];

function cleanError(failure){
  return String(failure?.message||failure||'加载失败').replace(/^Error invoking remote method '[^']+': Error: /,'');
}

export function TracePanel({
  target,
  projectId,
  sessionId,
  onClose,
  notify
}){
  const [widthMode,setWidthMode]=useState(()=>loadTraceWidth());
  const [view,setView]=useState(target?.view==='list'?'list':'detail');
  const [failedOnly,setFailedOnly]=useState(false);
  const [scopeMode,setScopeMode]=useState('project');
  const [runs,setRuns]=useState([]);
  const [listLoading,setListLoading]=useState(false);
  const [detail,setDetail]=useState(null);
  const [detailLoading,setDetailLoading]=useState(false);
  const [stepDetail,setStepDetail]=useState(null);
  const [stepLoading,setStepLoading]=useState(false);
  const [includeRaw,setIncludeRaw]=useState(false);
  const [exporting,setExporting]=useState('');
  const [error,setError]=useState('');

  const selectWidth=mode=>{setWidthMode(mode);saveTraceWidth(mode);};

  const loadList=async(nextFailed=failedOnly,nextScope=scopeMode)=>{
    setListLoading(true);
    setError('');
    try{
      const params={failedOnly:nextFailed,limit:40};
      if(nextScope==='session'&&sessionId)params.sessionId=sessionId;
      else if(projectId)params.projectId=projectId;
      else if(sessionId)params.sessionId=sessionId;
      const result=await api.request('traces.list',params);
      setRuns(Array.isArray(result?.runs)?result.runs:[]);
    }catch(failure){
      setError(cleanError(failure));
    }finally{
      setListLoading(false);
    }
  };

  const loadDetail=async(query)=>{
    setDetailLoading(true);
    setError('');
    setStepDetail(null);
    try{
      const result=await api.request('traces.get',query);
      setDetail(result||{found:false});
    }catch(failure){
      setError(cleanError(failure));
      setDetail(null);
    }finally{
      setDetailLoading(false);
    }
  };

  const loadStep=async(runId,stepNumber,raw=false)=>{
    setStepLoading(true);
    setError('');
    setIncludeRaw(raw);
    try{
      const result=await api.request('traces.step',{runId,stepNumber,includeRaw:raw});
      setStepDetail(result);
      setView('step');
    }catch(failure){
      setError(cleanError(failure));
    }finally{
      setStepLoading(false);
    }
  };

  useEffect(()=>{
    if(!target)return;
    if(target.view==='list'){
      setView('list');
      loadList(failedOnly);
      return;
    }
    setView('detail');
    if(target.runId){
      loadDetail({runId:target.runId});
    }else if(target.turn?.id&&sessionId){
      loadDetail({sessionId,turnId:target.turn.id});
    }else{
      setDetail({found:false});
    }
  },[target?.view,target?.runId,target?.turn?.id,sessionId,projectId]);

  const openRun=runId=>{
    setView('detail');
    loadDetail({runId});
  };

  const handleExport=async format=>{
    const runId=detail?.run?.runId;
    if(!runId||exporting)return;
    setExporting(format);
    setError('');
    try{
      const params={runId,format};
      if(sessionId)params.sessionId=sessionId;
      else if(projectId)params.projectId=projectId;
      const res=await api.request('traces.export',params);
      notify(`已导出脱敏轨迹：${res.relativePath||res.path}`);
    }catch(failure){
      setError(cleanError(failure));
    }finally{
      setExporting('');
    }
  };

  const copyStep=()=>{
    if(!stepDetail)return;
    api.copyText(formatStepCopyText(stepDetail))
      .then(()=>notify('已复制本步轨迹摘要'))
      .catch(()=>notify('复制失败'));
  };

  const panelClass='trace-panel'+(widthMode==='wide'?' trace-panel-wide':widthMode==='full'?' trace-panel-full':'');
  const totalSteps=detail?.steps?.length||0;
  const run=detail?.run;

  return <aside className={panelClass} aria-label="执行轨迹检查面板">
    <header className="trace-header">
      <div className="trace-header-title">
        <Activity size={16}/>
        <span>{view==='list'?'执行轨迹':view==='step'?`第 ${stepDetail?.stepNumber||''} 步详情`:'轨迹时间线'}</span>
      </div>
      <div className="trace-header-actions">
        <div className="trace-width-group" role="group" aria-label="面板宽度">
          {WIDTH_OPTIONS.map(option=><button key={option.id} type="button" className={widthMode===option.id?'active':''} onClick={()=>selectWidth(option.id)}>{option.label}</button>)}
        </div>
        <button type="button" className="icon-button" title="关闭轨迹面板" aria-label="关闭轨迹面板" onClick={onClose}><X size={16}/></button>
      </div>
    </header>

    {view==='list'&&<div className="trace-subbar">
      <div style={{display:'flex',gap:'6px',alignItems:'center',flexWrap:'wrap'}}>
        <div className="trace-filter-group" role="group" aria-label="状态筛选">
          <button type="button" className={!failedOnly?'active':''} onClick={()=>{setFailedOnly(false);loadList(false,scopeMode);}}>全部</button>
          <button type="button" className={failedOnly?'active':''} onClick={()=>{setFailedOnly(true);loadList(true,scopeMode);}}>仅失败</button>
        </div>
        {sessionId&&projectId&&<div className="trace-filter-group" role="group" aria-label="范围筛选">
          <button type="button" className={scopeMode==='project'?'active':''} onClick={()=>{setScopeMode('project');loadList(failedOnly,'project');}}>整个项目</button>
          <button type="button" className={scopeMode==='session'?'active':''} onClick={()=>{setScopeMode('session');loadList(failedOnly,'session');}}>本聊天</button>
        </div>}
      </div>
      <button type="button" className="trace-btn" onClick={()=>loadList(failedOnly,scopeMode)} disabled={listLoading}><RefreshCw size={12}/>刷新</button>
    </div>}

    {view==='detail'&&<div className="trace-subbar">
      <button type="button" className="trace-btn" onClick={()=>{setView('list');loadList(failedOnly,scopeMode);}}><ArrowLeft size={12}/>历史列表</button>
      {run&&<div style={{display:'flex',gap:'6px',alignItems:'center'}}>
        <button type="button" className="trace-btn" disabled={!!exporting} onClick={()=>handleExport('md')}><Download size={12}/>{exporting==='md'?'导出中…':'导出 MD'}</button>
        <button type="button" className="trace-btn" disabled={!!exporting} onClick={()=>handleExport('json')}><Download size={12}/>{exporting==='json'?'导出中…':'导出 JSON'}</button>
      </div>}
    </div>}

    {view==='step'&&stepDetail&&<div className="trace-subbar">
      <button type="button" className="trace-btn" onClick={()=>setView('detail')}><ArrowLeft size={12}/>返回时间线</button>
      <div style={{display:'flex',gap:'6px',alignItems:'center'}}>
        <button type="button" className="trace-btn" aria-label="上一步" disabled={stepLoading||stepDetail.stepNumber<=1} onClick={()=>loadStep(stepDetail.runId,stepDetail.stepNumber-1,false)}><ChevronLeft size={12}/>上一步</button>
        <button type="button" className="trace-btn" aria-label="下一步" disabled={stepLoading||stepDetail.stepNumber>=totalSteps} onClick={()=>loadStep(stepDetail.runId,stepDetail.stepNumber+1,false)}>下一步<ChevronRight size={12}/></button>
        <button type="button" className="trace-btn" aria-label="复制本步摘要" onClick={copyStep}><Copy size={12}/>复制</button>
      </div>
    </div>}

    <div className="trace-scroll">
      {error&&<div className="trace-error-box" role="alert"><AlertCircle size={15}/><span>{error}</span></div>}

      {/* L0 LIST VIEW */}
      {view==='list'&&(listLoading?<div className="trace-empty"><LoaderCircle size={22} className="spin"/><span>正在加载执行轨迹…</span></div>:runs.length===0?<div className="trace-empty"><Activity size={24}/><strong>{failedOnly?'暂无失败轨迹':'暂无执行轨迹'}</strong><span>发起新对话、/plan 或 /team 任务后，系统会自动记录完整执行过程。</span></div>:runs.map(item=>{
        const meta=traceStatusMeta(item.status);
        return <button key={item.runId} type="button" className="trace-run-item" onClick={()=>openRun(item.runId)}>
          <div className="trace-run-top">
            <div className="trace-run-badges">
              <span className={'trace-pill '+meta.tone}>{meta.label}</span>
              <span className="trace-mode-tag">{item.mode||'REACT'}</span>
              <span style={{color:'#657078',fontFamily:'ui-monospace,SFMono-Regular,Menlo,monospace'}}>{item.runId.slice(0,12)}</span>
            </div>
            <span style={{color:'#657078'}}>{item.startedAt?new Date(item.startedAt).toLocaleTimeString('zh-CN',{hour:'2-digit',minute:'2-digit',second:'2-digit'}):''}</span>
          </div>
          <div className="trace-run-goal">{item.goalSummary||'未命名任务'}</div>
          <div className="trace-run-meta">
            <span>{formatDuration(item.durationMs)}</span>
            <span>{formatCompactTokens(item.inputTokens,item.outputTokens,item.tokensKnown)}</span>
            <span>{item.iterations} 轮 · {item.toolCallCount} 次工具</span>
            {item.model&&<span>{item.model.split(':').slice(-1)[0]}</span>}
          </div>
          {item.errorSummary&&<div className="trace-run-err">{item.errorSummary}</div>}
        </button>;
      }))}

      {/* L1 TIMELINE VIEW */}
      {view==='detail'&&(detailLoading?<div className="trace-empty"><LoaderCircle size={22} className="spin"/><span>正在加载时间线…</span></div>:!detail?.found||!run?<div className="trace-empty"><Activity size={24}/><strong>该轮次暂无执行轨迹</strong><span>历史旧对话或纯本地指令不产生模型执行轨迹；新发起的 Agent 任务会自动记录。</span><button type="button" className="trace-btn primary-link" onClick={()=>{setScopeMode('project');setView('list');loadList(false,'project');}}>查看当前项目历史轨迹</button></div>:<>
        <section className="trace-summary-card">
          <div className="trace-run-top">
            <div className="trace-run-badges">
              <span className={'trace-pill '+traceStatusMeta(run.status).tone}>{traceStatusMeta(run.status).label}</span>
              <span className="trace-mode-tag">{run.mode||'REACT'}</span>
              <span style={{fontFamily:'ui-monospace,SFMono-Regular,Menlo,monospace',fontSize:'11px',color:'#657078'}}>{run.runId}</span>
            </div>
          </div>
          <div className="trace-run-goal">{run.goalSummary||'Agent 任务'}</div>
          <div className="trace-summary-grid">
            <div className="trace-metric"><span>总耗时</span><strong>{formatDuration(run.durationMs)}</strong></div>
            <div className="trace-metric"><span>Token 用量</span><strong>{formatTokens(run.inputTokens,run.outputTokens,run.tokensKnown)}</strong></div>
            <div className="trace-metric"><span>迭代 / 工具</span><strong>{run.iterations} 轮 / {run.toolCallCount} 次</strong></div>
            <div className="trace-metric"><span>模型</span><strong>{run.model||'—'}</strong></div>
          </div>
          {run.errorSummary&&<div className="trace-error-box"><AlertCircle size={14}/><span>{run.errorSummary}</span></div>}
        </section>

        {(detail.steps||[]).length===0?<div className="trace-empty"><span>本次运行未记录步骤级明细。</span></div>:(detail.steps||[]).map(step=>{
          const meta=traceStatusMeta(step.status);
          const ratio=stepDurationRatio(step.durationMs,run.durationMs);
          return <button key={step.stepNumber} type="button" className="trace-step-card" onClick={()=>loadStep(run.runId,step.stepNumber,false)}>
            <div className="trace-step-head">
              <span className="trace-step-title">Step {step.stepNumber} · {step.title||'执行迭代'}</span>
              <span className={'trace-pill '+meta.tone}>{meta.label} · {formatDuration(step.durationMs)}</span>
            </div>
            <div className="trace-bar-track"><div className={'trace-bar-fill '+(meta.tone==='err'?'err':meta.tone==='warn'?'warn':'')} style={{width:ratio+'%'}}/></div>
            <div className="trace-run-meta">
              {step.ttftMs>=0&&<span>首字 {formatDuration(step.ttftMs)}</span>}
              <span>{formatCompactTokens(step.inputTokens,step.outputTokens,step.tokensKnown)}</span>
              <span>工具 {step.toolCount} 次</span>
              <span style={{marginLeft:'auto',color:'var(--blue)'}}>查看四问详情 →</span>
            </div>
            {(step.spans||[]).length>0&&<div className="trace-span-tree">
              {step.spans.filter(s=>s.kind!=='ITERATION').slice(0,6).map(sp=>{
                const spTone=traceStatusMeta(sp.status).tone;
                return <div key={sp.spanId} className={'trace-span-line'+(spTone==='err'?' err':'')}>
                  <span className="trace-span-name">├─ [{sp.kind}] {sp.name}{sp.summary?' · '+sp.summary:''}</span>
                  <span>{formatDuration(sp.durationMs)}</span>
                </div>;
              })}
            </div>}
          </button>;
        })}
      </>)}

      {/* L2 STEP MICROSCOPE VIEW */}
      {view==='step'&&(stepLoading?<div className="trace-empty"><LoaderCircle size={22} className="spin"/><span>正在加载第 {stepDetail?.stepNumber||''} 步完整上下文…</span></div>:stepDetail&&<>
        <section className="trace-summary-card">
          <div className="trace-step-head">
            <span className="trace-step-title">Step {stepDetail.stepNumber} · {stepDetail.title||'执行迭代'}</span>
            <span className={'trace-pill '+traceStatusMeta(stepDetail.status).tone}>{traceStatusMeta(stepDetail.status).label}</span>
          </div>
          <div className="trace-run-meta">
            <span>耗时 {formatDuration(stepDetail.durationMs)}</span>
            {stepDetail.ttftMs>=0&&<span>TTFT {formatDuration(stepDetail.ttftMs)}</span>}
            <span>{formatTokens(stepDetail.inputTokens,stepDetail.outputTokens,stepDetail.tokensKnown)}</span>
          </div>
        </section>

        {/* Q1: Context */}
        <section className="trace-q-card">
          <div className="trace-q-title"><span><span className="trace-q-num">1</span>模型这一步看到了什么（输入上下文）</span></div>
          {stepDetail.context?<>
            <div className="trace-kv-row">
              <span>消息数：<strong>{stepDetail.context.messageCount}</strong></span>
              <span>估算 Token：<strong>{stepDetail.context.estimatedTokens}</strong></span>
              <span>窗口占用：<strong>{Math.round((stepDetail.context.usageRatio||0)*1000)/10}%</strong></span>
              <span>校准系数：<strong>{Number(stepDetail.context.calibrationFactor||1).toFixed(2)}</strong></span>
              <span>召回记忆：<strong>{stepDetail.context.recalledMemoryCount} 条</strong></span>
            </div>
            {stepDetail.context.compactionStatus&&<div className="trace-muted-note">上下文压缩：{stepDetail.context.compactionStatus}{stepDetail.context.compactionDetail?' — '+stepDetail.context.compactionDetail:''}</div>}
            {(stepDetail.context.messageDigests||[]).length>0&&<details className="trace-details">
              <summary>展开消息构成摘要（{stepDetail.context.messageDigests.length} 条）</summary>
              <pre className="trace-pre">{stepDetail.context.messageDigests.join('\n')}</pre>
            </details>}
          </>:<div className="trace-muted-note">本步未记录上下文组装快照。</div>}
        </section>

        {/* Q2: Decision & Reasoning */}
        <section className="trace-q-card">
          <div className="trace-q-title"><span><span className="trace-q-num">2</span>模型为什么选这个工具（决策与思考）</span></div>
          {stepDetail.decision?<>
            {stepDetail.decision.hasReasoning&&stepDetail.decision.reasoningContent?<div>
              <div className="small-label" style={{marginTop:0,marginBottom:4}}>模型显式思考</div>
              <pre className="trace-pre">{stepDetail.decision.reasoningContent}</pre>
            </div>:<div className="trace-muted-note">该模型未返回显式思考内容，以下展示模型输出说明与工具调用参数。</div>}
            {stepDetail.decision.assistantText&&<div>
              <div className="small-label" style={{marginTop:2,marginBottom:4}}>模型输出说明</div>
              <pre className="trace-pre">{stepDetail.decision.assistantText}</pre>
            </div>}
            {(stepDetail.decision.toolCalls||[]).length>0&&<div>
              <div className="small-label" style={{marginTop:2,marginBottom:4}}>发起的工具调用（{stepDetail.decision.toolCalls.length}）</div>
              <div style={{display:'flex',flexDirection:'column',gap:6}}>
                {stepDetail.decision.toolCalls.map((tc,idx)=><div key={tc.id||idx} className="trace-obs-box">
                  <span className="trace-obs-name">{tc.name}</span>
                  <pre className="trace-pre">{prettyJson(tc.argumentsJson||'{}')}</pre>
                </div>)}
              </div>
            </div>}
          </>:<div className="trace-muted-note">本步无模型决策记录。</div>}
        </section>

        {/* Q3: Tool Observations */}
        <section className="trace-q-card">
          <div className="trace-q-title">
            <span><span className="trace-q-num">3</span>工具实际返回了什么（执行与审计）</span>
            {(stepDetail.observations||[]).length>0&&<button type="button" className="trace-btn" disabled={stepLoading} onClick={()=>loadStep(stepDetail.runId,stepDetail.stepNumber,!includeRaw)}>{includeRaw?'收起原始返回':'加载完整原始返回'}</button>}
          </div>
          {(stepDetail.observations||[]).length===0?<div className="trace-muted-note">本步未调用本地或外部工具。</div>:(stepDetail.observations||[]).map((obs,idx)=>{
            const meta=traceStatusMeta(obs.status);
            return <div key={obs.spanId||idx} className="trace-obs-box">
              <div className="trace-obs-head">
                <span className="trace-obs-name">{obs.toolName}</span>
                <div className="trace-run-badges">
                  <span className={'trace-pill '+meta.tone}>{meta.label}</span>
                  <span className="trace-mode-tag">{approverLabel(obs.approver)}</span>
                  <span style={{color:'#657078'}}>{formatDuration(obs.durationMs)}</span>
                </div>
              </div>
              {obs.policyReason&&<div className="trace-error-box"><AlertCircle size={13}/><span>{obs.policyReason}</span></div>}
              {obs.summary&&<pre className="trace-pre">{obs.summary}</pre>}
              {includeRaw&&obs.rawOutput&&<div>
                <div className="small-label" style={{marginTop:0,marginBottom:4}}>脱敏原始返回{obs.truncated?`（已截断，原长 ${obs.originalChars} 字符）`:''}</div>
                <pre className="trace-pre">{prettyJson(obs.rawOutput)}</pre>
              </div>}
            </div>;
          })}
        </section>

        {/* Q4: Next Reaction */}
        <section className="trace-q-card">
          <div className="trace-q-title"><span><span className="trace-q-num">4</span>模型看到结果后怎么想的（下一步反应）</span></div>
          <div className="trace-muted-note" style={{color:'#252729',whiteSpace:'pre-wrap'}}>{stepDetail.nextReaction||'本步为最后一轮，模型已结束当前任务。'}</div>
        </section>
      </>)}
    </div>
  </aside>;
}
