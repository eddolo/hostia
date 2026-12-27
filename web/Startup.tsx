import React,{useEffect,useState} from "react";
import {invoke,isTauri} from "@tauri-apps/api/core";
import {compare,fetchRelease} from "./Updates";

const screens=["Home","Control Centre","Cinema","Music","Drive","Photos","Chat","Sites","Files"];
const screenKey="hostia.startScreen.1";
const reminders="hostia.updateReminder.1";

export function startScreen(owner:boolean){
 if(owner)try{
   const saved=localStorage.getItem(screenKey);
   if(saved&&screens.includes(saved))return saved;
 }catch{}
 return "Home"
}

type Setting={checked:number,version?:string};
function read():Setting|undefined{
 try{
  const value=JSON.parse(localStorage.getItem(reminders)??"null");
  if(value&&Number.isSafeInteger(value.checked)&&value.checked>=0)return value;
 }catch{}
}

export function Startup({windows,installed}:{windows:boolean,installed:boolean}){
 const [manual,showManual]=useState(false);
 const [screen,select]=useState(()=>startScreen(true));
 const [enabled,enable]=useState(()=>!!read());
 const [error,fail]=useState(false);
 function save(key:string,value:string|null,update:()=>void){
   try{
     if(value===null)localStorage.removeItem(key);else localStorage.setItem(key,value);
     update();fail(false)
   }catch{fail(true)}
 }
 return <div className="dashboardStartup">
   {windows&&<>
     <h2>Windows sign-in</h2>
     <p>{installed?"To add or remove automatic launch, stop Hostia and rerun Windows Setup.":"The portable ZIP starts manually. To open Hostia automatically, stop it and install with Windows Setup."} Select “Open Hostia when I sign in to Windows” to start the hub and dashboard for your account. Protected storage still needs your passphrase.</p>
     {installed&&<><p>Pause or resume an existing shortcut in Windows Settings → Apps → Startup. If Hostia is missing, rerun Setup and check the option.</p>
       {isTauri()&&<button type="button" onClick={()=>invoke("open_startup_settings").catch(()=>showManual(true))}>Open Windows Startup settings</button>}
       {manual&&<p role="alert">Could not open Settings. Press Windows + I, then choose Apps → Startup.</p>}
     </>}
   </>}
   <h2>Dashboard startup</h2>
   <label>After owner sign-in<select value={screen} onChange={e=>{
    const next=e.currentTarget.value;save(screenKey,next,()=>select(next))
   }}>{screens.map(name=><option key={name}>{name}</option>)}</select></label>
   <p>Applies to this dashboard on this device. This does not start the server at computer login.</p>
   <label><input type="checkbox" checked={enabled} onChange={e=>{
     const on=e.currentTarget.checked;save(reminders,on?'{"checked":0}':null,()=>{
       enable(on);if(!on)window.dispatchEvent(new Event("hostia-reminder-off"))
     })
   }}/>Check for updates at owner sign-in</label>
   <p>Off by default. Starting next sign-in, check GitHub Pages up to once a day. GitHub sees your connection address. Nothing installs automatically.</p>
   {error&&<p role="alert">Could not save preferences. Check local storage permissions.</p>}
 </div>
}

export function Reminder({version,platform,open}:{version:string,platform:string,open:()=>void}){
 const [latest,show]=useState("");
 useEffect(()=>{
   const clear=()=>{if(!read())show("")};
   window.addEventListener("hostia-reminder-off",clear);
   window.addEventListener("storage",clear);
   return ()=>{window.removeEventListener("hostia-reminder-off",clear);window.removeEventListener("storage",clear)}
 },[]);
 useEffect(()=>{
   const saved=read();
   if(!saved||location.protocol!=="http:")return;
   const now=Date.now();
   if(now>=saved.checked&&now-saved.checked<86400000){
     if(typeof saved.version==="string"&&/^\d+\.\d+\.\d+$/.test(saved.version))show(saved.version);
     return;
   }
   const pending=JSON.stringify({checked:now});
   try{localStorage.setItem(reminders,pending)}catch{return}
   let alive=true;
   fetchRelease().then(data=>{
     const next=platform==="macos"?data.mac:data.hub;
     if(localStorage.getItem(reminders)!==pending)return;
     localStorage.setItem(reminders,JSON.stringify({checked:now,version:next}));
     if(alive)show(next);
   }).catch(()=>{});
   return ()=>{alive=false}
 },[version,platform]);
 if(!latest||compare(latest,version)<=0)return null;
 return <button type="button" className="continueRow" onClick={open}>Update available · v{latest} · Review in Settings</button>
}
