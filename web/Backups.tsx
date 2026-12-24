import React,{useEffect,useState} from "react";
import {DatabaseBackup} from "lucide-react";

type Summary={mirror:string|null,protected:boolean,daily:boolean,folder:string,running:boolean,error:string|null,entries:{protected:boolean|null,name:string,time:number,bytes:number,automatic:boolean}[]};
export function Backups({url,auth,windows,android}:{android:boolean,windows:boolean,url:string,auth:()=>Record<string,string>}){
 const [data,set]=useState<Summary>(),[busy,wait]=useState(false),[error,fail]=useState("");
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
 <p>Each copy includes accounts, settings, messages and shared files. Keep a separate copy on a protected drive.</p>
 {(error||data?.error)&&<p role="alert">{error||data?.error}</p>}
 {data&&<>
 {data.mirror!=null&&<div className="protection"><h3>Second backup folder</h3><code>{data.mirror}</code><p>{data.protected?"New encrypted backups are copied here. Keep the drive connected and manage free space separately.":"Copying requires encrypted storage. Local backups remain available."}</p></div>}
 <div className="protection"><h3>{data.protected?"Storage encryption on":"Storage encryption off"}</h3>
 <p>{data.protected?"New backups use your hub passphrase. Older copies may be unencrypted.":"Your database and new backups are unencrypted. Stop the hub and run "+(windows?"Protect Hostia.cmd":"hostia-hub --protect")+" to enable encryption."}</p>
 {android?<p>After a backup finishes, use Export latest backup in the Android app. Verify the exported file on a computer before uninstalling.</p>:<p>Use {windows?"Check backup.cmd":"hostia-hub --check-backup"} to verify a saved copy. See Help → Recovery for instructions.</p>}</div>
 <code>{data.folder}</code>
 <section><button className="primary" disabled={busy||data.running} onClick={()=>refresh("create")}><DatabaseBackup size={16}/>{data.running?"Checking backup…":"Back up now"}</button>
 <label><input type="checkbox" checked={data.daily} disabled={busy||data.running} onChange={()=>refresh("toggle")}/>Daily backups</label></section>
 <p>Daily backups run while the hub is on. Hostia keeps the newest three automatic copies and all manual copies. See Help → Restore for recovery steps.</p>
 <div aria-live="polite">{data.running?"Backup in progress. Wait for a new entry before stopping the hub.":data.entries.length===0?"No backups yet.":data.entries.length+" saved"}</div>
 {data.entries.map(b=><section className="row" key={b.name}><div><b>{new Date(b.time*1000).toLocaleString()}</b><p>{b.name}</p></div><span>{b.protected===null?"Unknown":b.protected?"Protected format":"Unencrypted"} · {b.automatic?"Daily":"Manual"} · {(b.bytes/1048576).toFixed(2)} MiB</span></section>)}
 </>}
 </div>
}
