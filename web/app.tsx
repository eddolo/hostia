import {canRemember,prepare,restore,forgetLocal} from "./localLogin";
import {Companion} from "./Together";
import {TVApproval} from "./TVApproval";
import {Hubs} from "./Hubs";
import {useInvitation,Invitation} from "./Invitation";
import {Nearby} from "./Nearby";
import {Help} from "./Help";
import {Manage} from "./Manage";
import {Sharing,SharingState} from "./Sharing";
import "./setup.css";
import React,{useState,useEffect,useRef} from "react";
import {createRoot} from "react-dom/client";
import {HostiaMark} from "./HostiaMark";
import {Copy, Activity, RefreshCw, Clock3, Monitor, ArrowRight} from "lucide-react";
import "./app.css";
import "./alpha.css";

type Hub=SharingState&{pairing:boolean,service:string,version:string,address:string,pid:number,platform:string,arch:string,installed?:boolean,uptime:number,profile:null|{user:string,name:string,role:string,storage:string}};
// HTTPS pages always use their own guest origin, including provider hostnames.
const remote=location.protocol==="https:";
const url=remote?location.origin:"http://127.0.0.1:47831";
const dashboardVersion="2.0.7";
const duration=(s:number)=>[Math.floor(s/3600),Math.floor(s/60)%60,s%60].map(n=>String(n).padStart(2,"0")).join(":");

