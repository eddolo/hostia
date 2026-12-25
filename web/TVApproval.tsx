import React,{useState,useEffect} from "react";
import {Help} from "./Help";
import "./tv-approval.css";

export function TVApproval({id}:{id:string}){
 const [busy,setBusy]=useState(false),[done,setDone]=useState(false),[error,setError]=useState("");
 const [review,show]=useState<{digits:string,user:string}>(),[checking,check]=useState(true),[denied,deny]=useState(false);
 async function phone(action:string){
   setBusy(true);setError("");
   try{
     const res=await fetch("/api/tv/phone",{method:"POST",headers:{"Content-Type":"application/json"},
       signal:AbortSignal.timeout(8000),body:JSON.stringify({id,action,...review})});
     if(res.ok){
       if(action==="review")show(await res.json());
       else if(action==="approve")setDone(true);
       else deny(true)
     }else if(res.status===410||action!=="review")setError("Request ended or permission changed. Check the TV and request access again.")
   }catch{setError("Could not reach the hub. Check the TV before retrying.")}
   finally{setBusy(false);check(false)}
 }
 useEffect(()=>{phone("review")},[id]);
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
  {checking?<article>Checking this browser…</article>:denied?<article>TV request denied.</article>:done?<article role="status"><h1>Approved</h1><p>Check the TV for your library. You can close this page.</p></article>:
  review?<article>
   <h1>Allow this TV?</h1><p>Compare with the TV in front of you. Only approve if both numbers match.</p>
   <strong>{review.digits.slice(0,3)} {review.digits.slice(3)}</strong>
   <p>Anyone using this TV can use Cinema and Music as {review.user}. Access lasts at most until sharing stops or the current session limit. Internet access lasts up to an hour.</p>
   {error&&<p role="alert">{error}</p>}
   <button disabled={busy} className="primary" onClick={()=>phone("approve")}>Approve TV</button>
   <button disabled={busy} onClick={()=>phone("deny")}>Deny</button>
  </article>:location.port==="47834"?<article><h1>Ask the owner to approve</h1><p>Open the owner dashboard or scan again in the paired browser authorized for TV approvals on this network.</p>{error&&<p role="alert">{error}</p>}</article>:
  <form onSubmit={approve}>
   <h1>Sign in on your TV</h1>
   <p>For passwordless access use the owner dashboard or scan with an authorized phone browser. Only continue here if you opened the QR code on the TV in front of you and verified this hub. Anyone using that TV can access this account.</p>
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
