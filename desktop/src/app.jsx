import React,{useEffect,useMemo,useRef,useState} from 'react';
import {createRoot} from 'react-dom/client';
import {Turn} from './turn-view.jsx';
import {applyTurnEvent} from './conversation-events.mjs';
import {FolderOpen,Folder,FolderMinus,SquarePen,PanelLeft,ArrowUp,Plus,X,ChevronDown,ShieldCheck,Terminal,FileText,Image,Check,Square,LoaderCircle,Archive,Pin,MoreHorizontal,ArrowLeft,AlertCircle,RefreshCw,Activity,Files,Trash2} from 'lucide-react';
import './style.css';
import {WorkspaceNav,BrandMark} from './workspace-nav.jsx';
import {SessionSearch,DeleteSessionDialog,RemoveProjectDialog} from './session-dialogs.jsx';
import {ChangeDock} from './change-dock.jsx';
import {running,fileIndex,diffStats} from './turn-display.mjs';
import ScheduledTasks from './ScheduledTasks.jsx';
import {SkillsPage} from './skills.jsx';
import {commandSuggestions,needsModel} from './commands.mjs';
import {ComposerControls} from './composer-controls.jsx';
import {DiffReviewPanel} from './diff-review.jsx';
import {TracePanel} from './trace-panel.jsx';
import {appendDiffFeedbackToDraft,clearDraft,clearSessionDrafts,diffDraftKey} from './annotations.mjs';

const api=window.xhl;

const request=(method,params={})=>api.request(method,params);
function IconButton({icon:Icon,label,active=false,...props}){return <button className={'icon-button'+(active?' active':'')} title={label} aria-label={label} {...props}><Icon size={19} strokeWidth={1.65}/></button>;}

