import React,{useEffect,useState} from "react";
import {QRCodeSVG} from "qrcode.react";
import "./factor.css";

type Info={enabled:boolean,remaining:number,secret:string|null,codes:string[]};
type Props={request:(path:string,init?:RequestInit)=>Promise<Response>,user:string};

export function Factor({request,user}:Props){
 const [info,set]=useState<Info>(),[busy,wait]=useState(false),[error,warn]=useState(""),[message,note]=useState("");
 async function load(){
   try{set(await (await request("factor")).json())}
   catch{warn("Cannot check two-step login. Reopen Security.")}
 }
 useEffect(()=>{load()},[]);
 const action=info?.enabled?"disable":info?.secret?"enable":"begin";
 async function submit(e:React.FormEvent<HTMLFormElement>){
   e.preventDefault();
   const form=e.currentTarget;
   const data=new FormData(form);
   wait(true);warn("");note("");
   try{
     const response=await request("factor",{method:"POST",headers:{"Content-Type":"application/json"},
       body:JSON.stringify({action,password:data.get("current"),code:data.get("otp")})});
     const next:Info=await response.json();
     form.reset();set(next);
     if(action!=="begin")note("Two-step login "+(next.enabled?"enabled":"disabled")+". Other sessions for this account ended.");
   }catch(e){warn(e instanceof Error?e.message:"Reopen Security to check the result.")}
   finally{wait(false)}
 }
 const label=encodeURIComponent(user.replaceAll(":","-"));
 return <div className="factor">
   <h3>Two-step login{info?(info.enabled?" · On":" · Off"):""}</h3>
   <p>Protect your account with Google Authenticator or another time-based code app. Your password is still required.</p>
   {info&&<form key={action} onSubmit={submit}>
    {info.enabled&&<p>{info.remaining} recovery codes left. To replace a lost authenticator, disable two-step login with a recovery code and set it up again.</p>}
    {info.secret&&<>
     <p>Scan within 10 minutes or enter this setup key in your authenticator. Keep the key and QR private.</p>
     <QRCodeSVG value={"otpauth://totp/Hostia:"+label+"?secret="+info.secret+"&issuer=Hostia&algorithm=SHA1&digits=6&period=30"} size={216} marginSize={4} title="Authenticator setup"/>
     <code>{info.secret}</code>
     <h4>Save these eight single-use recovery codes</h4>
     <p>Keep them somewhere safe away from your phone. You won’t see them again. Losing both can lock you out.</p>
     <div className="recovery">{info.codes.map(code=><code key={code}>{code}</code>)}</div>
     <label><input required type="checkbox"/> I saved the recovery codes</label>
    </>}
    <label>Current account password<input name="current" type="password" required maxLength={128} autoComplete="current-password"/></label>
    {action!=="begin"&&<label>{info.enabled?"Authenticator or unused recovery code":"Six-digit authenticator code"}<input name="otp" type="text" autoComplete="one-time-code" required maxLength={info.enabled?32:6}/></label>}
    <div className="group"><button className="primary" disabled={busy}>{info.enabled?"Disable two-step login":info.secret?"Enable two-step login":"Set up authenticator"}</button>
    {info.secret&&<button type="button" disabled={busy} onClick={()=>{warn("");set(undefined);load()}}>Cancel setup</button>}</div>
   </form>}
   {message&&<p role="status">{message}</p>}
   {error&&<p role="alert">{error}</p>}
 </div>
}
