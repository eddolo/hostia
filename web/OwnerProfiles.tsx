import React,{useEffect,useState} from "react";
import {Monitor,Globe} from "lucide-react";
import type {Props} from "./Drive";
import "./ownerProfiles.css";

type Profile={reference:string,label:string,desktop:boolean,current:boolean,active:boolean,saved:number|null,used:number|null,expires:number|null};
const date=(seconds:number|null)=>seconds?new Date(seconds*1000).toLocaleString():"Unknown";
const name=(row:Profile)=>row.label||(row.desktop?"Desktop app":"Local browser");

export function OwnerProfiles({request}:{request:Props["request"]}){
 const [list,set]=useState<Profile[]>(),[busy,wait]=useState(false),[msg,tell]=useState("");
 const [target,choose]=useState("");
 async function load(change?:object){
  if(busy)return;
  wait(true);tell("");
  try{
   if(change)await request("owner-profiles",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(change)});
   const rows:Profile[]=await (await request("owner-profiles")).json();
   set(rows);choose("");
   if(change)tell("Saved sign-ins updated.")
  }catch{
   set(undefined);choose("");tell("Could not confirm saved sign-ins. Refresh the list before trying again.")
  }finally{wait(false)}
 }
 useEffect(()=>{load()},[]);
 return <div className="ownerProfiles">
  <div className="profileHeading"><h2>Saved owner sign-ins</h2><button type="button" disabled={busy} onClick={()=>load()}>Refresh profiles</button></div>
  <p>Each desktop app or browser profile has its own sign-in. A time limit starts when you save it and ends access even during use. TV and guest access are separate.</p>
  {list?.length===0&&<p>No saved profiles. Choose Stay signed in on this PC at sign-in with the owner timer set to Never.</p>}
  {list?.map(row=>{
   const id=row.reference;
   const Icon=row.desktop?Monitor:Globe;
   return <div className="savedOwner" key={id}>
    <div className="profileHeading"><strong><Icon size={18}/>{name(row)}</strong><small>{row.current?"This profile":row.active?"Signed in":"Saved"} · {id.slice(0,6)}</small></div>
    <p>Last sign-in · {date(row.used)}<br/>Expires · {row.expires?date(row.expires):"No time limit"}</p>
    {target===id?<form onSubmit={e=>{
      e.preventDefault();
      const label=new FormData(e.currentTarget).get("label");
      load({action:"rename",reference:id,label})
    }}>
      <label>Profile name<input name="label" defaultValue={row.label} maxLength={40} placeholder="e.g. Study browser"/></label>
      <button disabled={busy}>Save name</button>
      <button type="button" disabled={busy} onClick={()=>choose("")}>Cancel</button>
    </form>:target==="expiry"+id?<form onSubmit={e=>{
      e.preventDefault();
      const hours=Number(new FormData(e.currentTarget).get("hours"));
      load({action:"limit",reference:id,hours})
    }}>
      <label>End access after<select name="hours" defaultValue="" required>
       <option disabled value="">Choose a limit</option>
       <option value="1">1 hour</option><option value="24">1 day</option>
       <option value="168">7 days</option><option value="720">30 days</option>
       <option value="0">No time limit</option>
      </select></label>
      <button disabled={busy}>Save limit</button>
      <button type="button" disabled={busy} onClick={()=>choose("")}>Cancel</button>
    </form>:target==="remove"+id?<div>
     <p>Sign out {name(row)} and remove its saved access? The owner password will be required next time.</p>
     <button type="button" disabled={busy} onClick={()=>load({action:"forget",reference:id})}>Confirm removal</button>
     <button type="button" disabled={busy} onClick={()=>choose("")}>Cancel</button>
    </div>:<div>
     <button type="button" disabled={busy} onClick={()=>choose(id)}>Rename</button>
     <button type="button" disabled={busy} onClick={()=>choose("expiry"+id)}>Set expiry</button>
     {!row.current&&<button type="button" disabled={busy} onClick={()=>choose("remove"+id)}>Forget profile</button>}
    </div>}
   </div>
  })}
  <span role="status">{busy?"Checking profiles…":msg}</span>
 </div>
}
