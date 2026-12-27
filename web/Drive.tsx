import React,{useState,useEffect,useRef} from "react";
import {Folder,RefreshCw,Trash2,Download} from "lucide-react";
import "./drive.css";
import {DriveSync} from "./DriveSync";

export type Doc={digest?:string,id:number,name:string,author:string,received:number,size:number,trash:boolean};
export type Dir={parent:number|null,id:number,name:string,creator:string,manage:boolean,upload:boolean,cap:number,files:Doc[],grants:{user:string,contribute:boolean}[]};
type Transfer={id:number,name:string,size:number,sender:string,recipient:string,until:number};
export type Listing={transfers?:Transfer[],folders:Dir[],used:number,quota:number};
export type Props={request:(path:string,init?:RequestInit)=>Promise<Response>,user:string,viewer:boolean};
const chunk=1048576;
export const fmt=(n:number)=>n>=1024*chunk?(n/1024/chunk).toFixed(2)+" GiB":n<1024?n+" B":n<chunk?Math.ceil(n/1024)+" KiB":(n/chunk).toFixed(2)+" MiB";
export function Drive({request,user,viewer,initial,showPhotos}:Props&{initial:number,showPhotos:(id:number)=>void}){
 const [data,set]=useState<Listing>(),[current,select]=useState(initial),[busy,wait]=useState(false);
 const [error,warn]=useState(""),[note,tell]=useState(""),[bin,trash]=useState(false);
 const [pending,ask]=useState<{action:string,id?:number,label:string}>();
 const [retry,retain]=useState<{file:File,id:number,folder:number}>();
 const [syncing,lockSync]=useState(false);
 const [query,search]=useState("");
 const term=query.trim().toLowerCase();
 const [sending,send]=useState<number>();
 const [progress,show]=useState<number>(),stop=useRef(false);
 const folder=data?.folders.find(f=>f.id===current);
 const children=data?.folders.filter(f=>f.parent===(folder?.id??null))??[];
 const parent=data?.folders.find(f=>f.id===folder?.parent);
 const rows=folder?.files.filter(f=>f.trash===bin)??[];
 const visible=rows.filter(d=>d.name.toLowerCase().includes(term));
 const results=!folder&&term?data?.folders.filter(f=>f.name.toLowerCase().includes(term)||f.files.some(d=>!d.trash&&d.name.toLowerCase().includes(term))):undefined;
 const reserved=folder?.files.reduce((n,f)=>n+f.size,0)??0;
 async function load(){
   const next:Listing=await (await request("drive")).json();
   if(current&&pending?.action!=="remove"&&!next.folders.some(f=>f.id===current)){select(0);warn("Folder unavailable. Check sharing or refresh Drive.")}
   set(next);ask(undefined);
 }
 async function run(fn:()=>Promise<void>){
   if(busy)return;
   wait(true);warn("");tell("");stop.current=false;
   try{await fn()}catch(e){warn(e instanceof Error?e.message:"Connection lost. Refresh Drive.")}
   finally{show(undefined);try{await load()}catch{warn("Cannot refresh Drive. Check your connection and sign in again if needed.")}wait(false)}
 }
 useEffect(()=>{run(async()=>{});return ()=>{stop.current=true}},[]);
 async function change(action:string,values:object={}){
   const response=await request("drive",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({folder:current,action,...values})});
   return (await response.json()).id as number;
 }
 function open(id:number,term=""){search(term);send(undefined);retain(undefined);select(id);trash(false);ask(undefined);warn("");tell("")}
 function upload(file:File,previous?:Doc){
  run(async()=>{
   if(!file.size||file.size>8192*chunk)throw Error("Choose a nonempty file up to 8 GiB.");
   if(previous&&(file.name!==previous.name||file.size!==previous.size))throw Error("Select the original file with the same name and size.");
   if(!previous&&rows.some(d=>d.name.toLowerCase()===file.name.toLowerCase()))throw Error("This name is already in use. Resume an unfinished upload or rename your file first.");
   const id=previous?.id??await change("upload",{name:file.name,size:file.size});
   if(!previous)retain({file,id,folder:current});
   for(let start=0;start<file.size;start+=chunk){
     if(stop.current){tell("Paused. Choose Resume and select the same file.");return}
     const path="drive/"+id+"/"+start/chunk,part=file.slice(start,start+chunk);
     show(Math.floor(start*100/file.size));
     if(previous&&start<previous.received){
       tell("Checking saved parts…");
       const saved=new Uint8Array(await (await request(path)).arrayBuffer());
       const local=new Uint8Array(await part.arrayBuffer());
       if(saved.length!==local.length||!saved.every((v,i)=>local[i]===v))throw Error("Saved parts do not match. Choose the original file or discard this upload.");
     }else{
       tell("Uploading "+file.name);
       await request(path,{method:"POST",headers:{"Content-Type":"application/octet-stream"},body:part});
     }
   }
   retain(undefined);tell("Uploaded "+file.name);
  })
 }
 function download(file:Pick<Doc,"id"|"name"|"size">,route="drive"){
   run(async()=>{
     type Sink={write:(part:Blob)=>Promise<void>,close:()=>Promise<void>,abort:()=>Promise<void>};
     const picker=(window as Window & {showSaveFilePicker?:(o:{suggestedName:string})=>Promise<{createWritable:()=>Promise<Sink>}>}).showSaveFilePicker;
     let sink:Sink|undefined;
     if(file.size>128*chunk){
       if(!picker)throw Error("For files over 128 MiB, open the dashboard in a desktop browser with Save As support, such as Chrome or Edge.");
       sink=await (await picker.call(window,{suggestedName:file.name})).createWritable();
     }
     const parts:Blob[]=[];
     try{
       for(let start=0;start<file.size;start+=chunk){
       if(stop.current){tell("Download canceled.");return}
       tell("Downloading "+file.name);show(Math.floor(start*100/file.size));
       const part=await (await request(route+"/"+file.id+"/"+start/chunk)).blob();
       if(part.size!==Math.min(chunk,file.size-start))throw Error("Incomplete download. Try again.");
       if(sink)await sink.write(part);else parts.push(part);
     }
     if(sink){
       if(stop.current)return;
       await sink.close();sink=undefined;tell("Download saved.");return
     }
     }finally{if(sink)await sink.abort().catch(()=>{})}
     const link=document.createElement("a");
     link.href=URL.createObjectURL(new Blob(parts));link.download=file.name;link.click();
     setTimeout(()=>URL.revokeObjectURL(link.href),30000);tell("Download sent to the browser.");
   })
 }
 function picker(text:string,item?:Doc){
   return <label className="pick">{text}<input aria-label={text} type="file" onChange={e=>{
     const file=e.target.files?.[0];e.target.value="";if(file)upload(file,item)
   }}/></label>
 }
 return <div className="drive">
  <section><h3>Hostia Drive</h3><button disabled={busy} onClick={()=>run(async()=>{})}><RefreshCw size={15}/>Refresh Drive</button></section>
  {data&&<><p>{fmt(data.used)} of {data.quota} MiB reserved across Files, Drive and Sites</p><progress value={data.used} max={data.quota*chunk}/></>}
  {error&&<p role="alert">{error}</p>}{note&&<p role="status">{note}</p>}
  {retry&&retry.folder===current&&folder?.upload&&!busy&&rows.map(d=>d.id===retry.id&&d.received<d.size&&d.author===user&&<div key={d.id} className="group"><button onClick={()=>upload(retry.file,d)}>Retry upload</button><span>{d.name} · {fmt(d.received)} of {fmt(d.size)} saved</span></div>)}
  {progress!=null&&<div className="group"><span>{progress}%</span><progress aria-label="Transfer progress" value={progress} max={100}/><button onClick={()=>{stop.current=true}}>Stop transfer</button></div>}
  {folder?.manage&&!folder.grants.length&&!bin&&<DriveSync key={folder.id} id={folder.id} request={request} refresh={load} lock={lockSync} disabled={busy}/>}
  <fieldset disabled={busy||syncing}>
   {!!data?.transfers?.length&&<details open={!folder}>
    <summary>File transfers · {data.transfers.length}</summary>
    <p>Downloads expire at the time shown on this device. Saved copies stay with the recipient.</p>
    {data.transfers.map(t=><section key={t.id}>
     <div><b>{t.name}</b><small>{fmt(t.size)} · {t.sender===user?"To "+t.recipient:"From "+t.sender} · Until {new Date(t.until*1000).toLocaleString()}</small></div>
     <div className="group">
      {t.recipient===user&&<button onClick={()=>download(t,"transfers")}><Download size={15}/>Download transfer</button>}
      <button onClick={()=>run(async()=>{await change("cancel-transfer",{id:t.id});tell("Transfer ended.")})}>{t.sender===user?"Cancel transfer":"Decline transfer"}</button>
     </div>
    </section>)}
   </details>}
   {!!data?.folders.length&&<input className="driveSearch" type="search" aria-label="Search Drive" placeholder={folder?"Filter files here":"Find a folder or file"} value={query} onChange={e=>search(e.target.value)}/>}
   {results?<>{!results.length&&<p>No matching folders or files.</p>}
    {results.map(f=>{
      const matches=f.files.filter(d=>!d.trash&&d.name.toLowerCase().includes(term));
      return <button className="dir" key={f.id} onClick={()=>open(f.id,matches.length?query:"")}><Folder size={20}/><span>{f.name}<small>{f.creator} · {matches.length?matches.slice(0,3).map(d=>d.name).join(", ")+(matches.length>3?" …":""):"Folder"}</small></span></button>
    })}
   </>:!folder?<><p>New folders are private to your account. Sharing a folder gives access to all its completed files.</p>
    {!viewer&&<form onSubmit={e=>{e.preventDefault();const name=new FormData(e.currentTarget).get("folderName");run(async()=>open(await change("create",{name})))}}>
      <label>Folder name<input required maxLength={64} name="folderName" placeholder="Family photos"/></label><button className="primary">Create folder</button>
    </form>}
    {children.map(f=><button className="dir" key={f.id} onClick={()=>open(f.id)}><Folder size={20}/><span>{f.name}<small>{f.creator===user?(f.grants.length?"Shared by you":"Your folder"):"From "+f.creator} · {f.upload?"Can upload":"Read only"}</small></span></button>)}
    {!data?.folders.length&&!busy&&<p>No folders yet.</p>}</>:
    <div key={folder.id}>
     <section><button onClick={()=>open(0)}>All folders</button>{folder.manage&&<button onClick={()=>{trash(!bin);search("");ask(undefined)}}><Trash2 size={15}/>{bin?"Back to files":"Recycle bin"}</button>}</section>
     {parent&&<button onClick={()=>open(parent.id)}>Up to {parent.name}</button>}
     <section><h3>{folder.name}</h3>
      {!bin&&<button onClick={()=>showPhotos(folder.id)}>Open in Photos</button>}
     </section>
     {folder.manage&&<form onSubmit={e=>{e.preventDefault();const name=new FormData(e.currentTarget).get("child");run(async()=>open(await change("create",{name})))}}>
      <label>Private subfolder<input required maxLength={64} name="child" placeholder="Folder name"/></label><button>Create subfolder</button>
     </form>}
     {children.map(f=><button className="dir" key={f.id} onClick={()=>open(f.id)}><Folder size={20}/><span>{f.name}<small>{f.manage?(f.grants.length?"Shared":"Private"):"From "+f.creator}</small></span></button>)}
     {folder.manage&&<small>Sharing and limits apply only to this folder, excluding subfolders.</small>}
     <p>{folder.manage?(folder.grants.length?"Shared with "+folder.grants.length:"Private")+" · "+fmt(reserved)+" reserved":"Created by "+folder.creator}{folder.cap?" · "+folder.cap+" MiB limit":""}</p>
     {folder.manage&&!bin&&<details><summary>Sharing and storage</summary>
      <p>Use an exact username. Viewers always have read-only access. Contributors can upload and read every completed file.</p>
      <form onSubmit={e=>{e.preventDefault();const form=e.currentTarget,d=new FormData(form);run(async()=>{await change(String(d.get("permission")),{user:d.get("username")});form.reset();tell("Sharing updated.")})}}>
       <label>Username<input name="username" required maxLength={32}/></label>
       <label>Permission<select name="permission"><option value="read">Read only</option><option value="contribute">Read and upload</option></select></label>
       <button>Save access</button>
      </form>
      {folder.grants.map(g=><section key={g.user}><span>{g.user} · {g.contribute?"Read and upload":"Read only"}</span><button onClick={()=>run(async()=>{await change("revoke",{user:g.user});tell("Access removed.")})}>Revoke</button></section>)}
      <form onSubmit={e=>{e.preventDefault();const size=Number(new FormData(e.currentTarget).get("limit"));run(async()=>{await change("limit",{size});tell("Folder limit saved.")})}}>
       <label>Folder limit in MiB (0 uses hub limit)<input key={folder.cap} name="limit" type="number" min={0} max={1048576} defaultValue={folder.cap} required/></label><button>Save limit</button>
      </form>
      {!children.length&&!folder.files.length&&<button onClick={()=>ask({action:"remove",label:"Delete this empty folder and its permissions?"})}>Delete folder</button>}
     </details>}
     {folder.upload&&!bin&&<section>{picker("Upload to Drive")}<small>{folder.manage&&!folder.grants.length?"Private folder":"Shared folder"} · Up to 8 GiB · Check download support first</small></section>}
     {!("showSaveFilePicker" in window)&&<p>Use desktop Chrome or Edge to download files over 128 MiB.</p>}
     {bin&&<p>Deleted files still count toward storage. Restore returns a file to everyone with folder access.</p>}
     {pending&&<div className="confirm"><p>{pending.label}</p><div className="group"><button onClick={()=>ask(undefined)}>Cancel</button><button onClick={()=>run(async()=>{await change(pending.action,{id:pending.id});if(pending.action==="remove")open(parent?.id??0);tell("Permanently deleted.")})}>Delete permanently</button></div></div>}
     {!visible.length&&<p>{term?"No matching files.":bin?"Recycle bin is empty.":"No files here yet."}</p>}
     {visible.map(d=><div className="row" key={d.id}><b>{d.name}</b><p>{d.author} · {fmt(d.size)}{d.size!==d.received?" · "+fmt(d.received)+" uploaded":""}</p>
     <div className="group">{bin?<><button onClick={()=>run(async()=>{await change("restore",{id:d.id});tell("File restored.")})}>Restore</button><button onClick={()=>ask({id:d.id,action:"purge",label:"Permanently delete "+d.name+"?"})}>Delete forever</button></>:d.size===d.received?<><button onClick={()=>download(d)}><Download size={15}/>Download</button>
     {folder.manage&&<button aria-expanded={sending===d.id} onClick={()=>send(sending===d.id?undefined:d.id)}>Send file</button>}
     {folder.manage&&<button onClick={()=>run(async()=>{await change("trash",{id:d.id});tell("Moved to recycle bin.")})}>Move to bin</button>}</>:<>
     {folder.upload&&d.author===user&&picker("Resume",d)}
     {!viewer&&<button onClick={()=>ask({id:d.id,action:"discard",label:"Discard the unfinished upload of "+d.name+"?"})}>Discard upload</button>}</>}</div>
     {sending===d.id&&folder.manage&&!bin&&<div className="confirm">
      <b>Send only {d.name}</b>
      <p>The recipient can save this file until access expires. Other files and folder permissions stay unchanged.</p>
      <form onSubmit={e=>{
       e.preventDefault();
       const values=new FormData(e.currentTarget);
       run(async()=>{
        await change("send",{id:d.id,user:values.get("recipient"),seconds:Number(values.get("duration"))});
        send(undefined);tell("Sent. The recipient can open Drive and refresh to download. Manage access in File transfers.")
       })
      }}>
       <label>Recipient username<input name="recipient" required autoComplete="off"/></label>
       <label>Access lasts<select name="duration" defaultValue="3600"><option value="900">15 minutes</option><option value="3600">1 hour</option><option value="86400">1 day</option><option value="604800">7 days</option></select></label>
       <button className="primary">Send to account</button>
      </form>
     </div>}
     </div>)}
    </div>}
  </fieldset>
 </div>
}
