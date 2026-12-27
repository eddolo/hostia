import React,{useEffect,useState} from "react";
import {DatabaseBackup} from "lucide-react";

type Summary={mirror:string|null,protected:boolean,daily:boolean,hours:number,keep:number,schedule_error:string|null,folder:string,running:boolean,error:string|null,entries:{protected:boolean|null,name:string,time:number,bytes:number,automatic:boolean}[]};
export function Backups({url,auth,platform}:{platform:string,url:string,auth:()=>Record<string,string>}){
 const windows=platform==="windows",android=platform==="android",mac=platform==="macos";
 const [data,set]=useState<Summary>(),[busy,wait]=useState(false),[error,fail]=useState("");
 const [check,setCheck]=useState<{name:string,second:boolean,message:string,failed?:boolean}>();
 const [recovery,choose]=useState<{name:string,second:boolean}>();
 async function restore(keep:boolean){
   if(!recovery||busy||data?.running)return;
   const {name,second}=recovery;
   wait(true);choose(undefined);
   setCheck({name,second,message:"Restoring into a separate folder…"});
   try{
     const r=await fetch(url+"/api/backups/restore",{method:"POST",headers:{...auth(),"Content-Type":"application/json"},
       body:JSON.stringify({name,second,keep})});
     if(!r.ok)throw Error(await r.text());
     const {inspection,folder}=await r.json();
     setCheck({name,second,message:(folder?"Recovered hub.sqlite3 in "+folder+". Keep this folder private. See Help → Restore before using it.":"Test restore passed. The temporary database was removed.")+
       " Running hub unchanged. "+(inspection.encrypted?"Encrypted":"Unencrypted")+" · Shared files "+inspection.files+" · Drive files "+inspection.documents});
   }catch(e){
     setCheck({name,second,failed:true,message:e instanceof Error?e.message:"Connection interrupted. Check Backups for a Recovered folder before retrying."});
   }finally{wait(false)}
 }
 async function verify(name:string,second:boolean){
   if(busy||data?.running)return;
   wait(true);
   choose(undefined);setCheck({name,second,message:"Checking file integrity…"});
   try{
     const r=await fetch(url+"/api/backups/check",{
       method:"POST",headers:{...auth(),"Content-Type":"application/json"},
       body:JSON.stringify({name,second})});
     if(!r.ok)throw Error(await r.text());
     const result:{encrypted:boolean,users:number,files:number,documents:number|null}=await r.json();
     const drive=result.documents===null?"":" · Drive files "+result.documents;
     setCheck({name,second,message:"Integrity check passed. "+(result.encrypted?"Encrypted":"Unencrypted")+
       " · Owner present · Other accounts "+result.users+" · Shared files "+result.files+drive+
       ". Nothing was restored."});
     if(result.encrypted===data?.protected)choose({name,second});
   }catch(e){
     setCheck({name,second,failed:true,message:e instanceof Error?e.message:"Check your connection and try again."});
   }finally{wait(false)}
 }
 async function refresh(action?:"create"|"schedule",plan?:{daily:boolean,hours:number,keep:number}){
   if(busy)return;
   wait(true);

   try{
     if(action){
       const r=await fetch(url+"/api/"+(action==="schedule"?"schedule":"backups"),{
         method:"POST",headers:{...auth(),"Content-Type":"application/json"},
         body:JSON.stringify(plan??{})});
       if(!r.ok)throw Error(await r.text());
     }
     const r=await fetch(url+"/api/backups",{headers:auth(),signal:AbortSignal.timeout(6000)});
     if(!r.ok)throw Error(await r.text());
     set(await r.json());fail("");
   }catch(e){fail(e instanceof Error?e.message:"Check the hub connection.")}
   finally{wait(false)}
 }
 useEffect(()=>{refresh()},[]);
 useEffect(()=>{
   if(!data||busy||error)return;
   const t=setTimeout(()=>refresh(),data.running?1200:30000);
   return ()=>clearTimeout(t);
 },[data,busy,error]);
 return <div className="backup">
 <section><h3>Local backups</h3><button disabled={busy} onClick={()=>refresh()}>Refresh backups</button></section>
 <p>Check a saved copy without restoring it. Backups include accounts, settings, messages and shared files. Keep linked media separately.</p>
 {(error||data?.error)&&<p role="alert">{error||data?.error}</p>}
 {data&&<>
 {data.mirror!=null&&<div className="protection"><h3>Second backup folder</h3><code>{data.mirror}</code><p>{data.protected?"New encrypted backups are copied here. Keep the drive connected and manage free space separately.":"Copying requires encrypted storage. Local backups remain available."}</p></div>}
 <div className="protection"><h3>{data.protected?"Storage encryption on":"Storage encryption off"}</h3>
 <p>{data.protected?"New backups use your hub passphrase. Older copies may be unencrypted.":mac?"The Mac preview stores your database and backups without encryption. The menu bar app cannot unlock encrypted hubs. Use test data only.":"Your database and new backups are unencrypted. Stop the hub and run "+(windows?"Protect Hostia.cmd":"hostia-hub --protect")+" to enable encryption."}</p>
 {mac?<p>Use Check local copy below. Before moving data, wait for backups to finish and choose Hostia → Stop hub and quit… in the menu bar. See Help → Mac preview.</p>:android?<p>After a backup finishes, use Export latest backup in the Android app. Verify the exported file on a computer before uninstalling.</p>:<p>For a separate file or an older passphrase, use {windows?"Check backup.cmd":"hostia-hub --check-backup"} to verify a saved copy. {windows&&"To recover on a fresh PC, stop the hub and open Restore backup.cmd in the extracted folder. "}See Help → Recovery before restoring.</p>}</div>
 <code>{data.folder}</code>
 <section><button className="primary" disabled={busy||data.running} onClick={()=>refresh("create")}><DatabaseBackup size={16}/>{data.running?"Backup busy…":"Back up now"}</button>
 </section>
 <Schedule key={[data.daily,data.hours,data.keep,data.schedule_error].join("-")} data={data} busy={busy} save={plan=>refresh("schedule",plan)}/>
 <div aria-live="polite">{data.running?"A backup or check is running. Wait for completion before stopping the hub.":data.entries.length===0?"No backups yet.":data.entries.length+" saved"}</div>
 {data.entries.map(b=><section className="savedCopy" key={b.name}><div><b>{new Date(b.time*1000).toLocaleString()}</b><p>{b.name}</p></div><span>{b.protected===null?"Unknown":b.protected?"Protected format":"Unencrypted"} · {b.automatic?"Automatic":"Manual"} · {(b.bytes/1048576).toFixed(2)} MiB</span>
 <div className="copyActions">
 <button disabled={busy||data.running} onClick={()=>verify(b.name,false)}>Check local copy</button>
 {data.mirror&&data.protected&&b.protected&&<button disabled={busy||data.running} onClick={()=>verify(b.name,true)}>Check second copy</button>}
 </div>
 {recovery?.name===b.name&&<div className="protection">
  <h3>Restore {recovery.second?"second":"local"} copy separately</h3>
  <p>Allow space for another database. A test removes its temporary copy after checking it. Your live hub and the backup stay in place.</p>
  {!android&&<p>Restore to new folder keeps a private copy under Backups, including old accounts and messages. Saved device access and the owner recovery kit are removed. No automatic switch or cleanup.</p>}
  <div className="copyActions">
   <button disabled={busy||data.running} onClick={()=>restore(false)}>Test restore</button>
   {!android&&<button disabled={busy||data.running} onClick={()=>restore(true)}>Restore to new folder</button>}
  </div>
 </div>}
 {check?.name===b.name&&<p className="copyResult" role={check.failed?"alert":"status"}><strong>{check.second?"Second copy":"Local copy"}</strong> {check.message}</p>}
 </section>)}
 </>}
 </div>
}

