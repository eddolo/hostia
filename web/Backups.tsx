import React,{useEffect,useState} from "react";
import {DatabaseBackup} from "lucide-react";

type Summary={mirror:string|null,protected:boolean,daily:boolean,folder:string,running:boolean,error:string|null,entries:{protected:boolean|null,name:string,time:number,bytes:number,automatic:boolean}[]};
export function Backups({url,auth,platform}:{platform:string,url:string,auth:()=>Record<string,string>}){
 const windows=platform==="windows",android=platform==="android",mac=platform==="macos";
 const [data,set]=useState<Summary>(),[busy,wait]=useState(false),[error,fail]=useState("");
 const [check,setCheck]=useState<{name:string,second:boolean,message:string,failed?:boolean}>();
 async function verify(name:string,second:boolean){
   if(busy||data?.running)return;
   wait(true);
   setCheck({name,second,message:"Checking file integrity…"});
   try{
     const r=await fetch(url+"/api/backups/check",{
       method:"POST",headers:{...auth(),"Content-Type":"application/json"},
       body:JSON.stringify({name,second})});
     if(!r.ok)throw Error(await r.text());
     const result:{encrypted:boolean,users:number,files:number,documents:number|null}=await r.json();
     const drive=result.documents===null?"":" · Drive files "+result.documents;
     setCheck({name,second,message:"Integrity check passed. "+(result.encrypted?"Encrypted":"Unencrypted")+
       " · Owner present · Other accounts "+result.users+" · Shared files "+result.files+drive+
       ". Nothing was restored. Test recovery separately."});
   }catch(e){
     setCheck({name,second,failed:true,message:e instanceof Error?e.message:"Check your connection and try again."});
   }finally{wait(false)}
 }
 async function refresh(action?:"create"|"toggle"){
   if(busy)return;
   wait(true);
   if(action==="toggle"&&data)set({...data,daily:!data.daily});
   try{
     if(action){
       const r=await fetch(url+"/api/"+(action==="toggle"?"schedule":"backups"),{
         method:"POST",headers:{...auth(),"Content-Type":"application/json"},
         body:JSON.stringify(action==="toggle"?{daily:!data?.daily}:{})});
       if(!r.ok)throw Error(await r.text());
     }
     const r=await fetch(url+"/api/backups",{headers:auth(),signal:AbortSignal.timeout(6000)});
     if(!r.ok)throw Error(await r.text());
     set(await r.json());fail("");
   }catch(e){if(action==="toggle")set(data);fail(e instanceof Error?e.message:"Check the hub connection.")}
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
 <label><input type="checkbox" checked={data.daily} disabled={busy||data.running} onChange={()=>refresh("toggle")}/>Daily backups</label></section>
 <p>Daily backups run while the hub is on. Hostia keeps the newest three automatic copies and all manual copies. See Help → Restore for recovery steps.</p>
 <div aria-live="polite">{data.running?"A backup or check is running. Wait for completion before stopping the hub.":data.entries.length===0?"No backups yet.":data.entries.length+" saved"}</div>
 {data.entries.map(b=><section className="savedCopy" key={b.name}><div><b>{new Date(b.time*1000).toLocaleString()}</b><p>{b.name}</p></div><span>{b.protected===null?"Unknown":b.protected?"Protected format":"Unencrypted"} · {b.automatic?"Daily":"Manual"} · {(b.bytes/1048576).toFixed(2)} MiB</span>
 <div className="copyActions">
 <button disabled={busy||data.running} onClick={()=>verify(b.name,false)}>Check local copy</button>
 {data.mirror&&data.protected&&b.protected&&<button disabled={busy||data.running} onClick={()=>verify(b.name,true)}>Check second copy</button>}
 </div>
 {check?.name===b.name&&<p className="copyResult" role={check.failed?"alert":"status"}><strong>{check.second?"Second copy":"Local copy"}</strong>{check.message}</p>}
 </section>)}
 </>}
 </div>
}
