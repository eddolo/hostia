import React,{useEffect,useRef,useState} from "react";
import {ShieldCheck,LockKeyhole,RefreshCw} from "lucide-react";
import "./security.css";

type Report={
 locked:boolean,encrypted:boolean,mode:string,pairing:boolean,addresses:number,
 forwarding:boolean,remote_sessions:number,local_guests:number,failed_remote_logins:number
};
type Props={paused:boolean,request:(path:string,init?:RequestInit)=>Promise<Response>,reload:()=>Promise<void>};

export function Security({request,reload,paused}:Props){
 const [report,show]=useState<Report>(),[confirm,ask]=useState(false),[busy,wait]=useState(false);
 const [error,warn]=useState(""),[status,tell]=useState(""),[stale,mark]=useState(false);
 const [checked,stamp]=useState(""),[retry,offer]=useState(false);
 const seq=useRef(0);
 async function refresh(){
   const id=++seq.current;
   try{
     const result=await (await request("security",{signal:AbortSignal.timeout(4500)})).json();
     if(id!==seq.current)return;
     show(result);mark(false);stamp(new Date().toLocaleTimeString());
   }catch{if(id===seq.current)mark(true)}
 }
 useEffect(()=>{
   if(busy)return;
   refresh();
   const timer=setInterval(refresh,5000);
   return ()=>{clearInterval(timer);seq.current++}
 },[busy]);
 async function change(locked:boolean,password?:string){
    if(busy)return;
    wait(true);warn("");tell("");ask(false);seq.current++;
    try{
      const response=await request("security",{method:"POST",headers:{"Content-Type":"application/json"},
           body:JSON.stringify({locked,password})});
      offer(false);
      if(response.status===202)warn("Lockdown is on. Router cleanup was not confirmed. Inspect TCP 47834 on the router.");
      else tell(locked?"Lockdown is on. Check the router for any remaining rules.":"Guest sign-in is allowed again. Network sharing remains off.");
    }catch(e){
      warn(e instanceof Error?e.message:"Check the hub and refresh Security.");
      if(locked)offer(true);
    }finally{
      try{await reload()}catch{mark(true)}
      wait(false);
    }
 }
 return <div className="security">
  <section><h3><ShieldCheck size={18}/>Hub security</h3>
    <button onClick={refresh} disabled={busy}><RefreshCw size={15}/>Refresh security</button></section>
  {stale?<p role="alert">Status unavailable. Check the hub before relying on the last reading.</p>:
   <p>{checked?"Checked "+checked+" · Updates every 5 seconds":"Checking hub…"}</p>}
  <div className={"lockPanel"+(report?.locked?" locked":"")}>
    <h3><LockKeyhole size={17}/>{report?.locked?"Lockdown is on":"Emergency lockdown"}</h3>
    <p>Stop sharing and discovery, clear invitations and approvals, and sign out every session except this one. Block guest sign-ins and new sharing until you unlock.</p>
    {!report?.locked||retry?confirm?<div className="group">
      <button onClick={()=>ask(false)}>Cancel</button>
      <button className="danger" disabled={busy} onClick={()=>change(true)}>Confirm lockdown</button>
    </div>:<button className="danger" disabled={busy} onClick={()=>ask(true)}>{retry?"Retry lockdown":"Lock down hub"}</button>:null}
    {report?.locked&&<form onSubmit={e=>{
       e.preventDefault();const f=e.currentTarget;const pass=String(new FormData(f).get("ownerPassword")||"");f.reset();change(false,pass);
    }}>
      <label>Owner password<input name="ownerPassword" type="password" autoComplete="current-password" required maxLength={128} /></label>
      <button disabled={busy}>Unlock guest access</button>
    </form>}
    <p>Lockdown survives restarts. It cannot recall downloaded files, close already loaded pages or remove manual router rules.</p>
    {busy&&<p role="status">Applying change…</p>}
    {error&&<p role="alert">{error}</p>}{status&&<p role="status">{status}</p>}
  </div>
  {report&&<>
   <dl className="securityFacts">
    <div><dt>Sharing</dt><dd>{paused?"Paused · ":""}{report.mode}{report.addresses>0?" · "+report.addresses+" IPs":""}</dd></div>
    <div><dt>Browser pairing</dt><dd>{report.mode==="Off"?"Inactive":report.pairing?"Required":"Password only"}</dd></div>
    <div><dt>Remote sessions</dt><dd>{report.remote_sessions}</dd></div>
    <div><dt>Local guest sessions</dt><dd>{report.local_guests}</dd></div>
    <div><dt>Database encryption</dt><dd>{report.encrypted?"On":"Off"}</dd></div>
    <div><dt>Remote sign-in failures</dt><dd>{report.failed_remote_logins}</dd></div>
   </dl>
   <p>Sessions can outlast an open tab. Failures count rejected credentials or pairing attempts since startup, including typing errors. They do not count all connection attempts.</p>
   {report.mode==="Temporary tunnel"&&<p>No guest IP restriction. Only paired Viewers can sign in. The provider can read credentials and media.</p>}
   {report.forwarding&&<p>Router forwarding was requested. Verify the rule on your router.</p>}
   {!report.encrypted&&<p>To protect stored data, open Help and search for encryption. Back up first.</p>}
   {!paused&&report.mode!=="Off"&&!report.pairing&&<p>To require browser approval, stop sharing and start again with Connect.</p>}
  </>}
 </div>
}