type Options={daily:boolean,hours:number,keep:number};
function Schedule({data,busy,save}:{data:Summary,busy:boolean,save:(value:Options)=>void}){
 const [hours,interval]=useState(data.hours),[keep,retain]=useState(data.keep);
 const last=data.entries.find(e=>e.automatic&&e.protected===data.protected);
 const due=last?(last.time+data.hours*3600)*1000:0;
 const total=data.entries.filter(e=>e.automatic).length;
 const prune=Math.max(0,total+1-keep);
 const disabled=busy||data.running;
 return <div className="protection">
  <h3>Automatic backups</h3>
  {data.schedule_error?<p role="alert">{data.schedule_error} Check the folder, then choose a schedule to replace the damaged settings.</p>:
   <p>{data.daily?"Every "+data.hours+" hours · Keep "+data.keep+" copies · "+(due>Date.now()?"Next due "+new Date(due).toLocaleString():"Due at the next check"):"Off · Manual backups are available."}</p>}
  <div className="group">
   <label>Interval<select value={hours} disabled={disabled} onChange={e=>interval(Number(e.target.value))}>
    {[6,12,24,48,168].map(h=><option key={h} value={h}>{h===168?"Weekly":h===24?"Daily":"Every "+h+" hours"}</option>)}
   </select></label>
   <label>Automatic copies to keep<select value={keep} disabled={disabled} onChange={e=>retain(Number(e.target.value))}>
    {Array.from({length:28},(_,i)=><option key={i} value={i+3}>{i+3}</option>)}
   </select></label>
  </div>
  <p>Checked at startup and every ten minutes while running. Saving checks immediately and can start a backup. Manual and second copies stay in place.</p>
  {prune>0&&<p role="status">After the next successful automatic backup, this limit removes the oldest {prune} local automatic {prune===1?"copy":"copies"}.</p>}
  <div className="group">
   <button className="primary" disabled={disabled||data.daily&&hours===data.hours&&keep===data.keep} onClick={()=>save({daily:true,hours,keep})}>{data.daily?"Save schedule":"Enable schedule"}</button>
   {data.daily&&<button disabled={disabled} onClick={()=>save({daily:false,hours:data.hours,keep:data.keep})}>Pause schedule</button>}
  </div>
 </div>
}
