import React,{useLayoutEffect,useRef,useState} from "react";
import {Channel,invoke,isTauri} from "@tauri-apps/api/core";
import {LockKeyhole,Pause,Play,X} from "lucide-react";

export type GuestActivity={rememberedDevices:number|null,recentSessions:number|null};
export type SharingState={
 guestActivity?:GuestActivity,
 tunnel?:"cloudflare"|"ngrok",
 sharing:boolean,paused:boolean,sharingId:string|null,
 configured:boolean,profile:null|{role:string}
};
type Props={
 hub?:SharingState,url:string,remote:boolean,offline:boolean,
 session:React.RefObject<string>,refresh:()=>Promise<SharingState|undefined>
};
const desktop=location.origin==="http://tauri.localhost"&&isTauri();

export function Sharing({hub,url,remote,offline,session,refresh}:Props){
 const [busy,wait]=useState(false),[error,warn]=useState(""),[trayError,trayWarn]=useState(false);
 const pending=useRef(false),reveal=useRef(false);
 const trayUpdates=useRef(Promise.resolve());
 const token=session.current;
 const local=!remote&&(location.origin===url||desktop);
 const owner=local&&hub?.profile?.role==="owner"&&!!token&&!offline;
 const fingerprint=owner&&hub?.sharing?hub.sharingId:null;
 const paused=!!hub?.paused;
 const mode=offline||!hub?.configured?"unavailable":!hub.profile?"signin":!owner?"owner":
   !hub.sharing?"off":!fingerprint?"unavailable":busy?"busy":paused?"resume":"pause";
 async function change(target:boolean,fromTray=false){
   if(!owner||!fingerprint||pending.current||target===paused||session.current!==token)return;
   pending.current=true;wait(true);warn("");
   try{
     const response=await fetch(url+"/api/network/pause",{
       method:"POST",headers:{"Content-Type":"application/json",Authorization:"Bearer "+token},
       body:JSON.stringify({paused:target,fingerprint}),signal:AbortSignal.timeout(10000)
     });
     if(response.status!==204){
       if(response.status===401||response.status===403)throw Error("Sign in as the owner on this computer and try again.");
       const message=(await response.text()).trim();
       throw Error(message||"Sharing changed. Check the current status and try again.");
     }
     const current=await refresh();
     if(current?.sharingId!==fingerprint||current.paused!==target)
       throw Error("Sharing changed or the hub stopped responding. Check its status before trying again.");
   }catch(e){
     if(session.current===token){
       reveal.current=fromTray;
       warn(e instanceof Error&&e.name==="Error"?e.message:"Could not confirm the change. Check the hub and try again.");
       await refresh();
     }
   }finally{pending.current=false;wait(false)}
 }
 useLayoutEffect(()=>{
   if(!desktop)return;
   // Bind this menu item to exactly the session, listener and direction it describes.
   // A stale callback cannot resume another listener or carry through a later sign-in.
   let live=true;
   trayUpdates.current=trayUpdates.current.then(async()=>{
     if(!live)return;
     const intent=new Channel<boolean>(target=>{
       if(live&&mode===(target?"pause":"resume"))void change(target,true);
     });
     const show=reveal.current;
     reveal.current=false;
     await invoke("sharing_tray",{mode,intent,show});
     if(live)trayWarn(false)
   }).catch(()=>{if(live)trayWarn(true)});
   return ()=>{live=false};
 },[mode,fingerprint,token,error]);
 const label=paused?"Resume sharing":"Pause sharing";
 const hint=paused?"Guest access is paused. Existing sessions and pairings are kept. Expiry timers still run.":
   hub?.tunnel?"Pause Viewer access. The tunnel stays open and the timer keeps running.":
   "Pause guest access and end Cast, discovery and pending TV requests. Keep pairings and signed-in sessions.";
 return <>
   {fingerprint?<div className="sharingControls" data-paused={paused}>
     <span role="status"><LockKeyhole size={15} aria-hidden/>{hub?.tunnel?paused?"Tunnel paused":"Temporary tunnel":paused?"Sharing paused":"Sharing on"}</span>
     <button type="button" disabled={busy} title={hint} aria-describedby="sharingHint" onClick={()=>change(!paused)}>
       {paused?<Play size={14} aria-hidden/>:<Pause size={14} aria-hidden/>}
       {busy?"Updating…":label}
     </button>
     <span hidden id="sharingHint">{hint}</span>
   </div>:<span><LockKeyhole size={15} aria-hidden/>{remote?hub?.tunnel?"Tunnel guest":"HTTPS guest":offline?"Disconnected":hub?.sharing?paused?"Sharing paused":"Sharing on":owner?"Sharing off":"Local dashboard"}</span>}
   {(error||trayError)&&<div className="sharingError" role="alert">
     {error||"Could not update the sharing control beside the clock. Use the dashboard instead."}
     <button type="button" aria-label="Dismiss sharing alert" onClick={()=>{warn("");trayWarn(false)}}><X size={16}/></button>
   </div>}
 </>
}
