import {OwnerProfiles} from "./OwnerProfiles";
import {forgetLocal} from "./localLogin";
import React,{useEffect,useState} from "react";
import type {Props} from "./Drive";
import "./timers.css";
type Request=Props["request"];
type Mode="never"|"idle"|"fixed";
type Limit={mode:Mode,minutes:number};
type Settings={owner:Limit,sharing:Limit};

export function useActivity(request:Request){
 useEffect(()=>{
   let dirty=false;
   function mark(e:Event){
     if(!e.isTrusted)return;
     if(e.type==="timeupdate"&&(!(e.target instanceof HTMLMediaElement)||e.target.paused||e.target.seeking))return;
     dirty=true
   }
   const events=["pointerdown","keydown","wheel","touchmove","timeupdate"];
   for(const e of events)document.addEventListener(e,mark,{capture:true,passive:true});
   const id=setInterval(()=>{
     if(!dirty)return;
     dirty=false;
     request("activity",{method:"POST",signal:AbortSignal.timeout(5000)}).catch(()=>{})
   },5000);
   return ()=>{clearInterval(id);for(const e of events)document.removeEventListener(e,mark,true)}
 },[])
}
function LimitPicker({title,detail,value,change}:{title:string,detail:string,value:Limit,change:(v:Limit)=>void}){
 const [unit,units]=useState(value.minutes%60===0?60:1);
 return <fieldset><legend>{title}</legend><p>{detail}</p>
  <div className="timerChoice">
   <select aria-label={title+" timer"} value={value.mode} onChange={e=>change({...value,mode:e.target.value as Mode,minutes:value.minutes||60})}>
    <option value="never">Never</option><option value="idle">After inactivity</option><option value="fixed">After a fixed time</option>
   </select>
   {value.mode!=="never"&&<>
    <input aria-label={title+" duration"} type="number" required step="1" min="1" max={525600/unit} value={value.minutes/unit||""} onChange={e=>change({...value,minutes:Number(e.target.value)*unit})}/>
    <select aria-label={title+" units"} value={unit} onChange={e=>{const n=Number(e.target.value);units(n);change({...value,minutes:value.minutes/unit*n})}}>
      <option value={1}>Minutes</option><option value={60}>Hours</option>
    </select>
   </>}
  </div>
 </fieldset>
}
export function Timers({request}:{request:Request}){
 const [data,set]=useState<Settings>(),[pending,wait]=useState(false),[msg,tell]=useState("");
 async function load(){
   wait(true);tell("");
   try{set(await (await request("timeouts")).json())}catch{tell("Could not read settings. Check your sign-in and hub version.")}finally{wait(false)}
 }
 useEffect(()=>{load()},[]);
 async function save(e:React.FormEvent){
   e.preventDefault();if(pending||!data)return;
   wait(true);tell("");
   try{
    await request("timeouts",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(data)});
    if(data.owner.mode!=="never")await forgetLocal().catch(()=>{});
    refresh(r=>r+1);tell("Settings saved. Changed timers start now.")
   }catch{tell("Unable to save. Check your connection and use whole minutes or hours up to one year.")}
   finally{wait(false)}
 }
 const [revision,refresh]=useState(0);
 return <><form className="hubTimers" onSubmit={save}>
   <h2>Sign-in and sharing</h2>
   <p>Each timer runs independently. Choose Never to keep it running until you stop it.</p>
   {data?<fieldset disabled={pending} className="timerChoices">
    <LimitPicker title="Sign me out" detail="Applies to local owner sessions. Guests can keep watching after you sign out." value={data.owner} change={owner=>{set({...data,owner});tell("")}}/>
    <LimitPicker title="Stop sharing" detail="Disconnects guests and keeps the local hub running. Temporary internet access can end sooner." value={data.sharing} change={sharing=>{set({...data,sharing});tell("")}}/>
   </fieldset>:null}
   <p>Inactivity counts time since the last interaction or playback in Hostia. Guests can keep sharing active. A fixed timer ends even during playback.</p>
   <p>Choose Never and select Stay signed in on this PC when signing in as owner. A timed sign-out clears saved owner sign-ins. On shared computers, sign out before leaving.</p>
   <button type="button" disabled={pending} onClick={async()=>{
     if(!window.confirm("Forget all saved owner sign-ins and sign out other local owner sessions? This dashboard stays open."))return;
     wait(true);
     try{await request("forget-local",{method:"POST"});await forgetLocal().catch(()=>{});refresh(r=>r+1);tell("Saved sign-ins cleared. You will need your password next time.")}
     catch{tell("Could not clear saved sign-ins. Check your connection and try again.")}
     finally{wait(false)}
   }}>Forget all saved owner sign-ins</button>
   {data?<button type="submit" disabled={pending}>{pending?"Saving…":"Save settings"}</button>:<button type="button" disabled={pending} onClick={load}>{pending?"Loading…":"Retry"}</button>}
   <span role="status">{msg}</span>
 </form><OwnerProfiles key={revision} request={request}/></>
}
