import React,{useEffect,useState} from "react";
import "./tv-requests.css";
type Request=(path:string,init?:RequestInit)=>Promise<Response>;
type Row={id:string,digits:string,ip?:string};
type Data={rows:Row[],viewers:string[]};
export function TVRequests({request}:{request:Request}){
 const [data,set]=useState<Data>({rows:[],viewers:[]}),[error,fail]=useState(""),[busy,wait]=useState(false);
 useEffect(()=>{
   let alive=true,timer=0;
   async function poll(){
     try{
       const next=await (await request("tv/requests",{signal:AbortSignal.timeout(5000)})).json();
       if(alive)set(next);
     }catch{if(alive)set({rows:[],viewers:[]})}
     if(alive)timer=window.setTimeout(poll,3000)
   }
   poll();return ()=>{alive=false;clearTimeout(timer)}
 },[]);
 async function decide(row:Row,action:string,form:HTMLFormElement){
   if(busy)return;
   const f=new FormData(form);
   wait(true);fail("");
   try{
     await request("tv/requests",{method:"POST",headers:{"Content-Type":"application/json"},
      body:JSON.stringify({...row,action,user:f.get("user"),hour:f.get("time")==="hour"})});
     set(prev=>({...prev,rows:prev.rows.filter(r=>r.id!==row.id)}))
   }catch(e){fail(e instanceof Error?e.message:"Check the connection.")}finally{wait(false)}
 }
 if(!data.rows.length)return null;
 return <div className="tvRequests"><h2>TV access requests</h2>
 <p>Compare the six digits on both screens. Approve only a TV you recognize. Anyone using it gets Cinema and Music for the selected viewer.</p>
 {!data.viewers.length&&<p>Create an enabled Viewer in People or use manual sign-in for accounts with two-step login.</p>}
 {data.rows.map(row=><form key={row.id} onSubmit={e=>e.preventDefault()}>
 <div><small>{row.ip||"Home network"}</small><strong>{row.digits.slice(0,3)} {row.digits.slice(3)}</strong></div>
 <label>Viewer<select name="user" defaultValue={data.viewers.length===1?data.viewers[0]:""} required>
 <option value="">Choose viewer</option>{data.viewers.map(u=><option key={u}>{u}</option>)}</select></label>
 <label>Access<select name="time">{!row.ip&&<option value="sharing">Until sharing stops</option>}<option value="hour">Up to one hour</option></select></label>
 <button type="button" disabled={busy} onClick={e=>decide(row,"deny",e.currentTarget.form!)}>Deny</button>
 <button type="button" className="primary" disabled={busy||!data.viewers.length} onClick={e=>{const form=e.currentTarget.form!;if(form.reportValidity())decide(row,"approve",form)}}>Approve TV</button>
 </form>)}
 {error&&<p role="alert">{error}</p>}</div>
}
