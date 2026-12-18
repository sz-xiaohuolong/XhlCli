import React,{useEffect,useLayoutEffect,useRef,useState} from 'react';
import {Check,ChevronDown,ShieldCheck,Hand,LoaderCircle,RotateCcw,Settings,Box,Orbit,Cloud,Server} from 'lucide-react';
import './composer-controls.css';

const labels={default:'默认',none:'关闭',low:'低',medium:'中',high:'高',max:'最高'};
const permissions=[
  {id:'on-request',label:'按需审批',description:'需要权限的工具操作先由你确认。',icon:Hand},
  {id:'auto',label:'帮我审批',description:'自动批准工具调用（含命令执行）及等待中的工具审批。计划仍需你确认，路径保护仍有效。',icon:ShieldCheck}
];
function ModelIcon({provider}){
  const Icon=({deepseek:Cloud,openai:Orbit,ollama:Server})[provider]||Box;
  return <Icon className={'model-icon '+provider} size={17} aria-hidden="true"/>;
}

// 只平移整层，不在每个动画帧重绘星点；两个相同半幅无缝衔接。
function stars(n,near){
  return Array.from({length:n},(_,i)=><i key={i} style={{
    '--x':(i*37+3)%100+'%','--y':(11+(17*i*i+53*i+23)%72)+'%',
    '--size':(near?(i%4===0?3.3:2.4):1.5)+'px','--alpha':near ? .92 : .64
  }}/>);
}
const layers=[['silk'],['gleam'],['dust',stars(24,false)],['flecks',stars(14,true)]];
function Flow(){return <div className="nebula" aria-hidden="true">{layers.map(([name,points])=><span className={'currentFlow '+name} key={name}><span>{points}</span><span>{points}</span></span>)}</div>}

