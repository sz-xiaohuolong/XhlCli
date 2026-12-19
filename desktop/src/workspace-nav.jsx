import React,{useState} from 'react';
import {Archive,Blocks,ChevronDown,ChevronRight,Clock3,Folder,FolderMinus,Pin,Plus,Search,Settings,Trash2} from 'lucide-react';
import {running} from './turn-display.mjs';

export function BrandMark(){
  return <svg aria-hidden="true" className="brand-mark" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="3" strokeLinecap="square" strokeLinejoin="round"><path d="M9 5 2 12l7 7M15 5l7 7-7 7"/></svg>;
}

function SessionRow({item,selected,select,onDelete}){
  const turn=item.turns.findLast(running)||item.turns.at(-1);
  const status={running:'执行中',approval:'待审批',plan_review:'待确认',canceling:'停止中',failed:'失败',interrupted:'中断',limit_reached:'已达上限'}[turn?.status];
  const busy=item.turns.some(running);
  return <div className={'session-entry'+(selected===item.id?' current':'')}>
    <button className={'session-row'+(selected===item.id?' selected':'')} aria-current={selected===item.id?'page':undefined} onClick={()=>select(item)} title={item.title}>
      <span className="session-dot"/><span className="session-name">{item.title}</span>
      {status&&<small className={'session-status status-'+turn.status}>{status}</small>}
      {item.pinned&&<Pin size={12} aria-label="置顶"/>}
    </button>
    <button className="session-delete" aria-label={'删除聊天 '+item.title} title={busy?'请先停止当前任务':'删除聊天'} disabled={busy} onClick={()=>onDelete(item)}><Trash2 size={14}/></button>
  </div>;
}

export function WorkspaceNav({state,selected,project,archives,setArchives,select,openProject,addProject,newChat,setPage,searching,setSearching,onDelete,onRemoveProject}){
  const [collapsed,setCollapsed]=useState([]);
  const visible=state.sessions.filter(s=>!!s.archived===archives);
  const row=item=><SessionRow key={item.id} item={item} selected={selected} select={select} onDelete={onDelete}/>;
  const pinned=archives?[]:visible.filter(s=>s.pinned);
  return <aside className="sidebar chat-sidebar" aria-label="项目与会话">
    <h1 className="brand"><BrandMark/>XhlCLI</h1>
    <button className="nav-row" onClick={newChat} aria-current={!selected&&!archives?'page':undefined}><Plus size={17}/>新聊天<kbd>⌘ N</kbd></button>
    <button className="nav-row" onClick={()=>setSearching(true)} aria-haspopup="dialog" aria-expanded={searching}><Search size={17}/>搜索<kbd>⌘ K</kbd></button>
    <button className="nav-row" onClick={()=>setPage('schedules')}><Clock3 size={17}/>定时任务</button>
    <button className="nav-row" onClick={()=>setPage('skills')}><Blocks size={17}/>技能</button>
    <div className="sidebar-scroll">
      {pinned.length>0&&<><div className="section-heading">置顶</div><div className="sessions">{pinned.map(row)}</div></>}
      <div className="section-heading">{archives?'已归档的聊天':'项目'}<button aria-label="添加项目" title="添加项目" className="icon-button" onClick={addProject}><Plus size={17}/></button></div>
      {state.projects.map(p=>{
        const items=visible.filter(s=>s.projectId===p.id&&(!s.pinned||archives)).reverse();
        const busy=state.sessions.some(s=>s.projectId===p.id&&s.turns.some(running));
        const open=!collapsed.includes(p.id);
        if(archives&&!items.length)return null;
        return <div key={p.id}>
          <div className="project-row">
            <button aria-expanded={open} aria-label={(open?'折叠':'展开')+p.name} onClick={()=>setCollapsed(list=>open?[...list,p.id]:list.filter(id=>id!==p.id))}>{open?<ChevronDown size={15}/>:<ChevronRight size={15}/>}</button>
            <button className={project?.id===p.id?'current-project':''} onClick={()=>openProject(p.id)} title={p.path}><Folder size={15}/><span>{p.name}</span></button>
            <button className="project-remove" aria-label={'移除项目 '+p.name} title={busy?'请先停止该项目中的任务':'移除项目'} disabled={busy} onClick={()=>onRemoveProject(p)}><FolderMinus size={15}/></button>
          </div>
          {open&&<div className="sessions">{items.map(row)}</div>}
        </div>;
      })}
      {!visible.length&&archives&&<p className="sidebar-hint">暂无已归档的聊天</p>}
    </div>
    <div className="sidebar-bottom"><button className="nav-row" aria-pressed={archives} onClick={()=>setArchives(!archives)}><Archive size={17}/>已归档</button><button className="nav-row" onClick={()=>setPage('settings')}><Settings size={17}/>设置</button></div>
  </aside>;
}
