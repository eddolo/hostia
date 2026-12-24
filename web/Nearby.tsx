import React,{useRef,useEffect,useState} from "react";
import {isTauri,invoke} from "@tauri-apps/api/core";
import {Radar} from "lucide-react";
import "./nearby.css";

type Info={name:string,seconds:number,failed:boolean};
type Found={ip:string,name:string};
export function Visibility({request}:{request:(path:string,init?:RequestInit)=>Promise<Response>}){
 const [info,set]=useState<Info>(),[name,type]=useState(""),[error,warn]=useState(""),[busy,lock]=useState(false);
 const revision=useRef(0),saving=useRef(false);
 async function update(value?:string|null){
   if(saving.current)return;
   const change=value!==undefined;
   const id=++revision.current;
   if(change){saving.current=true;lock(true)}
   try{
     const data=await (await request("discovery",change?{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({name:value})}:{})).json();
     if(id===revision.current){set(data);warn("")}
   }catch(e){if(id===revision.current)warn(String(e))}
   finally{if(change){saving.current=false;lock(false)}}
 }
 useEffect(()=>{update();const timer=setInterval(()=>update(),5000);return ()=>{clearInterval(timer);revision.current++}},[]);
 return <div className="visibility">
 <h3>Nearby discovery</h3>
 <p>Anyone on this network can see the name and IP address while you announce. Use a nickname without personal details. Hiding keeps sharing and sign-in settings active.</p>
 {info && info.seconds>0?<div className="discoveryRow"><span>Announcing {info.name} · {Math.ceil(info.seconds/60)} min left</span>
 <button disabled={busy} onClick={()=>update(null)}>Hide now</button></div>:
 <div className="discoveryRow"><input aria-label="Discovery name" maxLength={48} placeholder="Discovery name" value={name} onChange={e=>type(e.target.value)}/>
 <button disabled={busy||!name.trim()} onClick={()=>update(name.trim())}>Show for 10 minutes</button></div>}
 {info?.failed&&<p role="alert">Announcements stopped. Check the adapter or share the HTTPS address.</p>}
 {error&&<p role="alert">{error}</p>}
 </div>
}

export function Nearby(){
 const modal=useRef<HTMLDialogElement>(null);
 const [found,set]=useState<Found[]>([]),[busy,lock]=useState(false),[error,warn]=useState("");
 async function listen(){
   if(busy)return;
   set([]);lock(true);warn("");
   try{set(await invoke<Found[]>("nearby_hubs"))}
   catch(e){warn(String(e))}
   finally{lock(false)}
 }
 if(!isTauri())return null;
 return <>
 <button type="button" onClick={()=>{modal.current?.showModal();listen()}}><Radar size={16}/>Find hubs</button>
 <dialog className="nearby" aria-label="Nearby hubs" ref={modal}>
 <div className="discoveryRow"><h2>Nearby hubs</h2><button onClick={()=>modal.current?.close()}>Close</button></div>
 <p>Ask the owner to turn on Nearby discovery on the same private network. This PC’s own hub won’t appear.</p>
 <p className="verify">Names can be copied. Before entering a code or password, compare the browser certificate’s full SHA-256 fingerprint with the owner’s Network panel. Stop if you can’t verify it.</p>
 <div role="status">{busy?"Listening for 4 seconds…":error||(!found.length?"No hubs heard. Try the owner’s QR code or HTTPS address.":"Results expire in one minute.")}</div>
 {found.map(h=><div className="discoveryRow result" key={h.ip}><div><h3>{h.name}</h3><code>https://{h.ip}:47832</code></div>
 <button onClick={()=>invoke("open_nearby",{ip:h.ip}).catch(e=>warn(String(e)))}>Open in browser</button></div>)}
 <button disabled={busy} onClick={listen}>Listen again</button>
 </dialog></>
}
