import React,{useState,useEffect} from "react";
import "./passwords.css";
type Request=(path:string,init?:RequestInit)=>Promise<Response>;
type Action="change"|"reset"|"create"|"retire"|"recover";
const label={change:"Change password",reset:"Reset password",create:"Create recovery kit",retire:"Retire recovery kit",recover:"Reset owner password"};

function Fields({action,request,target,done,cancel}:{action:Action,request:Request,target?:string,done:(key:string|null)=>void,cancel:()=>void}){
 const [busy,setBusy]=useState(false),[error,fail]=useState("");
 const [impact,preview]=useState<{sessions:number,devices:string[]}>();
 useEffect(()=>{
  if(!target)return;
  let live=true;
  request("account-password?target="+encodeURIComponent(target)).then(r=>r.json()).then(x=>{if(live)preview(x.impact)})
   .catch(()=>{if(live)fail("Could not check devices. Cancel and reopen the reset form.")});
  return ()=>{live=false};
 },[target]);
 const kit=action==="create"||action==="retire",recover=action==="recover";
 async function submit(e:React.FormEvent<HTMLFormElement>){
  e.preventDefault(); if(busy||(target&&!impact))return;
  const data=new FormData(e.currentTarget);
  if(!kit&&data.get("next")!==data.get("confirm"))return fail("The new passwords don’t match.");
  setBusy(true);fail("");
  try{
   const response=await request("account-password",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({action,target,password:data.get("password")||"",next:data.get("next")||"",key:data.get("key")||"",factor:data.get("factor")||""})});
   if(!response.ok)throw Error(await response.text());
   done((await response.json()).key);
  }catch(err){fail(err instanceof Error?err.message:"Could not confirm the change. Check the connection.");setBusy(false)}
 }
 return <form className="passwordFields" onSubmit={submit}>
 <h3>{label[action]}{target&&" for "+target}</h3>
 {recover?<><p>Use the owner kit you saved from Security on this hub. It cannot unlock encrypted storage. Without a kit, check your password manager. Reinstalling won’t reset access.</p>
 <label>Owner recovery key<input autoFocus name="key" type="password" autoComplete="off" required maxLength={100}/></label></>:<label>Your current password<input autoFocus name="password" type="password" required autoComplete="current-password"/></label>}
 <label>Your authenticator or spare code, if enabled<input name="factor" autoComplete="one-time-code"/></label>
 {!kit&&<><label>New password · 12–128 characters<input name="next" type="password" required minLength={12} maxLength={128} autoComplete="new-password"/></label>
 <label>Confirm new password<input name="confirm" type="password" required autoComplete="new-password"/></label>
 {target&&<p role="status">{impact?<>Active sessions for {target} · {impact.sessions}<br/>Devices and invitations · {impact.devices.join(", ")||"None"}</>:"Checking account access…"}</p>}
 <p>All sessions, saved sign-ins and invitations for {target||"this account"} will end. Two-step login stays in place. {action!=="reset"&&"An owner password change retires the current recovery kit."}</p></>}
 {kit&&<p>{action==="create"?"A new key will appear once. Save it privately, away from this hub. Creating it immediately replaces any previous key.":"The saved key will stop working. You’ll need your password to create another."}</p>}
 {error&&<p role="alert">{error}</p>}
 <div><button type="button" disabled={busy} onClick={cancel}>Cancel</button> <button className="primary" disabled={busy||!!target&&!impact}>{busy?"Please wait…":label[action]}</button></div>
 </form>
}

export function Forgot({url,back}:{url:string,back:(success:boolean)=>void}){
 return <Fields action="recover" request={(path,init)=>fetch(url+"/api/"+path,{...init,signal:AbortSignal.timeout(30000)})} done={()=>back(true)} cancel={()=>back(false)}/>
}
export function Passwords({request,owner,user,people,changed}:{request:Request,owner:boolean,user:string,people?:{user:string,role:string,enabled:boolean}[],changed:()=>void}){
 const [active,kit]=useState<boolean>(),[action,set]=useState<Action>(),[key,show]=useState(""),[note,tell]=useState(""),[target,pick]=useState("");
 useEffect(()=>{if(owner)request("account-password").then(r=>r.json()).then(x=>kit(x.active)).catch(()=>tell("Could not check recovery status. Reopen Security to retry."))},[owner]);
 function choose(a:Action){tell("");set(a)}
 function done(value:string|null){
  set(undefined);
  if(action==="change"){changed();return}
  if(action==="reset"){tell("Password changed for "+target+". Their devices must sign in again.");pick("");return}
  kit(!!value);show(value||"");tell(value?"":"Kit retired.")
 }
 return <section className="passwordCard">
 <h3>{people?"Reset a member or viewer password":"Account access"}</h3>
 {note&&<p role="status">{note}</p>}
 {key?<><h4>Save your recovery key</h4><p>Keep this key with your owner username in a password manager or a safe offline place. Anyone with it and access to your unlocked hub can try to reset your password. You can’t display it again.</p>
 <label>Owner recovery key<textarea spellCheck={false} aria-label="Owner recovery key" readOnly value={key.match(/.{8}/g)?.join("-")} onFocus={e=>e.target.select()}/></label>
 <button className="primary" onClick={()=>show("")}>I saved the key</button></>:action?
 <Fields action={action} request={request} target={action==="reset"?target:undefined} done={done} cancel={()=>set(undefined)}/>:
 people?<><label>Account<select value={target} onChange={e=>pick(e.target.value)}><option value="">Choose an account</option>{people.map(p=><option key={p.user} value={p.user}>{p.user} · {p.role}{p.enabled?"":" · disabled"}</option>)}</select></label><button disabled={!target} onClick={()=>choose("reset")}>Reset password</button></>:
 <><p>Signed in as <b>{user}</b></p><button onClick={()=>choose("change")}>Change password</button>
 {owner&&<><h4>Owner recovery kit · {active===undefined?"Checking":active?"Active":"Not set up"}</h4><p>Reset a forgotten account password on this unlocked hub. Store the key separately from your storage phrase and two-step codes.</p>
 <button disabled={active===undefined} onClick={()=>choose("create")}>{active?"Replace recovery kit":"Create recovery kit"}</button>
 {active&&<button onClick={()=>choose("retire")}>Retire recovery kit</button>}</>}</>}
 </section>
}
