import React from 'react';
import Markdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import {PlanReview} from './plan-review.jsx';
import {FileText,LoaderCircle,Check,AlertCircle,Terminal,ChevronRight,Files,Copy,Activity} from 'lucide-react';
import {running,groupTools,toolSummary,hasChanges} from './turn-display.mjs';
export {PlanReview};
const api=window.xhl;
const statusLabel={running:'正在处理',approval:'等待你的确认',plan_review:'等待你确认计划',canceling:'正在停止',completed:'已完成',canceled:'已停止',failed:'执行失败',interrupted:'已中断',limit_reached:'达到执行限制'};
function IconButton({icon:Icon,label,...props}){return <button className="icon-button" title={label} aria-label={label} {...props}><Icon size={19} strokeWidth={1.65}/></button>;}
export function RichText({text,files,onFile}){
  // 只把普通行内代码中的精确文件名转换成差异入口，代码块和已有链接不嵌套按钮。
  const linkFiles=tree=>{
    function visit(node){
      if(['pre','a'].includes(node.tagName))return;
      if(node.tagName==='code'&&node.children?.length===1){
        const path=files?.get(node.children[0].value);
        if(path)node.properties['data-change']=path;
      }
      node.children?.forEach(visit);
    }
    visit(tree);
  };
  return <Markdown remarkPlugins={[remarkGfm]} rehypePlugins={files?.size?[()=>linkFiles]:[]} components={{
    a:({href,children})=><a href={href} onClick={event=>{event.preventDefault();if(href)api.openExternal(href).catch(()=>{});}}>{children}</a>,
    img:()=> <span className="muted">[外部图片未加载]</span>,
    code:({node,children,className})=>{
      const path=node.properties['data-change'];
      return path?<button type="button" className="source-link" title={'查看本轮差异：'+path} onClick={()=>onFile(path)}><code>{children}</code></button>:<code className={className}>{children}</code>;
    }
  }}>{text}</Markdown>;
}
export function timeline(turn){
  const items=[];
  for(const event of turn.events||[]){
    if(event.type==='TextDelta'){
      if(items.at(-1)?.type==='text')items.at(-1).text+=event.data.text;else items.push({type:'text',text:event.data.text});
    }
    if(event.type==='plan.ready')items.push({type:'plan',plan:event.data});
    if(event.type==='tool.call')items.push({type:'tool',call:event.data});
    if(event.type==='tool.result'){const item=items.findLast(item=>item.type==='tool'&&item.call.id===event.data.callId);if(item)item.result=event.data;}
  }
  if(turn.answer){
    const last=items.at(-1);
    // 完成态正文是权威结果；工具前的中间说明继续留在原位置。
    if(last?.type==='text'&&(last.text===turn.answer||turn.answer.startsWith(last.text)))last.text=turn.answer;
    else if(last?.type!=='text'||last.text!==turn.answer)items.push({type:'text',text:turn.answer});
  }
  return items;
}
function Tool({item,turn}){
  return <details className="tool-item">
        <summary>{item.result?(item.result.status==='SUCCESS'?<Check size={15}/>:<AlertCircle size={15}/>):running(turn)?<LoaderCircle className="spin" size={15}/>:<Terminal size={15}/>}<span>{item.call.name}</span><span className="tool-summary">{item.result?.summary||'执行工具'}</span><ChevronRight size={14}/></summary>
        <div className="tool-detail"><div className="small-label">参数</div><pre>{formatJson(item.call.argumentsJson)}</pre>{item.result&&<><div className="small-label">结果 · {item.result.status}</div><pre>{item.result.summary}{'\n'}{formatJson(item.result.data)}</pre></>}</div>
      </details>;
}
export function Turn({turn,session,onChanges,onTrace,onPlan,notify,latest=false,files}){
  const items=groupTools(timeline(turn));
  const planResolutions=new Map((turn.events||[]).filter(event=>event.type==='plan.resolved').map(event=>[event.data.id,event.data]));
  const pendingPlan=(turn.events||[]).findLast(event=>event.type==='plan.ready'&&event.data.id&&!planResolutions.has(event.data.id));
  return <article className="turn">
    <div className="user-message">{turn.input}{turn.attachments?.length>0&&<div className="attachment-list">{turn.attachments.map((file,index)=><span key={index}><FileText size={14}/>{file.path.split('/').pop()}</span>)}</div>}</div>
    {turn.status!=='completed'&&<div className="turn-state" role="status">{running(turn)?<LoaderCircle className="spin" size={15}/>:<span className={'state-dot '+turn.status}/>}<span>{statusLabel[turn.status]||turn.status}</span><span className="turn-model">{turn.model?.split(':').slice(1).join(':')}</span></div>}
    <div className="assistant-content">
      {items.map((item,index)=>{
        if(item.type==='text')return <div className="markdown" key={index}><RichText text={item.text} files={files} onFile={path=>onChanges(turn,path)}/></div>;
        if(item.type==='plan')return <PlanReview key={item.plan.id||index} plan={item.plan} active={turn.status==='plan_review'&&item.plan.id===pendingPlan?.data.id} resolution={planResolutions.get(item.plan.id)} sessionId={session?.id} onRespond={onPlan}/>;
        if(item.type==='group'&&item.items.length>1)return <details key={index} className="tool-group">
          <summary>{toolSummary(item.items)}<ChevronRight size={14}/></summary>
          {item.items.map((tool,i)=><Tool key={i} item={tool} turn={turn}/>)}
        </details>;
        return <Tool key={index} item={item.type==='group'?item.items[0]:item} turn={turn}/>;
      })}
      {(turn.events||[]).some(event=>event.type==='command.progress')&&<details className="command-progress"><summary>查看指令执行过程</summary><pre>{turn.events.filter(event=>event.type==='command.progress').map(event=>event.data.text).join('\n')}</pre></details>}
      {turn.error&&!['completed','canceled'].includes(turn.status)&&<div className="inline-error"><AlertCircle size={17}/><span>{turn.error}</span></div>}
      {(turn.events||[]).some(event=>event.type==='approval.automatic')&&<p className="notice">帮我审批已自动批准 {(turn.events||[]).filter(event=>event.type==='approval.automatic').length} 次工具操作</p>}
      {(turn.events||[]).filter(event=>event.type==='notice').map((event,index)=><p className="notice" key={index}>{event.data.message}</p>)}
      {!running(turn)&&<div className="message-actions"><IconButton icon={Copy} label="复制回答" onClick={()=>{api.copyText(turn.answer||timeline(turn).filter(x=>x.type==='text').map(x=>x.text).join('\n')).then(()=>notify('已复制回答')).catch(()=>notify('复制失败'));}}/>{onTrace&&<button type="button" className={'trace-turn-btn'+(['failed','limit_reached'].includes(turn.status)?' alert':'')} onClick={()=>onTrace(turn)} aria-label="查看本轮执行轨迹"><Activity size={13}/><span>{['failed','limit_reached'].includes(turn.status)?'查看失败轨迹':'本轮轨迹'}</span></button>}
        {!latest&&hasChanges(turn)&&<button className="history-changes" onClick={()=>onChanges(turn)}><Files size={15}/>{turn.undone?'已撤销 · 查看记录':'查看变更'}</button>}
        {turn.status==='completed'&&<span className="completed-label">已完成</span>}
        <span className="turn-model" title={turn.model}>{turn.model?.split(':').slice(1).join(':')}</span><time>{new Date(turn.finishedAt||turn.startedAt).toLocaleTimeString('zh-CN',{hour:'2-digit',minute:'2-digit'})}</time></div>}
    </div>
  </article>;
}
function formatJson(value){if(typeof value!=='string')return JSON.stringify(value,null,2);try{return JSON.stringify(JSON.parse(value),null,2);}catch{return value;}}
