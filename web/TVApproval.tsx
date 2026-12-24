import React,{useState} from "react";
import {Help} from "./Help";
import "./tv-approval.css";

export function TVApproval({id}:{id:string}){
 const [busy,setBusy]=useState(false),[done,setDone]=useState(false),[error,setError]=useState("");
 async function approve(e:React.FormEvent<HTMLFormElement>){
   e.preventDefault();
   if(busy)return;
   const form=e.currentTarget,fields=new FormData(form);
   setBusy(true);setError("");
   try{
     const res=await fetch("/api/tv/approve",{method:"POST",credentials:"omit",headers:{"Content-Type":"application/json"},
       signal:AbortSignal.timeout(18000),body:JSON.stringify({id,digits:fields.get("digits"),credentials:{
         user:fields.get("user"),password:fields.get("password"),code:fields.get("code")||undefined,
         factor:fields.get("factor")||undefined
       }})});
     if(res.status===204){form.reset();setDone(true)}
     else setError((await res.text()).slice(0,200)||"Check the TV number and account details.");
   }catch{setError("Check the TV before retrying. If it still shows a QR code, check your Wi-Fi and try again.")}
   finally{setBusy(false)}
 }
 return <main className="tvApproval">
  <section><small>HOSTIA  /  TV</small><Help/></section>
  {done?<article role="status"><h1>Approved</h1><p>Check the TV for your library. You can close this page.</p></article>:
  <form onSubmit={approve}>
   <h1>Sign in on your TV</h1>
   <p>Only continue if you opened the QR code on the TV in front of you and verified this hub. Anyone using that TV can access this account.</p>
   <label>Six digits on the TV<input name="digits" inputMode="numeric" autoComplete="off" pattern="[0-9]{6}" maxLength={6} required/></label>
   <label>Viewer or member username<input name="user" maxLength={32} autoComplete="username" required/></label>
   <label>Password<input type="password" name="password" autoComplete="current-password" required/></label>
   <label>TV pairing code, if new<input name="code" autoComplete="off" type="password"/></label>
   <label>Authenticator or recovery code, if enabled<input name="factor" autoComplete="one-time-code"/></label>
   {error&&<p role="alert">{error}</p>}
   <button disabled={busy} className="primary">{busy?"Checking…":"Approve TV"}</button>
  </form>}
 </main>
}
