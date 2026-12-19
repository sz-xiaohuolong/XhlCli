import React,{useEffect,useRef,useState} from 'react';
import {ChevronDown,Folder,FolderMinus,ListFilter,MessageSquare,Pin,Trash2,X} from 'lucide-react';
import {searchSessions,sessionAge} from './session-search.mjs';
import {running} from './turn-display.mjs';
import './session-dialogs.css';

export function SessionSearch({state,archives,onSelect,onClose}){
  const dialog=useRef(null),input=useRef(null),list=useRef(null);
  const [query,setQuery]=useState(''),[projectId,setProjectId]=useState('');
  const [filter,setFilter]=useState(archives?'archived':'active'),[index,setIndex]=useState(0);
  const results=searchSessions(state.sessions,state.projects,{query,projectId,filter});
  const active=Math.min(index,results.length-1);
  useEffect(()=>{
    dialog.current.showModal();
    input.current.focus();
  },[]);
  useEffect(()=>{list.current.scrollTop=0;},[query,projectId,filter]);
  const choose=item=>{
    if (!item) return;
    onSelect(item);
    dialog.current.close();
    onClose();
  };
  const close=()=>{dialog.current.close();onClose();};
  const handleKey=event=>{
    if(event.nativeEvent.isComposing)return;
    if(['ArrowDown','ArrowUp'].includes(event.key)){
      event.preventDefault();
      if(results.length){
        const next=(active+(event.key==='ArrowDown'?1:-1)+results.length)%results.length;
        setIndex(next);
        document.getElementById('session-result-'+next)?.scrollIntoView({block:'nearest'});
      }
    }
    if(event.key==='Enter'&&results[active]){
      event.preventDefault();
      choose(results[active]);
    }
  };
  return <dialog className="session-search-dialog" ref={dialog} aria-label="搜索会话"
    onCancel={event=>{event.preventDefault();close();}}
    onClick={event=>{if(event.target===dialog.current)close();}}>
    <div className="session-search-bar">
      <label className="session-search-scope">
        <select aria-label="搜索项目范围" value={projectId} onChange={event=>{setProjectId(event.target.value);setIndex(0);input.current.focus();}}>
          <option value="">全部项目</option>
          {state.projects.map(project=><option key={project.id} value={project.id}>{project.name}</option>)}
        </select><ChevronDown size={15} aria-hidden="true"/>
      </label>
      <div className="session-search-field">
        <input ref={input} aria-label="搜索聊天" placeholder="搜索会话..." value={query}
          role="combobox" aria-expanded="true" aria-controls="session-search-results" aria-autocomplete="list"
          aria-activedescendant={active>=0?'session-result-'+active:undefined}
          onChange={event=>{setQuery(event.target.value);setIndex(0);}} onKeyDown={handleKey}/>
        {query&&<button aria-label="清空搜索" onClick={()=>{setQuery('');setIndex(0);input.current.focus();}}><X size={15}/></button>}
      </div>
      <label className={'session-search-filter'+(filter!=='active'?' filtered':'')} title="筛选会话">
        <ListFilter size={20} aria-hidden="true"/>
        <select aria-label="筛选会话" value={filter} onChange={event=>{setFilter(event.target.value);setIndex(0);input.current.focus();}}>
          <option value="active">未归档</option>
          <option value="all">全部会话</option>
          <option value="archived">已归档</option>
          <option value="pinned">已置顶</option>
        </select>
      </label>
    </div>
    <div ref={list} id="session-search-results" className="session-search-results" role="listbox" aria-label="会话搜索结果">
      {results.map((item,i)=>{
        const project=state.projects.find(project=>project.id===item.projectId);
        return <button type="button" role="option" aria-selected={i===active} tabIndex={-1}
          id={'session-result-'+i} key={item.id} className="session-search-result"
          onMouseMove={()=>setIndex(i)} onClick={()=>choose(item)}>
          <MessageSquare size={19} strokeWidth={1.7}/>
          <span className="search-result-main">
            <span className="search-result-title" title={item.title}>{item.title}</span>
            {project&&<span className="search-result-project" title={project.path}><Folder size={15}/><span>{project.name}</span></span>}
          </span>
          {item.archived&&<small>已归档</small>}
          {item.pinned&&<Pin size={14} aria-label="置顶"/>}
          <time title={item.updatedAt||undefined}>{sessionAge(item.updatedAt)}</time>
        </button>;
      })}
      {!results.length&&<p className="session-search-empty" role="status">{query.trim()?'没有找到匹配的会话':'暂无会话'}</p>}
    </div>
  </dialog>;
}

function ConfirmRemovalDialog({icon:Icon,title,name,detail,blocked,confirmLabel,pendingLabel,onConfirm,onClose}){
  const dialog=useRef(null),cancel=useRef(null);
  const [busy,setBusy]=useState(false),[error,setError]=useState('');
  useEffect(()=>{dialog.current.showModal();cancel.current.focus();},[]);
  const close=()=>{if(!busy){dialog.current.close();onClose();}};
  const confirm=async()=>{
    if(busy||blocked)return;
    setBusy(true);setError('');
    try{
      await onConfirm();
      dialog.current.close();onClose();
    }catch(failure){
      setError(failure.message.replace(/^Error invoking remote method '[^']+': Error: /,''));
      setBusy(false);
    }
  };
  return <dialog ref={dialog} className="delete-session-dialog" aria-labelledby="confirm-removal-title"
    onCancel={event=>{event.preventDefault();close();}}>
    <h2 id="confirm-removal-title"><Icon size={20}/>{title}</h2>
    <p className="delete-session-name">{name}</p>
    {detail}
    {blocked&&<p role="alert">{blocked}</p>}
    {error&&<p className="delete-session-error" role="alert">{error}</p>}
    <div className="delete-session-actions">
      <button ref={cancel} disabled={busy} onClick={close}>取消</button>
      <button className="danger-button" disabled={busy||!!blocked} onClick={confirm}>{busy?pendingLabel:confirmLabel}</button>
    </div>
  </dialog>;
}

export function DeleteSessionDialog({session,onDelete,onClose}){
  return <ConfirmRemovalDialog icon={Trash2} title="删除聊天？" name={session.title}
    detail={<p>此聊天及其消息记录将被永久删除。项目文件、附件、执行快照和独立轨迹记录仍会保留。</p>}
    blocked={session.turns.some(running)?'请先停止当前任务再删除聊天。':''}
    confirmLabel="删除聊天" pendingLabel="正在删除…" onConfirm={()=>onDelete(session)} onClose={onClose}/>;
}

export function RemoveProjectDialog({project,sessions,onRemove,onClose}){
  const count=sessions.length;
  return <ConfirmRemovalDialog icon={FolderMinus} title="移除项目？" name={project.name}
    detail={<>
      <p className="remove-project-path">{project.path}</p>
      <p>项目{count>0?`及其 ${count} 个聊天`:''}将从工作区移除。重新添加此目录即可恢复，磁盘文件与聊天记录会保留。</p>
      <p>已有定时任务继续按原设置运行，可在定时任务页暂停或删除。</p>
    </>}
    blocked={sessions.some(session=>session.turns.some(running))?'请先停止该项目中的任务再移除项目。':''}
    confirmLabel="移除项目" pendingLabel="正在移除…" onConfirm={()=>onRemove(project)} onClose={onClose}/>;
}
