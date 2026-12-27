import React,{useEffect,useRef,useState} from "react";
import type {Props} from "./Drive";
import {FolderSync,directoryPicker,type Plan,type Copy} from "./folderSync";

export function DriveSync({request,id,refresh,lock,disabled}:{request:Props["request"],id:number,refresh:()=>Promise<void>,lock:(value:boolean)=>void,disabled:boolean}){
 const current=useRef<FolderSync|null>(null),timer=useRef<number>(undefined),active=useRef(false);
 const [plan,set]=useState<Plan>(),[status,tell]=useState(""),[error,warn]=useState("");
 const [running,busy]=useState(false),[watching,watch]=useState(false);
 function cancel(){
   active.current=false;
   window.clearTimeout(timer.current);
   current.current?.stop();current.current=null;
   lock(false)
 }
 function stop(){
   cancel();busy(false);watch(false);set(undefined);
   tell("Stopped. Review unfinished copies before restarting.");
   refresh().catch(()=>warn("Refresh Drive to check access."))
 }
 useEffect(()=>()=>cancel(),[]);
 async function run(action:"choose"|"once"|"auto"|"repeat"|"review"|Copy){
   if(active.current||disabled)return;
   active.current=true;lock(true);busy(true);warn("");tell("Checking folder…");
   let sync=current.current;
   try{
    if(action==="choose"){
      const handle=await directoryPicker!.call(window,{mode:"readwrite"});
      if(!active.current)return;
      sync=new FolderSync(request,id,handle,t=>{if(sync===current.current)tell(t)});
      current.current=sync
    }
    if(!sync)return;
    const automatic=action==="auto"||action==="repeat";
    const changes=action==="repeat"?await sync.preview(true):plan;
    let count=0;
    if(typeof action==="object")count=await sync.keepBoth(action);
    else if(changes&&action!=="review"&&action!=="choose")count=await sync.apply(changes);
    if(current.current!==sync)return;
    if(count)await refresh();
    const next=(action==="repeat"&&!count)?changes!:await sync.preview(automatic);
    if(current.current!==sync)return;
    set(next);
    tell((count?count+" copied. ":"")+next.same+" matching. "+(automatic?"Checking every minute while this folder stays open.":"Review the list before copying."));
    if(automatic){
      watch(true);timer.current=window.setTimeout(()=>run("repeat"),60000)
    }
   }catch(e){
     if(current.current!==sync||!active.current)return;
     cancel();watch(false);set(undefined);tell("");
     if(!(e instanceof DOMException&&e.name==="AbortError"))warn((e instanceof Error?e.message:"Sync failed.")+" Check Drive for unfinished uploads and the device for empty files. Review again to retry.");
     refresh().catch(()=>{})
   }finally{
     if(current.current===sync||!active.current){
       busy(false);active.current=false;
       if(!current.current||!(action==="auto"||action==="repeat"))lock(false)
     }
   }
 }
 return <details className="folderSync">
  <summary>Sync a device folder {watching?"· Active":running?"· Working":""}</summary>
  {!directoryPicker?<p>Open Drive in a desktop browser with folder access, such as Chrome or Edge. Use Upload and Download for individual files here.</p>:<>
   <p>Copy missing files both ways between this private Drive folder and a folder you choose. Use a dedicated folder. Supported documents, photos, media and ZIPs at the top level only. No automatic replacements or deletions.</p>
   {!plan&&!running&&<button disabled={disabled} onClick={()=>run("choose")}>Choose folder and review</button>}
   {error&&<p role="alert">{error}</p>}
   {status&&<p role="status">{status}</p>}
   {(running||plan)&&<button onClick={stop}>Stop sync</button>}
   {plan&&<><h4>Device · {current.current?.label}</h4>
    <p>{plan.copies.length} to copy · {plan.conflicts.length} conflicts · {plan.blocked.length} skipped</p>
    <div className="syncPlan">
     {plan.copies.map(c=><p key={c.name}>{c.file?"To Drive":"To device"} · {c.name}</p>)}
     {plan.conflicts.map(c=><section key={c.name}><b>Different versions · {c.name}</b>
       {!watching&&<button disabled={running||disabled} onClick={()=>run(c)}>Save separate copies</button>}</section>)}
     {!!plan.blocked.length&&<p>Skipped · {plan.blocked.join(", ")}</p>}
    </div>
    {!watching&&<>
      <p>Sync every minute also copies future additions. Removing a file on one side during an active session leaves the other copy alone. A fresh review may offer to copy it back.</p>
      <div className="group">
       <button disabled={running||disabled} onClick={()=>run("review")}>Review again</button>
       <button disabled={running||disabled||!plan.copies.length} onClick={()=>run("once")}>Sync once</button>
       <button disabled={running||disabled} onClick={()=>run("auto")}>Sync every minute</button>
      </div>
    </>}
   </>}
  </>}
 </details>
}
