import React,{useRef,useState} from "react";
import {isTauri,invoke} from "@tauri-apps/api/core";
import {Server,ExternalLink,X} from "lucide-react";

type Bookmark={name:string,address:string};
const key="hostia.bookmarks.v1";
function clean(input:string){
 const s=input.trim();
 if(!/^https:\/\/(?:\d{1,3}(?:\.\d{1,3}){3}|\[[\da-f:]+\]):4783[24]\/?$/i.test(s))return "";
 try{
   const url=new URL(s);
   if(url.origin!==s.replace(/\/$/,"").toLowerCase())return "";
   return url.origin
 }catch{return ""}
}
function read():Bookmark[]{
 try{
   const a=JSON.parse(localStorage.getItem(key)||"[]");
   return Array.isArray(a)?a.filter(b=>typeof b?.name==="string"&&typeof b.address==="string"&&clean(b.address)===b.address).slice(0,24):[]
 }catch{return []}
}
export function Hubs(){
 const dialog=useRef<HTMLDialogElement>(null);
 const [rows,set]=useState(read),[name,label]=useState(""),[address,type]=useState(""),[error,warn]=useState("");
 function store(next:Bookmark[]){
   try{localStorage.setItem(key,JSON.stringify(next));set(next);warn("");return true}
   catch{warn("This browser blocks local storage. Open the address directly instead.");return false}
 }
 async function open(value:string){
   const address=clean(value);
   if(!address)return warn("Enter the HTTPS address only, without an invitation code or path.");
   const u=new URL(address);
   if(isTauri()){
     try{await invoke("open_bookmark",{ip:u.hostname.replace(/[\[\]]/g,""),port:Number(u.port)})}
     catch{warn("Could not open this hub. Check the address.")}
   }else window.open(address,"_blank","noopener,noreferrer");
 }
 return <><button className="hubListButton" aria-label="My hubs" onClick={()=>{set(read());warn("");dialog.current?.showModal()}}><Server size={16}/>My hubs</button>
 <dialog className="hubList" ref={dialog} aria-label="My hubs">
  <section><h2>My hubs</h2><button aria-label="Close hubs" onClick={()=>dialog.current?.close()}><X size={16}/></button></section>
  <p>Open another hub in a separate browser tab. This session stays open. Sign in separately and verify the address with the owner.</p>
  {rows.map(b=><div className="savedHub" key={b.address}><button onClick={()=>open(b.address)}><ExternalLink size={16}/><div>{b.name}<code>{b.address}</code></div></button><button aria-label={"Forget "+b.name} onClick={()=>store(rows.filter(r=>r.address!==b.address))}>Forget</button></div>)}
  <form onSubmit={e=>{
   e.preventDefault();const url=clean(address);
   if(!url||!name.trim())return warn("Enter a nickname and the hub’s HTTPS IP address with port 47832 or 47834. Leave out invitation codes.");
   const next=[{name:name.trim(),address:url},...rows.filter(b=>b.address!==url)];
   if(next.length>24)return warn("Forget a hub before adding another.");
   if(store(next)){type("");label("")}
  }}>
   <label>Nickname<input value={name} onChange={e=>label(e.target.value)} maxLength={48} placeholder="Family hub"/></label>
   <label>Hub address<input value={address} onChange={e=>type(e.target.value)} maxLength={100} placeholder="https://192.168.1.20:47832" autoComplete="off"/></label>
   <section><button className="primary">Save hub</button><button type="button" onClick={()=>open(address)}>Open once</button></section>
  </form>
  {error&&<p role="alert">{error}</p>}
  <p>Saved names and addresses are visible to anyone using this browser profile on this site. No passwords or invitation codes are stored here. Use Open once on shared devices.</p>
 </dialog></>
}
