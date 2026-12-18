import React,{useState} from 'react';
import {ChevronRight,Files,ShieldCheck} from 'lucide-react';
import {hasChanges,pendingApproval} from './turn-display.mjs';

export function Stats({value}){
  if(!value)return null;
  return <span className="line-stats"><span>+{value.added}</span><span>−{value.removed}</span></span>;
}

function Approval({data,project,onApproval,disabled}){
  const [submitting,setSubmitting]=useState(false);
  const {request}=data;
  const raw=request.arguments;
  let args=raw;
  if(typeof raw==='string'){
    try{args=JSON.parse(raw)}catch{/* 无法解析时直接展示原参数。 */}
  }
  const command=request.toolName==='execute_command'&&typeof args?.command==='string'?args.command:null;
  const respond=async allow=>{
    if(disabled||submitting)return;
    setSubmitting(true);
    if(!await onApproval(data.id,allow))setSubmitting(false);
  };
  return <section className="approval" aria-label="等待工具审批">
    <strong><ShieldCheck size={18}/>允许在 {project?.name} 中{command?'执行命令':`调用 ${request.toolName}`}？</strong>
    <p>{request.riskDescription}</p>
    {request.suggestion&&<p>{request.suggestion}</p>}
    {command&&<pre>{command}</pre>}
    <details open={!command}><summary>完整参数 · {request.toolName}</summary><pre>{typeof raw==='string'?raw:JSON.stringify(raw,null,2)}</pre></details>
    <div className="approval-actions">
      <button disabled={disabled||submitting} onClick={()=>respond(false)}>拒绝</button>
      <button className="primary" disabled={disabled||submitting} onClick={()=>respond(true)}>允许本次</button>
    </div>
  </section>;
}

export function ChangeDock({turn,project,stats,expanded,onToggle,onApproval,disabled}){
  const approval=pendingApproval(turn);
  if(approval)return <Approval key={approval.id} data={approval} project={project} onApproval={onApproval} disabled={disabled}/>;
  if(!hasChanges(turn))return null;
  return <div className="change-dock">
    <Files size={17}/><span>{turn.undone?'本轮已撤销':turn.changeCount==null?'本轮文件改动':`本轮 ${turn.changeCount} 个文件`}</span>
    <Stats value={stats}/>
    <button aria-label={expanded?'收起变更':'查看变更'} aria-expanded={expanded} onClick={onToggle}>{expanded?'收起变更':'查看变更'}<ChevronRight size={14}/></button>
  </div>;
}
