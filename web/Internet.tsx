import React,{useEffect,useState} from "react";
import {Globe,RefreshCw} from "lucide-react";
import "./internet.css";
type Adapter={ip:string,kind:string};
type Report={message:string,public:string,forward:boolean};
type Props={request:(path:string,init?:RequestInit)=>Promise<Response>,reload:()=>Promise<void>,accounts:boolean};

export function Internet({request,reload,accounts}:Props){
 const [rows,list]=useState<Adapter[]>([]),[ip,select]=useState(""),[wan,router]=useState(""),[guest,allow]=useState("");
 const [report,show]=useState<Report>(),[busy,wait]=useState(false),[error,warn]=useState(""),[ok,agree]=useState(false);
 const [viewer,limit]=useState(false);
 const [persistent,keep]=useState(false);
 const [suggested,setSuggested]=useState(false);
 const privateIP=rows.find(a=>a.ip===ip)?.kind==="Private IPv4";
 function reset(){limit(false);keep(false);show(undefined);warn("");agree(false)}
 async function refresh(){
   setSuggested(false);reset();wait(true);list([]);select("");router("");allow("");
   try{list(await (await request("internet")).json())}
   catch(e){warn(String(e))}
   finally{wait(false)}
 }
 useEffect(()=>{refresh()},[]);
 async function suggest(){
   if(!guest.trim()||busy)return;
   reset();setSuggested(false);select("");router("");wait(true);
   try{
     const address=await (await request("internet/adapter",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({guest:guest.trim()})})).json();
     if(!rows.some(a=>a.ip===address))throw Error("The adapter changed. Refresh addresses.");
     select(address);setSuggested(true);
   }catch(e){warn(String(e).includes("deserialize")?"Enter just the guest’s public IP without brackets or a port.":String(e))}
   finally{wait(false)}
 }
 async function check(start:boolean){
   if(busy||!ip||(start&&(!ok||!guest.trim()||!report||!accounts)))return;
   wait(true);reset();
   try{
     const result=await request("internet",{method:"POST",headers:{"Content-Type":"application/json"},
       body:JSON.stringify({ip,wan:privateIP&&wan.trim()?wan.trim():null,guest:guest.trim()||null,viewer:start&&viewer,persistent:start&&persistent,start})});
     if(start){await reload();return}
     show(await result.json());
   }catch(e){
     const message=String(e);
     warn(message.includes("deserialize")?"Enter an IP address without brackets, a port or a URL.":message);
     if(start)await reload().catch(()=>warn("Could not confirm sharing status. Refresh Network before trying again."));
   }finally{wait(false)}
 }
 return <div className="internet">
   <section><h3>Direct internet access</h3><button disabled={busy} type="button" onClick={refresh}><RefreshCw size={15}/>Refresh addresses</button></section>
   <p>Check your own network without contacting a lookup service. Check route briefly reserves TCP 47834 without listening. It cannot prove someone outside can connect.</p>
   {rows.length===0&&!busy&&!error&&<p>No suitable addresses found. Check your connection and refresh.</p>}
   {rows.length>0&&<form onSubmit={e=>{e.preventDefault();check(false)}}>
    <label>Guest public IP<input autoComplete="off" disabled={busy} placeholder="One public IPv4 or IPv6 address" value={guest} onChange={e=>{
      reset();allow(e.target.value);
      if(suggested){setSuggested(false);select("");router("")}
    }}/></label>
    <button type="button" disabled={busy||!guest.trim()} onClick={suggest}>Find adapter</button>
    <p>{suggested?"Your system would use "+ip+" to reach this guest. Check that you control this network before continuing.":"Enter the guest’s IP to find an adapter automatically, or choose one below."}</p>
    <label>Hub address<select disabled={busy} required value={ip} onChange={e=>{reset();setSuggested(false);select(e.target.value);router("")}}>
     <option value="">Choose an adapter</option>{rows.map(a=><option key={a.ip} value={a.ip}>{a.ip} · {a.kind}</option>)}</select></label>
    {privateIP&&<label>Router WAN IPv4<input disabled={busy} autoComplete="off" placeholder="From the router’s Internet page" value={wan} onChange={e=>{reset();router(e.target.value)}}/></label>}
    <button type="submit" disabled={busy||!ip}>Check route</button>
   </form>}
   {report&&<div className="plan">
    <h3><Globe size={17}/> {report.message}</h3>
    <p>TCP 47834 was available on {ip}. The check has released it.</p>
    <p>Candidate address</p><code>https://{report.public.includes(":")?"["+report.public+"]":report.public}:47834</code>
    <p>{report.forward?"The router would need to forward TCP 47834 to "+ip+" on the same port.":"The firewall would need to allow TCP 47834 on the selected adapter."} Limit access to the guest’s source IP. Never publish the owner dashboard or LAN port.</p>
    {report.forward&&<p>To try temporary forwarding on a compatible PCP router, start direct access first and then choose Temporary forwarding. Skip manual forwarding if using PCP.</p>}
    {accounts?<>
    {!guest.trim()&&<p>Enter the guest’s public IP above and check the route again.</p>}
    <p>Start with one guest IP. Add more after starting if you manage forwarding manually. People sharing that IP can reach the sign-in page. A pairing code and account password are required. Verify the certificate before signing in.</p>
    <label>First guest permissions<select value={viewer?"viewer":"account"} onChange={e=>{limit(e.target.value==="viewer");agree(false)}}>
      <option value="account">Account permissions</option><option value="viewer">Viewer only</option>
    </select></label>
    <label>Access duration<select value={persistent?"continuous":"hour"} onChange={e=>{keep(e.target.value==="continuous");agree(false)}}>
      <option value="hour">One hour</option><option value="continuous">Until stopped</option>
    </select></label>
    {persistent&&<p>Sharing continues after sign-out and closing the dashboard. Stop it here before changing networks. A hub restart turns sharing off. Guest sessions still expire after one hour. An automatic sharing timer in Settings can stop access sooner.</p>}
    <label className="consent"><input type="checkbox" disabled={busy||!guest.trim()} checked={ok} onChange={e=>agree(e.target.checked)}/>I want to open the HTTPS listener {persistent?"until I stop sharing or the hub exits":"for one hour"}. I will remove any router or firewall rule afterwards.</label>
    <button type="button" className="primary" disabled={busy||!guest.trim()||!ok} onClick={()=>check(true)}>Start direct access</button></>:<p>First create an enabled Member or Viewer under People.</p>}
   </div>}
   {busy&&<p role="status">Checking settings…</p>}
   {error&&<p role="alert">{error}</p>}
 </div>
}