export function ComposerControls({models,model,effort,onModel,onEffort,approvalMode,onApproval,approvalDisabled,modelDisabled,approvalSaving,modelSaving,onSettings,onDone}){
  const [open,setOpen]=useState(null),[preview,setPreview]=useState(null);
  const root=useRef(null),permissionButton=useRef(null),modelButton=useRef(null),panel=useRef(null),drag=useRef(null);
  const selected=models.find(item=>item.id===model),levels=selected?.reasoningEfforts||[];
  const defaultLevel=levels.includes('high')&&selected?.provider==='deepseek'?'high':levels.includes('medium')?'medium':levels[0];
  const index=Math.max(0,levels.indexOf(effort==='default'?defaultLevel:effort));
  const max=levels.length-1,position=preview??index;
  const displayed=preview==null?effort:levels[Math.round(preview)];
  const levelLabel=displayed==='default'?'默认 · '+labels[defaultLevel]:labels[displayed];
  const close=(restore=false)=>{
    if(restore)(open==='permission'?permissionButton:modelButton).current?.focus();
    drag.current=null;setOpen(null);setPreview(null);
  };
  useEffect(()=>{
    if(!open)return;
    const outside=event=>{if(!root.current?.contains(event.target))close()};
    const escape=event=>{if(event.key==='Escape'){event.preventDefault();event.stopPropagation();close(true)}};
    document.addEventListener('pointerdown',outside);document.addEventListener('keydown',escape,true);
    return()=>{document.removeEventListener('pointerdown',outside);document.removeEventListener('keydown',escape,true)};
  },[open]);
  useLayoutEffect(()=>{
    if(!open)return;
    const el=panel.current,button=open==='model'?modelButton.current:permissionButton.current;
    const positionPanel=()=>{
      const r=button.getBoundingClientRect();
      el.style.maxHeight=Math.max(110,r.top-18)+'px';
      const x=open==='model'?r.left:r.right-el.offsetWidth;
      el.style.left=Math.max(10,Math.min(x,window.innerWidth-el.offsetWidth-10))+'px';
      el.style.bottom=(window.innerHeight-r.top+8)+'px';
    };
    positionPanel();
    const observer=new ResizeObserver(positionPanel);observer.observe(root.current.closest('.composer-area'));observer.observe(button);
    window.addEventListener('resize',positionPanel);
    return()=>{observer.disconnect();window.removeEventListener('resize',positionPanel)};
  },[open,model]);
  useEffect(()=>{drag.current=null;setPreview(null)},[model,effort]);
  const toggle=(value,event)=>{
    if(open===value){close();return}
    setOpen(value);setPreview(null);
    if(event.detail===0)requestAnimationFrame(()=>panel.current?.querySelector('[aria-pressed=true],button:not(:disabled)')?.focus());
  };
  const keyboard=event=>{
    if(event.target.type==='range'||!['ArrowDown','ArrowUp','Home','End'].includes(event.key))return;
    const buttons=[...panel.current.querySelectorAll('[data-option]:not(:disabled)')];if(!buttons.length)return;
    event.preventDefault();const i=buttons.indexOf(document.activeElement);
    buttons[event.key==='Home'?0:event.key==='End'?buttons.length-1:(i+(event.key==='ArrowDown'?1:-1)+buttons.length)%buttons.length].focus();
  };
  const commit=async value=>{
    if(modelDisabled||value==null)return;
    drag.current=null;
    if(value!==effort)await onEffort(value);
    setPreview(null);
  };
  const keyLevel=e=>{
    const current=Math.round(position);
    const next={ArrowRight:current+1,ArrowUp:current+1,ArrowLeft:current-1,ArrowDown:current-1,Home:0,End:max}[e.key];
    if(next==null)return;
    e.preventDefault();setPreview(Math.max(0,Math.min(max,next)));
  };
  return <div className="composer-controls" ref={root} onBlur={event=>{if(event.relatedTarget&&!event.currentTarget.contains(event.relatedTarget))close()}}>
    <button ref={modelButton} className="composer-chip model-chip" aria-label="模型与推理强度" aria-expanded={open==='model'} aria-haspopup="dialog" disabled={modelDisabled} onClick={event=>toggle('model',event)}>
      <ModelIcon provider={selected?.provider}/><span className="composer-model-name" title={selected?.modelName}>{selected?.modelName||(models.length?'选择模型':'配置模型')}</span>
      {levels.length>0&&<span className="effort-value">{labels[displayed]}</span>}{modelSaving?<LoaderCircle size={14} className="spin"/>:<ChevronDown size={14}/>}
    </button>
    <button ref={permissionButton} className={'composer-chip permission-chip'+(approvalMode==='auto'?' automatic':'')} title={approvalMode==='auto'?'帮我审批':'按需审批'} aria-label="审批模式" aria-expanded={open==='permission'} aria-haspopup="dialog" disabled={approvalDisabled} onClick={event=>toggle('permission',event)}>
      {approvalSaving?<LoaderCircle size={17} className="spin"/>:<ShieldCheck size={17}/>}<span>{approvalMode==='auto'?'帮我审批':'按需审批'}</span><ChevronDown size={14}/>
    </button>
    {open==='permission'&&<div ref={panel} className="composer-popover permission-popover" role="dialog" aria-label="选择审批模式" onKeyDown={keyboard}>
      <div className="popover-heading">如何批准助手操作？<small>仅当前聊天</small></div>
      {permissions.map(({id,label,description,icon:Icon})=><button type="button" data-option key={id} className="permission-option" aria-pressed={approvalMode===id} disabled={approvalDisabled} onClick={async()=>{if(await onApproval(id))close(true)}}>
        <Icon size={19}/><span>{label}<small>{description}</small></span>{approvalMode===id&&<Check size={16}/>}
      </button>)}
    </div>}
    {open==='model'&&<div ref={panel} className="composer-popover model-popover" role="dialog" aria-label="模型与推理设置" onKeyDown={keyboard}>
      <div className="popover-heading">模型<small>当前聊天 · 下一轮生效</small></div>
      <div className="model-options">{models.map(item=><button data-option key={item.id} aria-pressed={model===item.id} disabled={modelDisabled} onClick={()=>{if(item.id!==model)onModel(item.id)}} title={item.id}>
        <ModelIcon provider={item.provider}/><span>{item.modelName}</span>{model===item.id&&<>{levels.length>0&&<b className="effort-value">{labels[displayed]}</b>}<Check size={16}/></>}
      </button>)}</div>
      {!models.length?<p className="effort-help">先在设置里连接一个模型。</p>:selected&&<div className="tune">
        <div className="effort-heading">推理强度{levels.length>0&&<><b className="effort-value">{levelLabel}</b><button aria-label="恢复默认推理强度" title="恢复默认推理强度" disabled={modelDisabled||effort==='default'} onClick={()=>commit('default')}><RotateCcw size={15}/></button></>}</div>
        {max>0?<>
          <div className={'meter'+(drag.current!=null?' dragging':'')} data-off={levels[position]==='none'} style={{'--progress':position/max}}>
            <Flow/><div className="knob"/>
            <input type="range" min="0" max={max} step="any" aria-label="推理强度" aria-valuetext={levelLabel} value={position} disabled={modelDisabled}
              onPointerDown={e=>{if(e.button===0){drag.current=e.pointerId;e.currentTarget.setPointerCapture(e.pointerId)}}}
              onChange={e=>{const value=e.target.valueAsNumber;if(drag.current!=null)setPreview(value);else commit(levels[Math.round(value)])}}
              onPointerUp={e=>{if(e.pointerId===drag.current)commit(levels[Math.round(e.currentTarget.valueAsNumber)])}}
              onPointerCancel={()=>{drag.current=null;setPreview(null)}} onKeyDown={keyLevel}
              onKeyUp={e=>{if(preview!=null&&['ArrowLeft','ArrowRight','ArrowUp','ArrowDown','Home','End'].includes(e.key))commit(levels[Math.round(preview)])}}/>
          </div>
          <div className="effort-steps">{levels.map((value,i)=><button key={value} disabled={modelDisabled} aria-label={'推理强度：'+labels[value]} aria-pressed={Math.round(position)===i} onClick={()=>commit(value)}>{labels[value]}</button>)}</div>
        </>:<p className="effort-help">该模型暂未接入可调推理强度。</p>}
      </div>}
      <div className="model-foot"><button onClick={()=>{close();onSettings()}}><Settings size={16}/>模型设置</button><button onClick={()=>{close();onDone()}}>完成</button></div>
    </div>}
  </div>;
}