import {Forgot} from "./Passwords";
function App(){
 const [forgot,recover]=useState(false),[updated,changed]=useState(false);
 function afterReset(success:boolean){
   recover(false);setError("");changed(success);
   if(success){lastPage.current=undefined;tried.current=true;session.current="";pending.current?.abort();pending.current=null;if(local)void forgetLocal().catch(()=>{});setHub(h=>h?{...h,profile:null}:undefined)}
 }
 const [claim]=useState(()=>!remote?location.hash.match(/^#setup=([0-9a-f]{48})$/i)?.[1]:undefined);
 const invite=useInvitation(remote);
 const [joining,join]=useState(()=>remote&&location.hash.startsWith("#instant="));
 const [pairCode,code]=useState(()=>remote?location.hash.match(/^#pair=([0-9a-f]{20})$/i)?.[1]??"":"");
 const [hub,setHub]=useState<Hub>(),[offline,setOffline]=useState(""),[ms,setMs]=useState(0);
 const [step,setStep]=useState(1),[name,setName]=useState(""),[error,setError]=useState("");
 const [saving,setSaving]=useState(false),[checking,setChecking]=useState(false),[receipt,setReceipt]=useState("");
 const [copied,setCopied]=useState("");
 // Keep only a screen name across a temporary outage. Fresh requests rebuild all private content.
 const lastPage=useRef<{user:string,role:string,page:string}|undefined>(undefined);
 const retries=useRef(0),tried=useRef(false),submitting=useRef(false);
 const local=!remote&&(location.origin===url||location.origin==="http://tauri.localhost")&&canRemember();
 const session=useRef(""),pending=useRef<AbortController|null>(null);
 function headers():Record<string,string>{return session.current?{Authorization:"Bearer "+session.current}:{}}
 async function poll(manual=false){
   if(submitting.current||pending.current&&!manual)return;
   pending.current?.abort();
   const controller=new AbortController();
   pending.current=controller;
   const timeout=setTimeout(()=>controller.abort(),4000);
   const start=performance.now();
   try{
     const res=await fetch(url+"/api/status",{headers:headers(),signal:controller.signal});
     let info:Hub=await res.json();
     if(!res.ok||info.service!=="hostia-hub"||info.address!=="127.0.0.1:47831")throw Error();
     if(pending.current!==controller)return;
     if(info.version!==dashboardVersion){
       const action=location.origin==="http://tauri.localhost"
         ?"Open the dashboard from the same release as the running hub."
         :"Reload this page to use the dashboard served by the hub.";
       setOffline("Dashboard "+dashboardVersion+" and hub "+info.version+" differ. "+action);return;
     }
     if(local&&info.configured&&!info.profile&&(!tried.current||session.current)){
       try{
         const value=await restore(url,controller.signal);
         if(pending.current!==controller)return;
         if(value){
           const check=await fetch(url+"/api/status",{headers:{Authorization:"Bearer "+value},signal:controller.signal});
           if(!check.ok)throw Error("Could not confirm saved sign-in");
           const resumed:Hub=await check.json();
           if(pending.current!==controller)return;
           if(resumed.profile?.role==="owner"&&resumed.version===info.version){
             session.current=value;info=resumed;setError("")
           }
         }
         retries.current=0;
       }catch{
         if(pending.current!==controller)return;
         // A rejected key returns an empty value. Only transient failures reach here.
         if(++retries.current<=3){
           setOffline("Saved sign-in was interrupted. Retrying automatically…");
           return;
         }
         setError("Could not use your saved sign-in. Reload to retry or sign in manually.");
       }
       tried.current=true;
     }
     if(!info.profile&&session.current){
       session.current="";if(!retries.current)setError("Your session ended. Sign in again.");
     }
     if(!info.profile||info.profile.user!==lastPage.current?.user||info.profile.role!==lastPage.current.role)
       lastPage.current=undefined;
     setHub(info);setMs(Math.max(1,Math.round(performance.now()-start)));setOffline("");
     return info;
   }catch{
     if(pending.current===controller)setOffline(remote?"The hub is not responding. Check your connection or contact the owner. This page will retry.":"Open Hostia on the host and unlock protected storage if prompted. This window reconnects automatically.");
   }finally{
     clearTimeout(timeout);
     if(pending.current===controller)pending.current=null;
   }
 }
 useEffect(()=>{
   const fragment=location.hash;
   if(claim||joining||(remote&&fragment.startsWith("#pair=")))history.replaceState(null,"",location.pathname);
   async function enter(){
     submitting.current=true;
     try{
       const match=/^#instant=([a-f0-9]{64})&id=([a-f0-9]{32})$/.exec(fragment);
       if(!match)throw Error();
       const res=await fetch("/api/invitation/redeem",{method:"POST",headers:{"Content-Type":"application/json"},
         body:JSON.stringify({id:match[2],code:match[1]}),signal:AbortSignal.timeout(12000)});
       if(!res.ok)throw Error();
       session.current=(await res.json()).token;
     }catch{setError("Instant access failed. This link may be expired or already used. Ask the owner for a fresh QR.")}
     finally{submitting.current=false;join(false);await poll(true)}
   }
   if(joining)enter();else poll();
   const timer=setInterval(()=>poll(),3000);
   const resume=()=>{if(document.visibilityState==="visible")void poll()};
   window.addEventListener("online",resume);
   window.addEventListener("pageshow",resume);
   document.addEventListener("visibilitychange",resume);
   return ()=>{
     window.removeEventListener("online",resume);
     window.removeEventListener("pageshow",resume);
     document.removeEventListener("visibilitychange",resume);
     clearInterval(timer);pending.current?.abort()
   };
 },[]);
 async function check(){
   setChecking(true);
   try{await poll(true);setReceipt("Checked "+new Date().toLocaleTimeString())}
   finally{setChecking(false)}
 }
 async function submit(e:React.FormEvent<HTMLFormElement>){
   e.preventDefault();if(!hub||saving)return;
   setError("");
   if(invite.link&&invite.message)return;
   if(!hub.configured&&step===1){
     if(!name.trim())return setError("Enter a hub name.");
     setStep(2);return;
   }
   const form=new FormData(e.currentTarget);
   const password=form.get("password"),user=form.get("user");
   if(!hub.configured&&password!==form.get("confirm"))return setError("The passwords don’t match.");
   submitting.current=true;pending.current?.abort();pending.current=null;
   setSaving(true);
   try{
     const requested=local&&form.has("stay");
     const enrollment=requested?await prepare().catch(()=>undefined):undefined;
     const res=await fetch(url+(hub.configured?"/api/login":"/api/setup"),{
       method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({name,user,password,remember:enrollment?.remember,factor:form.get("factor")||undefined,code:!hub.configured?claim:remote&&hub.pairing?(invite.link?.code??pairCode):undefined,invitation:invite.link?.id}),
       signal:AbortSignal.timeout(15000)
     });
     if(!res.ok){setError(await res.text());return}
     const login=await res.json();
     session.current=login.token;retries.current=0;code("");invite.clear();tried.current=true;
     if(requested){
       if(enrollment&&login.device){
         try{await enrollment.save(login.device)}catch{setReceipt("Signed in once. This profile could not save the sign-in key.")}
       }else setReceipt("Signed in once. Remembering requires an owner account, no lockdown and Sign me out set to Never.")
     }
     submitting.current=false;
     await poll(true);
   }catch{setError("Couldn’t confirm your request. Check the hub and try again.")}
   finally{submitting.current=false;setSaving(false)}
 }
 async function logout(){
   lastPage.current=undefined;
   const auth=headers();tried.current=true;
   const clear=local&&hub?.profile?.role==="owner"?forgetLocal().catch(()=>setError("Could not clear device storage. Use Settings to forget saved sign-ins.")):Promise.resolve();
   session.current="";pending.current?.abort();pending.current=null;
   setHub(h=>h?{...h,profile:null}:undefined);setError("");
   try{
     const r=await fetch(url+"/api/logout",{method:"POST",headers:auth,signal:AbortSignal.timeout(4000)});
     await clear;
     if(!r.ok)throw Error();
   }catch{setError("Signed out here. The server couldn’t confirm session removal.")}
 }
 async function copy(){
   try{await navigator.clipboard.writeText(url);setCopied("Copied")}
   catch{setCopied("Select address to copy")}
   setTimeout(()=>setCopied(""),2500);
 }
 const profile=hub?.profile;
 const displayedVersion="v"+(hub?.version??dashboardVersion);
 const first=hub&&!hub.configured&&step===1;
 return <><header><div><b><HostiaMark/> Hostia <small className="alpha">{displayedVersion}</small></b>
 <Sharing hub={hub} url={url} remote={remote} offline={!!offline} session={session} refresh={()=>poll(true)}/><Hubs/><Help/></div></header>
 <main className={profile?"inside":""}>
 {profile&&receipt.startsWith("Signed in once.")&&<p role="status">{receipt}</p>}{(!profile||offline)&&<section><div><small>{hub?.configured?"ACCOUNT":"LOCAL SETUP"}</small>
 <h1>{profile?.name||"Local hub"}</h1></div>
 <div className="control"><Nearby/><span role="status">{receipt}</span><button type="button" disabled={checking} onClick={check}><RefreshCw size={15}/> {checking?"Checking…":"Check now"}</button></div></section>}
 {joining?<article className="waiting" role="status"><h2>Signing in as a viewer…</h2></article>:offline||!hub?<article className="waiting"><div><h2>{offline?"Hub unavailable":"Checking the hub…"}</h2><p>{offline||"Connecting to this PC."}</p></div></article>:
 !profile?<div className="setup"><article><div><span className="badge"><i/>Online</span>
 <h2>{hub.configured?"Welcome back":"Your own server"}</h2><p>{hub.configured?(remote?hub.tunnel?"Use a Viewer account for this temporary link.":"Use a member or viewer account.":"Sign in to your hub."):"Start locally. You decide when to share and who can connect."}</p></div>
 <div className="rack" aria-hidden="true"><div/><div/><div/></div></article>
 {forgot&&hub.configured&&!remote?<Forgot url={url} back={afterReset}/>:<form key={hub.configured?(invite.link?"invite":"login"):step} onSubmit={submit}>
 <small>{invite.link?"GUEST INVITATION":hub.configured?"HOSTIA HUB":"STEP "+step+" OF 2"}</small>
 <h2>{hub.configured?"Sign in":first?"Name your hub":"Create administrator"}</h2>
 {first?<><label>Hub name<input autoFocus required maxLength={48} value={name} onChange={e=>setName(e.target.value)} placeholder="Home server"/></label>
 <p>{hub.platform==="android"?"This phone stores your encrypted hub. Choose a separate owner password.":hub.platform==="macos"?<>The Mac preview stores data without encryption. The menu bar app uses <code>~/Library/Application Support/hostia</code> and cannot unlock encrypted hubs. Use test data only.</>:<>Hostia saves its database in {hub.platform==="windows"?<code>%LOCALAPPDATA%\Hostia</code>:<>the private data folder shown in the server terminal</>}. Only this PC can connect. See Help for storage encryption before you add files.</>}</p></>:
 <>
 {invite.link?<><Invitation invite={invite} manual={()=>{invite.clear();code("");setError("")}}/>
 <input type="hidden" name="user" value={invite.preview?.user??""}/></>:<label>Username<input name="user" autoFocus required maxLength={32} autoComplete="username"/></label>}
 <label>Password<input disabled={!!invite.link&&!!invite.message} type="password" name="password" required minLength={12} maxLength={128} autoComplete={hub.configured?"current-password":"new-password"}/></label>
 {hub.configured&&<label>Authenticator or recovery code (if enabled)<input name="factor" type="password" autoComplete="one-time-code" maxLength={32} placeholder="Leave blank if two-step login is off"/></label>}
 {remote&&hub.pairing&&!invite.link&&<>
 <label>Pairing code<input name="pairCode" autoComplete="off" spellCheck={false} placeholder="Leave blank if already paired" value={pairCode} onChange={e=>code(e.target.value)} maxLength={32}/></label>
 <p className="pairHelp">{hub.tunnel?"Verify this exact HTTPS address with the owner. The tunnel provider can read traffic, including passwords and media. Use a unique Viewer password and a pairing code from the owner.":"Verify the certificate fingerprint with the owner before signing in. New browsers need a one-time code from the owner. A paired browser still needs your password."}</p>
 </>}
 {local&&<label className="stayLocal"><input type="checkbox" name="stay"/>Stay signed in on this PC
 <small>Owner only. Anyone using this profile can open the dashboard. Sign out to forget it.</small></label>}
 {!hub.configured&&<><p>Use at least 12 characters. Save this password somewhere safe. After signing in, create an owner recovery kit in Security. It cannot unlock storage or replace an authenticator.</p><label>Confirm password<input type="password" name="confirm" required autoComplete="new-password"/></label></>}</>}
 {error&&<p role="alert">{error}</p>}
 <section>{!first&&!hub.configured&&<button type="button" onClick={()=>{setStep(1);setError("")}}>Back</button>}
 <button className="primary" type="submit" disabled={saving||!!invite.link&&!!invite.message}>{saving?"Please wait…":first?"Continue":hub.configured?"Sign in":"Create hub"}<ArrowRight size={17}/></button></section>
 {hub.configured&&!remote&&<button type="button" onClick={()=>recover(true)}>Forgot owner password?</button>}
 {updated&&<p role="status">Password changed. Sign in again with the new password.</p>}
 </form>}</div>:
 <> <Manage key={JSON.stringify([profile.user,profile.role])} resume={lastPage.current?.page}
 rememberPage={page=>{lastPage.current={user:profile.user,role:profile.role,page}}} changed={()=>afterReset(true)} logout={logout} name={profile.name} overview={profile.role==="owner"? <> <section><h3>Server overview</h3><div className="control"><Nearby/><button disabled={checking} onClick={check}>Check now</button>{receipt}</div></section><article><div><span className="badge"><i/>Online</span><h2>Hostia is running</h2><p>Closing this dashboard leaves the server running.</p></div>
 <div className="rack" aria-hidden="true"><div/><div/><div/></div></article>
 <div className="cards"><aside><label><Clock3/> Server uptime</label><strong>{duration(hub.uptime)}</strong></aside>
 <aside><label><Activity/> Response time</label><strong>{ms} ms</strong></aside>
 <aside><label><Monitor/> Server process · {hub.platform}</label><strong>PID {hub.pid}</strong></aside></div>
 <footer><section><div><h3>Dashboard address</h3><code>{url}</code></div><button onClick={copy}><Copy size={15}/>{copied||"Copy address"}</button></section>
 {profile.storage&&<p>Database location<br/><code>{profile.storage}</code></p>}
</footer></>:null} platform={hub.platform} version={hub.version} arch={hub.arch} installed={hub.installed} user={profile.user} url={url} role={profile.role} auth={headers} guestActivity={hub.guestActivity} sharingOn={hub.sharing} sharingId={hub.sharingId} sharingPaused={hub.paused} onNetwork={()=>void poll(true)}/>
 {remote&&hub.pairing&&<p>{hub.tunnel?"This browser stays paired until the owner revokes access or the temporary link stops.":"This browser stays paired after sign-out. Ask the owner to revoke access on a shared device."}</p>}
</>}
 <section className="meta"><span>Hostia {displayedVersion}</span>{(!profile||profile.role==="owner")&&"Checks every 3 seconds"}</section>
 </main></>
}
import {TabSender} from "./Cast";
const ticket=location.origin===url?location.hash.match(/^#cast=([a-f0-9]{64})$/)?.[1]:undefined;
const tv=remote?location.hash.match(/^#tv=([a-f0-9]{32})$/)?.[1]:undefined;
const party=remote?location.hash.match(/^#party=([0-9]{10}\.[a-f0-9]{48})$/)?.[1]:undefined;
if(ticket||tv||party) history.replaceState(null,"",location.pathname);
createRoot(document.getElementById("root")!).render(ticket?<TabSender ticket={ticket}/>:party?<Companion invite={party}/>:tv?<TVApproval id={tv}/>:<App/>);
