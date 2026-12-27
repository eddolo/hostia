import React,{useEffect,useState,useRef} from 'react';
import {QRCodeSVG} from 'qrcode.react';
import {QrCode,MonitorSmartphone,RefreshCw} from 'lucide-react';
import './devices.css';

type Ticket={instant:boolean,ip?:string,code:string,id:string,until:number,user:string,label:string};
type Row={delegate:boolean,remembered:boolean,trusted:boolean,eligible:boolean,sessions:number,seen:number|null,ip?:string,label:string,user:string,id:string,paired:boolean,seconds:number};
type Props={paused:boolean,tunnel?:boolean,guests?:string[],url:string,users:{user:string,enabled:boolean,role?:string}[],request:(path:string,init?:RequestInit)=>Promise<Response>};
const post=(body:object)=>({method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});
const problem=(e:unknown)=>e instanceof Error?e.message:'Check the connection.';
const display=(code:string)=>code.match(/.{1,4}/g)?.join('-').toUpperCase();
export function Devices({url,users,request,guests,paused,tunnel=false}:Props){
 const [rows,show]=useState<Row[]>([]),[ticket,set]=useState<Ticket>(),[busy,wait]=useState(false);
 const [error,fail]=useState(''),[note,tell]=useState(''),[confirm,ask]=useState('');
 const [query,search]=useState(""),[filter,pick]=useState("all"),[updated,stamp]=useState(0);
 const serial=useRef(0);
 const [copied,report]=useState("");
 const [reveal,showLink]=useState(false);
 const field=useRef<HTMLInputElement>(null);
 const [account,selectAccount]=useState("");
 const viewer=users.some(u=>u.enabled&&u.user===account&&u.role==="viewer");
 const link=ticket&&!tunnel?url+(ticket.instant?"/#instant=":"/#pair=")+ticket.code+"&id="+ticket.id:"";
 async function copy(){
   if(!link)return;
   try{await navigator.clipboard.writeText(link);report("Invitation copied. Send it privately.");showLink(false)}
   catch{showLink(true);report("Copy the selected link manually. Send it privately.");
     requestAnimationFrame(()=>field.current?.select())}
 }
 const [now,tick]=useState(Date.now());
 const available=users.filter(u=>u.enabled&&(!tunnel||u.role==="viewer"));
 async function load(){
   const current=++serial.current;
   try{
     const data:Row[]=await (await request('devices',{signal:AbortSignal.timeout(3800)})).json();
     if(current!==serial.current)return;
     show(data);stamp(Date.now());fail('');
     set(prev=>prev&&data.some(r=>r.id===prev.id&&!r.paired)?prev:undefined);
   }catch(e){if(current===serial.current){fail(problem(e));stamp(0);set(undefined)}}
 }
 useEffect(()=>{
   load();
   const timer=setInterval(load,4000);
   const clock=setInterval(()=>tick(Date.now()),1000);
   return ()=>{clearInterval(timer);clearInterval(clock);serial.current++}
 },[]);
 async function invite(e:React.FormEvent<HTMLFormElement>){
   e.preventDefault();if(busy)return;
   const form=e.currentTarget;
   const data=new FormData(form);
   const user=String(data.get('account')),label=String(data.get('label')).trim();
   if(tunnel&&!available.some(u=>u.user===user)){fail("Choose an enabled Viewer.");return}
   wait(true);fail('');tell('');
   try{
     const ip=!tunnel&&guests?String(data.get("guest")):undefined;
     const instant=!tunnel&&viewer&&data.get("mode")==="instant";
     const r=await (await request('devices',post({user,label,ip,instant}))).json();
     showLink(false);report("");tick(Date.now());selectAccount("");set({...r,user,label,ip,instant,until:Date.now()+r.seconds*1000});form.reset();
     await load();
   }catch(e){fail(problem(e))}finally{wait(false)}
 }
 async function delegate(row:Row){
   wait(true);fail("");tell("");
   try{
     await request("tv/delegate",post({id:row.id,allow:!row.delegate}));
     ask("");tell(row.delegate?"TV approval turned off. Revoke existing TVs separately.":"This browser may approve TVs while its viewer session is active.");
     await load()
   }catch(e){fail(problem(e))}finally{wait(false)}
 }
 async function trust(row:Row,remember=false){
   wait(true);fail("");tell("");
   try{
     await request("trust-viewer",post({id:row.id,remember}));ask("");
     tell(remember?"Remembered for up to 30 days on this home network.":"Viewer session extended until sign-out, revocation or sharing shutdown.");await load()
   }catch(e){fail(problem(e))}finally{wait(false)}
 }
 async function remove(row:Row,end=false){
   wait(true);fail('');tell('');
   try{
     await request(end?'end-sessions':'revoke',post({id:row.id}));ask('');
     tell(end?'Sessions ended. This browser can sign in again.':'Removed '+row.label+'. Any sessions for this approval have ended.');await load()
   }catch(e){fail(problem(e))}finally{wait(false)}
 }
 const elapsed=(now-updated)/1000;
 const fresh=updated>0&&elapsed<10&&elapsed>=-1;
 const recent=(r:Row)=>!paused&&r.seen!==null&&r.seen+Math.max(0,elapsed)<15;
 const age=(r:Row)=>Math.max(0,Math.floor((r.seen??0)+elapsed));
 const visible=rows.filter(r=>(filter==="all"||(filter==="active"&&fresh&&recent(r))||(filter==="pending"&&!r.paired)||(filter==="approved"&&r.paired))&&
    [r.user,r.label,tunnel?"":r.ip??""].some(s=>s.toLowerCase().includes(query.trim().toLowerCase())));
 const secs=ticket?Math.max(0,Math.ceil((ticket.until-now)/1000)):0;
 return <div className="devices">
   <section><h3><MonitorSmartphone size={18}/>{tunnel?paused?"Tunnel devices":"Pair a Viewer":paused?"Paired devices":"Browser pairing"}</h3><button aria-label="Refresh browsers" onClick={load}><RefreshCw size={15}/></button></section>
   {!paused&&<p>{tunnel?"Choose a Viewer and label the browser or TV. Send the username and password separately. Each device needs its own code.":"Pair one browser per invitation. Stopping sharing clears approvals. Only remembered home viewers can resume after a restart."}</p>}
   {error&&<p role="alert">{error}</p>}{note&&<p role="status">{note}</p>}
   {!paused&&<>{ticket&&secs>0?<div className="qr">
     {!tunnel&&<QRCodeSVG value={link} size={220} marginSize={4} level="M" title="Hostia pairing invitation"/>}
     <div><h3>{ticket.label} · {ticket.user}</h3>
     {!tunnel&&ticket.ip&&<p>Guest IP · {ticket.ip}</p>}
     {tunnel?<><p>Send this code privately. Enter it under Pairing code on the Viewer sign-in page.</p>
     <code>{display(ticket.code)}</code></>:ticket.instant?<p><strong>Instant access</strong> · Whoever opens this first signs in as {ticket.user}. Show it only to the intended viewer.</p>:<><p>Share the link privately or scan this QR. The guest only needs their password after verifying the certificate. Manual code</p>
     <code>{display(ticket.code)}</code></>}
     <p>One use · {Math.floor(secs/60)}:{String(secs%60).padStart(2,'0')} left</p>
     <div className="group">{!tunnel&&<button type="button" className="primary" onClick={copy}>Copy invitation</button>}
     <button type="button" onClick={()=>set(undefined)}>Hide code</button></div>
     {!tunnel&&reveal&&<input className="inviteLink" ref={field} aria-label="Invitation link" readOnly onFocus={e=>e.target.select()} value={link}/>}
     {copied&&<p role="status">{copied}</p>}</div>
   </div>:available.length?<form onSubmit={invite}>
      {!tunnel&&guests&&<label>Guest network<select name="guest" required key={guests.join(",")} defaultValue={guests.length===1?guests[0]:""}>
       <option value="">Choose an address</option>{guests.map(g=><option key={g}>{g}</option>)}</select></label>}
      <label>{tunnel?"Viewer":"Account"}<select name="account" required value={account} onChange={e=>selectAccount(e.target.value)}><option value="">Select a person</option>
       {available.map(u=><option key={u.user} value={u.user}>{u.user}</option>)}</select></label>
      {!tunnel&&viewer&&<label>Sign-in<select key={account} name="mode" defaultValue="instant">
        <option value="instant">Instant access</option><option value="password">Password required</option>
      </select></label>}
      <label>Browser label<input name="label" maxLength={40} placeholder="Sam’s phone" required/></label>
      <button className="primary" disabled={busy}>{!tunnel&&<QrCode size={17}/>}{!tunnel&&viewer?"Create invitation":"Create pairing code"}</button>
   </form>:<p>Enable or create a {tunnel?"Viewer":"Member or Viewer"} in People first.</p>}
   {tunnel?<p>Codes last up to five minutes. Hiding a code leaves it valid. Choose Cancel invitation to revoke it.</p>:<p>Instant access signs in the first person to open the QR or link with the selected Viewer’s permissions. It expires in five minutes. Members and two-step accounts require a password. Password invitations expire in {guests?.length?"up to five":"30"} minutes. Hiding a code leaves it valid. Cancel invitations you no longer need.</p>}</>}
   <div className="activity">
    <h3>{tunnel?"Tunnel activity":"Guest activity"}</h3>
    <p>{fresh?"Updated "+new Date(updated).toLocaleTimeString()+" · Refreshes every 4 seconds":updated?"Last update is stale. Refresh browsers to check.":"Waiting for a browser update…"}</p>
    <div className="metrics">{[
      ["active","Recent",rows.filter(recent).length],
      ["approved","Approved",rows.filter(r=>r.paired).length],
      ["pending","Pending",rows.filter(r=>!r.paired).length]
    ].map(([key,name,value])=><button type="button" key={key} aria-pressed={filter===key} onClick={()=>pick(filter===key?"all":String(key))}>
      <strong>{fresh?value:"—"}</strong><span>{name}</span></button>)}</div>
    <p>{paused?"Sharing is paused. Guest requests are blocked.":"Recent means a signed-in device contacted the hub in the last 15 seconds. Background checks count. A quiet device may still be playing buffered media."} Approval lets a device sign in again.</p>
    <div className="group"><input aria-label="Find a guest" placeholder={tunnel?"Name or browser":"Name, browser or IP"} value={query} onChange={e=>search(e.target.value)}/>
    <button type="button" onClick={()=>{search("");pick("all")}}>Show all</button></div>
    {!visible.length&&fresh&&<p>{rows.length?"No matching guests.":"No invitations yet."}</p>}
   </div>
   {visible.map(r=><section className="row activityRow" key={r.id}>
     <div><b>{r.label} · {r.user}</b><p>{!tunnel&&r.ip&&r.ip+' · '}{r.paired?(r.id.startsWith('tv-')?'Paired TV':'Paired device'):'Waiting for sign-in'}</p>
       {fresh&&r.paired&&<p className={recent(r)?"recent":""}>{r.sessions?(paused?"Paused":recent(r)?"Recent":"Quiet")+" · "+r.sessions+" session"+(r.sessions===1?"":"s")+" · Last request "+age(r)+"s ago":"No current session"}</p>}
     </div>
     {!tunnel&&fresh&&r.paired&&(r.delegate||!paused&&!r.id.startsWith("tv-")&&r.sessions===1&&users.some(u=>u.user===r.user&&("role" in u&&u.role==="viewer")))&&
       (r.delegate?<button disabled={busy} onClick={()=>delegate(r)}>Stop TV approvals</button>:confirm==="delegate-"+r.id?
       <div className="group"><p>Only allow a private phone browser. Anyone using it can approve TVs as {r.user} while this session is active. Revoke any approved TVs separately.</p>
       <button onClick={()=>ask("")}>Cancel</button><button disabled={busy} onClick={()=>delegate(r)}>Allow this phone</button></div>:
       <button disabled={busy} onClick={()=>ask("delegate-"+r.id)}>Allow TV approvals</button>)}
     {!tunnel&&fresh&&r.remembered&&<p>Remembered across restarts · up to 30 days</p>}
     {!tunnel&&fresh&&!r.remembered&&r.trusted&&<p>Trusted viewer · no hourly timeout</p>}
     {!tunnel&&!paused&&fresh&&r.eligible&&!r.remembered&&r.sessions===1&&(confirm==="trust-"+r.id?
      <div className="group"><p>Anyone with the remote can use this account. Trust this session lasts until sharing stops or the hub restarts. Remember for 30 days also works after a restart on the same address. Select Stay signed in on the TV first. End sessions or Revoke clears remembered access.</p>
      <button disabled={busy} onClick={()=>trust(r)}>Trust this session</button><button disabled={busy} onClick={()=>trust(r,true)}>Remember for 30 days</button><button onClick={()=>ask("")}>Cancel</button></div>:
      <button disabled={busy} onClick={()=>ask("trust-"+r.id)}>Keep viewer signed in</button>)}
     {confirm===r.id||confirm==="end-"+r.id?<div className="group">
       <p>{confirm===r.id?(r.paired?"End sessions and remove browser approval?":"Cancel this unused invitation?"):"End sessions and keep this browser approved?"}</p>
       <button onClick={()=>ask('')}>Keep</button><button disabled={busy} onClick={()=>remove(r,confirm!==r.id)}>{confirm===r.id?"Confirm removal":"Confirm sign-out"}</button></div>:
     <div className="group">{fresh&&(r.sessions>0||r.remembered)&&<button disabled={busy} onClick={()=>ask("end-"+r.id)}>End sessions</button>}
     <button disabled={busy} onClick={()=>ask(r.id)}>{r.paired?'Revoke':'Cancel invitation'}</button></div>}
   </section>)}
 </div>
}
