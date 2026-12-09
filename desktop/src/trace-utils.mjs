const WIDTH_KEY='xhlcli.trace.panelWidth';
const VALID_WIDTHS=new Set(['standard','wide','full']);

export function loadTraceWidth(){
  try{
    if(typeof localStorage==='undefined')return 'standard';
    const raw=localStorage.getItem(WIDTH_KEY);
    return VALID_WIDTHS.has(raw)?raw:'standard';
  }catch{
    return 'standard';
  }
}

export function saveTraceWidth(mode){
  if(!VALID_WIDTHS.has(mode))return;
  try{
    if(typeof localStorage!=='undefined')localStorage.setItem(WIDTH_KEY,mode);
  }catch{
    // 忽略受限环境存储异常
  }
}

export function formatDuration(ms){
  const n=Number(ms);
  if(!Number.isFinite(n)||n<0)return '—';
  if(n<1000)return Math.round(n)+'ms';
  if(n<60_000)return (n/1000).toFixed(2).replace(/\.?0+$/,'')+'s';
  const mins=Math.floor(n/60_000);
  const secs=Math.round((n%60_000)/1000);
  return `${mins}m ${secs}s`;
}

export function formatTokens(inputTokens,outputTokens,known=true){
  if(!known)return '未知';
  const input=Math.max(0,Number(inputTokens)||0);
  const output=Math.max(0,Number(outputTokens)||0);
  return `${input.toLocaleString('en-US')} in / ${output.toLocaleString('en-US')} out`;
}

export function formatCompactTokens(inputTokens,outputTokens,known=true){
  if(!known)return '未知';
  const total=Math.max(0,Number(inputTokens)||0)+Math.max(0,Number(outputTokens)||0);
  if(total>=1000)return (total/1000).toFixed(1).replace(/\.0$/,'')+'k tok';
  return total+' tok';
}

export function traceStatusMeta(status){
  const key=String(status||'').toUpperCase();
  switch(key){
    case 'COMPLETED':return {label:'已完成',tone:'ok'};
    case 'OK':
    case 'SUCCESS':return {label:'成功',tone:'ok'};
    case 'FAILED':
    case 'ERROR':
    case 'EXECUTION_ERROR':
    case 'VALIDATION_ERROR':
    case 'UNKNOWN_TOOL':return {label:'失败',tone:'err'};
    case 'LIMIT_REACHED':return {label:'达到上限',tone:'warn'};
    case 'DENIED':return {label:'策略/审批拒绝',tone:'warn'};
    case 'CANCELED':
    case 'CANCELLED':return {label:'已取消',tone:'muted'};
    case 'SKIPPED':return {label:'已跳过',tone:'muted'};
    case 'RUNNING':return {label:'执行中',tone:'info'};
    default:return {label:status||'未知',tone:'muted'};
  }
}

export function approverLabel(approver){
  switch(String(approver||'none').toLowerCase()){
    case 'hitl':return '人工审批';
    case 'auto':return '自动审批';
    case 'policy':return '策略拦截';
    default:return '免审批';
  }
}

export function stepDurationRatio(stepMs,runMs){
  const s=Number(stepMs),r=Number(runMs);
  if(!Number.isFinite(s)||!Number.isFinite(r)||s<=0||r<=0)return 0;
  return Math.max(4,Math.min(100,Math.round((s/r)*100)));
}

export function prettyJson(value){
  if(value==null||value==='')return '';
  if(typeof value!=='string')return JSON.stringify(value,null,2);
  try{
    return JSON.stringify(JSON.parse(value),null,2);
  }catch{
    return value;
  }
}

export function formatStepCopyText(detail){
  if(!detail)return '';
  const lines=[
    `# Trace ${detail.runId} · Step ${detail.stepNumber}`,
    `状态：${traceStatusMeta(detail.status).label} | 耗时：${formatDuration(detail.durationMs)} | Token：${formatTokens(detail.inputTokens,detail.outputTokens,detail.tokensKnown)}`,
    ''
  ];
  const ctx=detail.context;
  lines.push('## 1. 输入上下文构成');
  if(ctx){
    lines.push(`消息数：${ctx.messageCount}，估算 Token：${ctx.estimatedTokens}，窗口占用：${Math.round((ctx.usageRatio||0)*1000)/10}%，校准系数：${Number(ctx.calibrationFactor||1).toFixed(2)}，召回记忆：${ctx.recalledMemoryCount} 条`);
    if(ctx.compactionStatus)lines.push(`压缩状态：${ctx.compactionStatus}${ctx.compactionDetail?' — '+ctx.compactionDetail:''}`);
  }else{
    lines.push('无上下文快照');
  }
  lines.push('');
  lines.push('## 2. 模型思考与工具决策');
  const dec=detail.decision;
  if(dec){
    if(dec.hasReasoning&&dec.reasoningContent)lines.push(`显式思考：\n${dec.reasoningContent}`);
    else lines.push('该模型未返回显式思考内容，以下展示模型输出说明与工具调用参数。');
    if(dec.assistantText)lines.push(`模型说明：\n${dec.assistantText}`);
    for(const tc of dec.toolCalls||[]){
      lines.push(`工具调用：${tc.name}(${tc.argumentsJson||'{}'})`);
    }
  }
  lines.push('');
  lines.push('## 3. 工具执行与返回');
  const obs=detail.observations||[];
  if(!obs.length){
    lines.push('本步未调用工具');
  }else{
    for(const item of obs){
      lines.push(`- ${item.toolName} [${traceStatusMeta(item.status).label} · ${formatDuration(item.durationMs)} · ${approverLabel(item.approver)}]`);
      if(item.policyReason)lines.push(`  原因：${item.policyReason}`);
      if(item.summary)lines.push(`  摘要：${item.summary}`);
      if(item.rawOutput)lines.push(`  原文：${item.rawOutput}`);
    }
  }
  lines.push('');
  lines.push('## 4. 模型看到结果后的下一步');
  lines.push(detail.nextReaction||'暂无后续动作记录');
  return lines.join('\n');
}