function App(){
  const [state,setState]=useState({projects:[],sessions:[]}),[selected,setSelected]=useState(null),[projectId,setProjectId]=useState(null);
  const [page,setPage]=useState('chat'),[sidebar,setSidebar]=useState(true),[loading,setLoading]=useState(true),[error,setError]=useState(''),[toast,setToast]=useState('');
  const [searching,setSearching]=useState(false),[archives,setArchives]=useState(false),[menu,setMenu]=useState(false);
  const [deleteTarget,setDeleteTarget]=useState(null);
  const [removeProjectTarget,setRemoveProjectTarget]=useState(null);
  const [drafts,setDrafts]=useState({}),[attachments,setAttachments]=useState([]),[sending,setSending]=useState(false),[models,setModels]=useState([]),[defaultModel,setDefaultModel]=useState(''),[diff,setDiff]=useState(null),[traceTarget,setTraceTarget]=useState(null);
  const [newModel,setNewModel]=useState(''),[newEffort,setNewEffort]=useState('default'),[modelSaving,setModelSaving]=useState(false);
  const [approvalSaving,setApprovalSaving]=useState(null),[newApprovalMode,setNewApprovalMode]=useState('on-request');
  const [commands,setCommands]=useState([]),[commandIndex,setCommandIndex]=useState(0),[dismissedCommand,setDismissedCommand]=useState(null);
  const [rename,setRename]=useState(null),[name,setName]=useState('');
  const viewport=useRef(null),inputRef=useRef(null),nearBottom=useRef(true);
  const session=state.sessions.find(item=>item.id===selected),project=state.projects.find(item=>item.id===(session?.projectId||projectId))||state.projects[0];
  const draftKey=selected||'new',draft=drafts[draftKey]||'';
  const activeTurn=session?.turns?.findLast(running);
  const directoryBusy=state.sessions.some(item=>item.path===project?.path&&item.turns.some(running));
  const latest=session?.turns?.at(-1);
  const landing=!loading&&!latest;
  const panelOpen=page==='chat'&&!!(diff||traceTarget);
  const [showWithPanel,setShowWithPanel]=useState(false);
  const [compact,setCompact]=useState(()=>window.innerWidth<1200);
  const showSidebar=sidebar&&(!panelOpen||!compact||showWithPanel);
  const [projectsOpen,setProjectsOpen]=useState(false);
  const diffFiles=useMemo(()=>fileIndex(diff?.files),[diff?.files]);
  const stats=useMemo(()=>diffStats(diff?.files),[diff?.files]);
  useEffect(()=>{
    const resize=()=>setCompact(window.innerWidth<1200);
    window.addEventListener('resize',resize);return()=>window.removeEventListener('resize',resize);
  },[]);
  useEffect(()=>{if(!panelOpen)setShowWithPanel(false)},[panelOpen]);
  useEffect(()=>{
    if(!menu&&!projectsOpen)return;
    const dismiss=e=>{if(!e.target.closest('.menu-wrapper')){setMenu(false);setProjectsOpen(false)}};
    document.addEventListener('pointerdown',dismiss);return()=>document.removeEventListener('pointerdown',dismiss);
  },[menu,projectsOpen]);
  const notify=text=>{setToast(text);setTimeout(()=>setToast(''),3500);};
  const refresh=async()=>{const next=await request('state');setState(next);return next;};
  const act=async(action)=>{try{setError('');return await action();}catch(failure){setError(failure.message.replace(/^Error invoking remote method '[^']+': Error: /,''));return null;}};
  useEffect(()=>{refresh().then(next=>{setSelected(next.sessions.filter(s=>!s.archived).at(-1)?.id||null);setProjectId(next.projects[0]?.id||null);}).catch(failure=>setError(failure.message)).finally(()=>setLoading(false));
    return api.subscribe(event=>{
      if(event.event==='ui.settings'){setPage('settings');return;}
      if(event.event==='backend.error'){setError(event.data.message);return;}
      if(!event.sessionId)return;
      if(event.event==='session.model'){setState(current=>({...current,sessions:current.sessions.map(item=>item.id===event.sessionId?{...item,model:event.data.model,reasoningEffort:'default'}:item)}));return;}
      setState(current=>({...current,sessions:current.sessions.map(s=>s.id!==event.sessionId?s:{...s,turns:s.turns.map(turn=>applyTurnEvent(turn,event))})}));
    });
  },[]);
  useEffect(()=>{act(async()=>{const config=await request('config.get',session?{sessionId:session.id}:project?{projectId:project.id}:{});setModels(config.models);setDefaultModel(config.defaultModel);});},[selected,project?.id,page]);
  useEffect(()=>{let current=true;request('commands.list',session?{sessionId:session.id}:project?{projectId:project.id}:{}).then(items=>{if(current)setCommands(items);}).catch(failure=>{if(current)setError(failure.message);});return()=>{current=false;};},[selected,project?.id,session?.turns?.at(-1)?.status]);
  useEffect(()=>{if(nearBottom.current&&viewport.current)viewport.current.scrollTop=viewport.current.scrollHeight;},[session?.turns]);
  useEffect(()=>{setAttachments([]);setDiff(null);setTraceTarget(null);setMenu(false);nearBottom.current=true;},[selected]);
  useEffect(()=>{const handler=event=>{
    if(event.defaultPrevented||event.isComposing||document.querySelector('dialog[open]'))return;
    if((event.metaKey||event.ctrlKey)&&event.key==='k'){
      event.preventDefault();setPage('chat');setSearching(true);return;
    }
    if((event.metaKey||event.ctrlKey)&&event.key==='n'){event.preventDefault();newChat();}if(event.key==='Escape'){if(menu||projectsOpen){setMenu(false);setProjectsOpen(false);return;}setDiff(null);setTraceTarget(null);setMenu(false);setRename(null);}};window.addEventListener('keydown',handler);return()=>window.removeEventListener('keydown',handler);},[project,menu,projectsOpen]);
  const addProject=()=>act(async()=>{const path=await api.chooseProject();if(!path)return;const item=await request('project.add',{path});await refresh();setProjectId(item.id);setNewApprovalMode('on-request');setNewModel('');setNewEffort('default');setSelected(null);setPage('chat');});
  const newChat=()=>{setNewApprovalMode('on-request');setNewModel('');setNewEffort('default');setSelected(null);setPage('chat');setArchives(false);setProjectId(project?.id||null);setTimeout(()=>inputRef.current?.focus(),0);};
  const create=async(approvalMode=newApprovalMode)=>{if(!project)throw new Error('请先添加一个项目');const created=await request('session.create',{projectId:project.id,model:selectedModel,approvalMode,reasoningEffort:session?.reasoningEffort||newEffort});await refresh();setSelected(created.id);return created;};
  const approvalMode=approvalSaving?.key===draftKey?approvalSaving.value:(session?.approvalMode||newApprovalMode);
  const changeApprovalMode=value=>act(async()=>{
    if(approvalSaving)return;
    setApprovalSaving({key:draftKey,value});
    try {
      if(session){
        const updated=await request('session.update',{sessionId:session.id,approvalMode:value});
        setState(current=>({...current,sessions:current.sessions.map(item=>item.id===updated.id?{...item,approvalMode:updated.approvalMode}:item)}));
      }else setNewApprovalMode(value);
      notify(value==='auto'?'已开启帮我审批，仅对当前聊天生效':'已切换为按需审批');return true;
    }finally{setApprovalSaving(null);}
  });
  const setDraft=value=>setDrafts(current=>({...current,[draftKey]:value}));
  const selectedModel=models.some(model=>model.id===(session?.model||newModel||defaultModel))?(session?.model||newModel||defaultModel):'';
  const reasoningEffort=session?.reasoningEffort||newEffort;
  const changeModelSettings=values=>act(async()=>{
    if(modelSaving)return false;setModelSaving(true);
    try{
      if(session){const updated=await request('session.update',{sessionId:session.id,...values});setState(current=>({...current,sessions:current.sessions.map(item=>item.id===updated.id?{...item,model:updated.model,reasoningEffort:updated.reasoningEffort}:item)}));}
      else{if(values.model){setNewModel(values.model);setNewEffort('default');}if(values.reasoningEffort)setNewEffort(values.reasoningEffort);}
      return true;
    }finally{setModelSaving(false);}
  });
  const suggestions=dismissedCommand===draft||directoryBusy?[]:commandSuggestions(draft,commands);
  const chooseCommand=item=>{setDraft(item.command+' ');setCommandIndex(0);setDismissedCommand(null);inputRef.current?.focus();};
  const handleComposerKey=event=>{
    if(event.nativeEvent.isComposing)return;
    if(event.key==='Escape'&&suggestions.length){event.preventDefault();setDismissedCommand(draft);return;}
    if(suggestions.length&&['ArrowDown','ArrowUp'].includes(event.key)){event.preventDefault();setCommandIndex(current=>(current+(event.key==='ArrowDown'?1:-1)+suggestions.length)%suggestions.length);return;}
    if(suggestions.length&&(event.key==='Tab'||(event.key==='Enter'&&!event.shiftKey))){event.preventDefault();chooseCommand(suggestions[Math.min(commandIndex,suggestions.length-1)]);return;}
    if(event.key==='Enter'&&!event.shiftKey){event.preventDefault();if(!directoryBusy)send();}
  };
  useEffect(()=>{document.getElementById('slash-option-'+commandIndex)?.scrollIntoView({block:'nearest'});},[commandIndex]);
  const send=()=>act(async()=>{if(!draft.trim()||sending||approvalSaving||modelSaving)return;if(needsModel(draft,commands)&&!selectedModel)throw new Error(models.length?'请选择已配置的模型':'请先在设置中配置模型');setSending(true);try{const target=session||await create();await request('turn.start',{sessionId:target.id,input:draft,attachments});setDrafts(current=>({...current,[draftKey]:'',[target.id]:''}));setAttachments([]);await refresh();nearBottom.current=true;}finally{setSending(false);}});
  const chooseFiles=()=>act(async()=>{const paths=await api.chooseFiles();appendFiles(paths);});
  const appendFiles=paths=>setAttachments(current=>[...current,...paths.map(path=>({path,type:/\.(png|jpe?g|gif|webp)$/i.test(path)?'image':'file'}))].slice(0,8));
  const paste=event=>{const item=Array.from(event.clipboardData?.items||[]).find(item=>item.type==='image/png');if(!item)return;event.preventDefault();const reader=new FileReader();reader.onload=()=>act(async()=>appendFiles([await api.saveImage(reader.result)]));reader.readAsDataURL(item.getAsFile());};
  const update=(values)=>act(async()=>{await request('session.update',{sessionId:session.id,...values});await refresh();});
  const deleteSession=async item=>{
    if(sending&&selected===item.id)throw new Error('请等待当前任务提交后再删除聊天');
    await request('session.delete',{sessionId:item.id});
    setState(current=>({...current,sessions:current.sessions.filter(session=>session.id!==item.id)}));
    setDrafts(current=>{const next={...current};delete next[item.id];return next;});
    clearSessionDrafts(item.id);
    if(selected===item.id)newChat();
    notify('聊天已删除');
  };
  const removeProject=async item=>{
    if(sending)throw new Error('请等待当前任务提交后再移除项目');
    await request('project.remove',{projectId:item.id});
    setState(current=>({...current,projects:current.projects.filter(p=>p.id!==item.id),sessions:current.sessions.filter(s=>s.projectId!==item.id)}));
    if(project?.id===item.id){
      openProject(state.projects.find(p=>p.id!==item.id)?.id||null);
      setArchives(false);setAttachments([]);setDiff(null);setTraceTarget(null);
    }
    notify('项目已移除，聊天记录已保留');
  };
  // 保留按需读取：定位只改变已打开面板的焦点，不新增请求。
  const viewChanges=(turn,path)=>{
    if(path&&diff?.turn.id===turn.id){setDiff({...diff,focus:{path}});return;}
    return act(async()=>{
      const pending={turn,files:[],loading:true};
      setTraceTarget(null);
      setDiff(pending);
      try{
        const files=await request('changes',{sessionId:session.id,turnId:turn.id});
        setDiff(current=>current===pending?{turn,files}:current);
      }catch(error){
        setDiff(current=>current===pending?null:current);
        throw error;
      }
    });
  };
  const openTurnTrace=turn=>{setDiff(null);setTraceTarget({view:'detail',turn,runId:turn?.traceRunId||''});};
  const openTraceList=()=>{setDiff(null);setTraceTarget({view:'list'});};
  const undo=()=>act(async()=>{const result=await request('undo',{sessionId:session.id,turnId:diff.turn.id});if(!result.canceled){await refresh();setDiff(current=>current?.turn.id===diff.turn.id?{...current,turn:{...current.turn,undone:true}}:current);notify('本轮改动已撤销');}});
  const insertDiffFeedback=text=>{setDrafts(current=>({...current,[draftKey]:appendDiffFeedbackToDraft(current[draftKey],text)}));notify('已将代码批注填入输入框');setTimeout(()=>inputRef.current?.focus(),0);};
  const sendDiffFeedback=text=>act(async()=>{if(!session||!diff?.turn?.id||directoryBusy)return;const trimmed=String(text||'').trim();if(!trimmed)return;if(trimmed.length>200000)throw new Error('批注内容不能超过 200000 字符');if(!selectedModel)throw new Error(models.length?'请选择已配置的模型':'请先在设置中配置模型');await request('turn.start',{sessionId:session.id,input:trimmed,attachments:[]});clearDraft(diffDraftKey(session.id,diff.turn.id));setDiff(null);await refresh();nearBottom.current=true;});
  const select=item=>{setSelected(item.id);setProjectId(item.projectId);setPage('chat');setError('');};
  const openProject=id=>{
    setProjectId(id);setNewApprovalMode('on-request');setNewModel('');setNewEffort('default');setSelected(null);setPage('chat');setProjectsOpen(false);
  };
  const toggleSidebar=()=>{
    if(panelOpen&&compact){setSidebar(true);setShowWithPanel(!showSidebar)}
    else setSidebar(!sidebar);
  };
  const samples=[
    [Folder,'了解项目','了解这个项目的结构'],
    [SquarePen,'检查改动','帮我检查最近的代码改动'],
    [Files,'制定计划','/plan '],
    [Terminal,'排查测试','运行测试并分析失败原因']
  ];
  return <div className={page==='schedules'?'app-shell schedules':'app-shell'}>
    <header className="titlebar">
      <div className={'window-space'+(showSidebar?' expanded':'')}><IconButton icon={PanelLeft} label="切换侧栏" onClick={toggleSidebar}/></div>
      {page!=='chat'?<button className="back-chat" onClick={()=>setPage('chat')}><ArrowLeft size={16}/>返回工作区</button>:<>
        <div className="menu-wrapper breadcrumb">
          <button title={project?.path} aria-label="切换项目" aria-expanded={projectsOpen} onClick={()=>{setMenu(false);setProjectsOpen(!projectsOpen)}}>
            <span>{project?.name||'工作区'}</span><span>/</span><strong>{session?.title||'新聊天'}</strong><ChevronDown size={14}/>
          </button>
          {projectsOpen&&<div className="dropdown project-menu">
            {state.projects.map(item=><button key={item.id} title={item.path} onClick={()=>openProject(item.id)}><Folder size={15}/><span>{item.name}</span>{item.id===project?.id&&<Check size={14}/>}</button>)}
            <button onClick={()=>{setProjectsOpen(false);addProject()}}><Plus size={15}/>添加项目</button>
            {project&&<button className="delete-menu-item" disabled={directoryBusy||sending} onClick={()=>{setProjectsOpen(false);setRemoveProjectTarget(project)}}><FolderMinus size={15}/>移除当前项目</button>}
          </div>}
        </div>
        <div className="header-actions">{project&&<button className="subtle-button" aria-label="执行轨迹" title="执行轨迹" onClick={openTraceList}><Activity size={14}/><span>执行轨迹</span></button>}{session&&<><button className="subtle-button" aria-label="打开终端" title="打开终端" onClick={()=>act(()=>api.openTerminal(session.id))}><Terminal size={15}/><span>终端</span></button><div className="menu-wrapper"><IconButton icon={MoreHorizontal} label="聊天操作" onClick={()=>{setProjectsOpen(false);setMenu(!menu)}}/>{menu&&<div className="dropdown"><button onClick={()=>{setRename(session.id);setName(session.title);setMenu(false);}}><SquarePen size={15}/>重命名</button><button onClick={()=>{update({pinned:!session.pinned});setMenu(false);}}><Pin size={15}/>{session.pinned?'取消置顶':'置顶聊天'}</button><button onClick={()=>{update({archived:!session.archived});setMenu(false);}}><Archive size={15}/>{session.archived?'恢复聊天':'归档聊天'}</button><button className="delete-menu-item" disabled={!!activeTurn||sending} onClick={()=>{setMenu(false);setDeleteTarget(session);}}><Trash2 size={15}/>删除聊天</button></div>}</div></>}</div>
      </>}
    </header>
    <div className="workspace">
      {page==='schedules'?<ScheduledTasks projects={state.projects} sidebar={showSidebar} onProjectsChanged={refresh} onSettings={()=>setPage('settings')}/>:<>
      {showSidebar&&<WorkspaceNav {...{state,selected,project,archives,setArchives,select,openProject,addProject,newChat,setPage,searching,setSearching}} onDelete={setDeleteTarget} onRemoveProject={setRemoveProjectTarget}/>}
      <main className="main-panel">
        {page==='skills'?<SkillsPage projects={state.projects} project={project} notify={notify}/>:page==='settings'?<SettingsPage project={project} session={session} approvalMode={approvalMode} onError={setError} notify={notify} onSaved={()=>{refresh();request('config.get',project?{projectId:project.id}:{}).then(config=>{setModels(config.models);setDefaultModel(config.defaultModel);}).catch(failure=>setError(failure.message));}}/>:<>
          <div className="chat-workspace"><div className={'conversation'+(landing?' landing':'')}>
            {landing&&<h2 className="start-head"><BrandMark/>{project?'今天想做点什么？':'打开项目，开始工作'}</h2>}
            <div className="conversation-scroll" ref={viewport} onScroll={event=>{const e=event.currentTarget;nearBottom.current=e.scrollHeight-e.scrollTop-e.clientHeight<100;}}>
              {loading?<div className="empty-state"><LoaderCircle size={28} className="spin"/>正在连接 XhlCLI</div>:
                <div className="conversation-content">{session?.turns.map(turn=><Turn key={turn.id} turn={turn} session={session} latest={turn===latest}
                  files={turn.id===diff?.turn.id?diffFiles:null} onChanges={viewChanges} onTrace={openTurnTrace} notify={notify}
                  onPlan={async(planId,action,feedback)=>{await request('plan.respond',{sessionId:session.id,planId,action,feedback});await refresh();}}/>)}</div>}
            </div>
            <div className="composer-area">
              <ChangeDock turn={latest} project={project} stats={diff?.turn.id===latest?.id?stats:null} expanded={!!diff&&diff.turn.id===latest?.id}
                onToggle={()=>diff?.turn.id===latest?.id?setDiff(null):viewChanges(latest)} disabled={!!approvalSaving}
                onApproval={(approvalId,allow)=>act(async()=>{await request('approval.respond',{sessionId:session.id,approvalId,allow});await refresh();return true;})}/>
              <div className="composer" onDragOver={event=>event.preventDefault()} onDrop={event=>{event.preventDefault();appendFiles(Array.from(event.dataTransfer.files).map(file=>api.pathForFile(file)).filter(Boolean));}}>
              {attachments.length>0&&<div className="composer-attachments">{attachments.map((file,index)=><span key={file.path+index}>{file.type==='image'?<Image size={14}/>:<FileText size={14}/>}<span>{file.path.split('/').pop()}</span><button title="移除附件" aria-label={'移除附件 '+file.path.split('/').pop()} onClick={()=>setAttachments(current=>current.filter((_,i)=>i!==index))}><X size={12}/></button></span>)}</div>}
              {suggestions.length>0&&<div className="slash-menu"><div className="slash-menu-heading">指令<span>↑ ↓ 选择 · Enter / Tab 补全 · Esc 收起</span></div><div id="slash-commands" role="listbox" aria-label="斜杠指令" className="slash-options">{suggestions.map((item,index)=><button type="button" role="option" id={'slash-option-'+index} aria-selected={index===Math.min(commandIndex,suggestions.length-1)} key={item.command} onMouseDown={event=>event.preventDefault()} onMouseEnter={()=>setCommandIndex(index)} onClick={()=>chooseCommand(item)}><code>{item.command}</code><span>{item.description}</span></button>)}</div></div>}
              <textarea ref={inputRef} aria-label="任务输入" placeholder={landing?'描述任务，或输入 / 选择指令':'继续提问，或输入 / 选择指令'} title="Enter 发送 · Shift + Enter 换行" value={draft} onChange={event=>{setDraft(event.target.value);setCommandIndex(0);setDismissedCommand(null);}} onPaste={paste} onKeyDown={handleComposerKey} aria-autocomplete="list" aria-controls={suggestions.length?'slash-commands':undefined} aria-expanded={suggestions.length>0} aria-activedescendant={suggestions.length?'slash-option-'+Math.min(commandIndex,suggestions.length-1):undefined} rows={1}/>
              <div className="composer-toolbar"><IconButton icon={Plus} label="添加文件或图片" onClick={chooseFiles}/><ComposerControls key={draftKey+':'+project?.id} models={models} model={selectedModel} effort={reasoningEffort} onModel={model=>changeModelSettings({model})} onEffort={reasoningEffort=>changeModelSettings({reasoningEffort})} approvalMode={approvalMode} onApproval={changeApprovalMode} approvalDisabled={!project||loading||sending||!!approvalSaving||activeTurn?.status==='canceling'} modelDisabled={loading||sending||modelSaving} approvalSaving={!!approvalSaving} modelSaving={modelSaving} onSettings={()=>setPage('settings')} onDone={()=>inputRef.current?.focus()}/>{activeTurn?<button className="send-button stop" aria-label="停止执行" title="停止执行" disabled={activeTurn.status==='canceling'} onClick={()=>act(async()=>{await request('turn.cancel',{sessionId:session.id});await refresh();})}><Square size={15} fill="currentColor"/></button>:<button className="send-button" aria-label="发送任务" title="发送任务" disabled={!draft.trim()||!project||sending||!!approvalSaving||modelSaving||directoryBusy} onClick={send}>{sending?<LoaderCircle size={19} className="spin"/>:<ArrowUp size={21}/>}</button>}</div>
            </div>
            {directoryBusy&&!activeTurn&&<p className="composer-footnote">当前项目已有任务运行，输入已保留</p>}
            </div>
            {landing&&<div className="prompt-suggestions">{!project?<button className="primary" onClick={addProject}><FolderOpen size={17}/>打开项目</button>:samples.map(([Icon,label,text])=><button key={label} title={text} onClick={()=>{setDraft(text);inputRef.current?.focus()}}><Icon size={15}/>{label}</button>)}</div>}
          </div>
          {diff&&<DiffReviewPanel key={(session?.id||'anon')+':'+(diff.turn?.id||'none')} diff={diff} diffLoading={diff.loading} sessionId={session?.id} directoryBusy={directoryBusy} onClose={()=>setDiff(null)} onUndo={undo} onOpenFile={filePath=>act(()=>api.openFile(session.id,filePath))} onInsertFeedback={insertDiffFeedback} onSendFeedback={sendDiffFeedback}/>}
          {traceTarget&&!diff&&<TracePanel target={traceTarget} projectId={project?.id} sessionId={session?.id} onClose={()=>setTraceTarget(null)} notify={notify}/>}
          </div></>}
      </main>
      </>}
    </div>
    {error&&<div className="error-banner" role="alert"><AlertCircle size={18}/><span>{error}</span><button onClick={()=>act(refresh)} title="刷新状态"><RefreshCw size={16}/></button><button onClick={()=>setError('')} aria-label="关闭错误"><X size={16}/></button></div>}
    {toast&&<div className="toast" role="status"><Check size={16}/>{toast}</div>}
    {searching&&<SessionSearch state={state} archives={archives} onSelect={item=>{setArchives(!!item.archived);select(item);}} onClose={()=>setSearching(false)}/>}
    {deleteTarget&&<DeleteSessionDialog session={state.sessions.find(item=>item.id===deleteTarget.id)||deleteTarget} onDelete={deleteSession} onClose={()=>setDeleteTarget(null)}/>}
    {removeProjectTarget&&<RemoveProjectDialog project={removeProjectTarget} sessions={state.sessions.filter(item=>item.projectId===removeProjectTarget.id)} onRemove={removeProject} onClose={()=>setRemoveProjectTarget(null)}/>}
    {rename&&<div className="modal-backdrop"><form className="rename-dialog" onSubmit={event=>{event.preventDefault();act(async()=>{await request('session.update',{sessionId:rename,title:name});await refresh();setRename(null);});}}><h2>重命名聊天</h2><input autoFocus aria-label="聊天标题" maxLength={160} value={name} onChange={event=>setName(event.target.value)}/><div><button type="button" onClick={()=>setRename(null)}>取消</button><button className="primary" type="submit">保存</button></div></form></div>}
  </div>;
}

function SettingsPage({project,session,approvalMode,onError,notify,onSaved}){
  const [config,setConfig]=useState(null),[provider,setProvider]=useState('deepseek'),[form,setForm]=useState({model:'',baseUrl:'',apiKey:''}),[busy,setBusy]=useState('');
  const context=session?{sessionId:session.id}:project?{projectId:project.id}:{};
  useEffect(()=>{request('config.get',context).then(setConfig).catch(failure=>onError(failure.message));},[project?.id,session?.id]);
  useEffect(()=>{const item=config?.providers.find(item=>item.id===provider);if(item)setForm({model:item.model,baseUrl:item.baseUrl,apiKey:''});},[provider,config]);
  const current=config?.providers.find(item=>item.id===provider);
  const save=async()=>{setBusy('save');try{const updated=await request('config.save',{...context,provider,...form});setConfig(updated);notify('配置已保存');onSaved();}catch(failure){onError(failure.message);}finally{setBusy('');}};
  const test=async()=>{setBusy('test');try{await request('config.test',{...context,model:provider+':'+current.model});notify('连接成功');}catch(failure){onError(failure.message);}finally{setBusy('');}};
  return <div className="settings-scroll"><div className="settings-content"><h1>模型与连接</h1><p className="settings-intro">连接你使用的模型，继续熟悉的编程工作。</p><h2>模型提供方</h2><div className="provider-tabs">{['deepseek','openai','anthropic','ollama'].map(item=><button key={item} className={provider===item?'selected':''} onClick={()=>setProvider(item)}>{({deepseek:'DeepSeek',openai:'OpenAI',anthropic:'Anthropic',ollama:'Ollama'})[item]}</button>)}</div>
    <div className="settings-group"><div className="setting-row"><div><strong>连接状态</strong><p>当前项目生效的配置来源：{current?.source||'正在读取'}</p></div><span className={'connection-badge '+(current?.configured?'configured':'')}><span/>{current?.configured?'已配置':'尚未配置'}</span></div><label className="setting-row"><div><strong>模型名称</strong><p>输入提供方支持的模型标识</p></div><input aria-label="模型名称" value={form.model} onChange={event=>setForm({...form,model:event.target.value})}/></label><label className="setting-row"><div><strong>服务地址</strong><p>沿用 XhlCLI 的 Provider 协议</p></div><input aria-label="服务地址" value={form.baseUrl} onChange={event=>setForm({...form,baseUrl:event.target.value})}/></label>{provider!=='ollama'&&<label className="setting-row"><div><strong>API Key</strong><p>留空保留已保存的密钥</p></div><input aria-label="API Key" type="password" autoComplete="off" placeholder={current?.configured?'已配置 · 输入可替换':'输入 API Key'} value={form.apiKey} onChange={event=>setForm({...form,apiKey:event.target.value})}/></label>}</div>
    <div className="settings-actions"><span>保存到 XhlCLI 全局配置；环境变量与项目配置优先。</span><button disabled={!!busy||!current?.configured} onClick={test}>{busy==='test'?<LoaderCircle size={15} className="spin"/>:<RefreshCw size={15}/>}测试已保存配置</button><button className="primary" disabled={!!busy||!form.model||!form.baseUrl} onClick={save}>{busy==='save'?'正在保存…':'保存配置'}</button></div><p className="test-note">连接测试会向当前模型发送一次简短请求。修改后请先保存。</p>
    <h2>工作区</h2><div className="settings-group"><div className="setting-row"><div><strong>当前项目</strong><p>{project?.path||'尚未选择项目'}</p></div><Folder size={20}/></div><div className="setting-row"><div><strong>工具权限</strong><p>{approvalMode==='auto'?'当前聊天自动批准工具调用（含命令执行）；计划仍需你确认，路径保护仍有效。':'当前聊天需要权限的操作由你确认；可在输入框切换审批模式。'}</p></div><span className="value-text"><ShieldCheck size={16}/>{approvalMode==='auto'?'帮我审批':'按需审批'}</span></div><div className="setting-row"><div><strong>界面语言</strong><p>应用界面与操作提示</p></div><span>简体中文</span></div><div className="setting-row"><div><strong>本地会话</strong><p>消息和工具记录保存在本机，重新打开后可继续。</p></div><span className="value-text"><Check size={16}/>自动保存</span></div></div>
    <footer className="settings-footer">XhlCLI Desktop<span>由现有 XhlCLI 引擎提供能力</span></footer></div></div>;
}

createRoot(document.getElementById('root')).render(<App/>);
