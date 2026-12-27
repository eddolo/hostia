import React,{useEffect,useRef,useState} from "react";
import {Copy,Download,Link2,RefreshCw} from "lucide-react";
import {QRCodeSVG} from "qrcode.react";
import {Devices} from "./Devices";

export type TunnelProvider="cloudflare"|"ngrok";
type Availability=Record<TunnelProvider,boolean>&{installable:boolean};
type Request=(path:string,init?:RequestInit)=>Promise<Response>;
type Setup={request:Request,reload:()=>Promise<void>,viewers:boolean,lock:(busy:boolean)=>void};
const names={cloudflare:"Cloudflare Quick Tunnel",ngrok:"ngrok"};
const post=(body:object)=>({method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(body)});

export function TunnelSetup({request,reload,viewers,lock}:Setup){
 const [available,setAvailable]=useState<Availability>();
 const [provider,choose]=useState<TunnelProvider>("cloudflare");
 const [consent,agree]=useState(false),[busy,wait]=useState(""),[error,warn]=useState("");
 const loading=useRef(0);
 async function check(){
   const id=++loading.current;
   agree(false);warn("");wait("Checking installed tools…");setAvailable(undefined);
   try{
     const tools:Availability=await (await request("tunnel")).json();
     if(id!==loading.current)return;
     setAvailable(tools);choose(!tools.cloudflare&&tools.ngrok?"ngrok":"cloudflare");
   }catch(e){if(id===loading.current)warn(e instanceof Error&&e.name==="Error"?e.message:"Couldn’t check tunnel tools. Refresh here on the host.")}
   finally{if(id===loading.current)wait("")}
 }
 useEffect(()=>{void check();return ()=>{loading.current++}},[]);
 const install=provider==="cloudflare"&&!available?.cloudflare&&available?.installable;
 async function start(download:boolean){
   if(busy||!available||(download?!install:!viewers||!consent||!available[provider]))return;
   lock(true);agree(false);warn("");
   wait(download?"Downloading and verifying cloudflared…":"Starting the tunnel. This can take up to 35 seconds…");
   try{
     if(download){
       await request("tunnel/install",post({confirm:true}));
       await check();
     }else{
       await request("tunnel",post({provider,confirm:true}));
       await reload();
     }
   }catch(e){
     warn(e instanceof Error&&e.name==="Error"?e.message:
       download?"Couldn’t confirm installation. Refresh tools before trying again.":"Couldn’t confirm the tunnel. Check sharing status before trying again.");
     if(!download)await reload().catch(()=>warn("Refresh the dashboard to see whether the tunnel started."));
   }finally{wait("");lock(false)}
 }
 return <div className="tunnelSetup">
   <section><h3>Temporary link</h3><button type="button" disabled={!!busy} onClick={check}><RefreshCw size={15}/>Refresh tools</button></section>
   <p>Give a Viewer up to one hour of browser or Hostia TV access over the internet. No public IP, router changes or VPN needed. Keep the hub running.</p>
   {available&&<div className="plan">
     <label>Tunnel provider<select disabled={!!busy} value={provider} onChange={e=>{choose(e.target.value as TunnelProvider);agree(false);warn("")}}>
       <option value="cloudflare">Cloudflare Quick Tunnel</option><option value="ngrok">ngrok</option>
     </select></label>
     <p>{provider==="cloudflare"?"For testing only. Cloudflare limits Quick Tunnels to 200 simultaneous requests. Streaming may stall under load.":"The free ngrok address is fixed and can be reused next time. Access expires even if the address stays the same. Your plan’s usage limits apply."}</p>
     <p className="tunnelWarning"><strong>{provider==="cloudflare"?"Cloudflare":"ngrok"} can read traffic through this link, including passwords, pairing codes, files and media.</strong> Use a dedicated Viewer with a unique password and non-sensitive test data.</p>
     {install?<><p>Install cloudflared for Windows x64 from Cloudflare’s official GitHub release. Hostia verifies the download and saves it to <strong>{"%LOCALAPPDATA%\\HostiaTools\\cloudflared.exe"}</strong>. Installing leaves sharing off.</p>
       <button type="button" disabled={!!busy} onClick={()=>start(true)}><Download size={16}/>Install cloudflared</button></>:
     !available[provider]?<p>{provider==="cloudflare"?"Install cloudflared on this host and make it available on PATH.":"Install ngrok on this host, configure your account in ngrok and make it available on PATH."} Then select Refresh tools.</p>:
     <>
       <p>Anyone with the address can reach the sign-in page. New browsers need a one-time code and the Viewer’s password. Starting clears saved home approvals. Your sharing timer can end access sooner.</p>
       {!viewers?<p>Create or enable a Viewer in People first.</p>:<>
         <label className="consent"><input type="checkbox" disabled={!!busy} checked={consent} onChange={e=>agree(e.target.checked)}/>I agree to share through {names[provider]} for up to one hour and understand what the provider can read.</label>
         <button type="button" className="primary" disabled={!!busy||!consent} onClick={()=>start(false)}><Link2 size={16}/>Create temporary link</button>
       </>}
     </>}
   </div>}
   {busy&&<p role="status">{busy}</p>}{error&&<p role="alert">{error}</p>}
 </div>
}

// Share only the provider's HTTPS origin, never an invitation, code or network handle.
function publicAddress(raw:string,provider:TunnelProvider){
 try{
   const url=new URL(raw);
   if(raw!==url.origin&&raw!==url.origin+"/")return "";
   const [label,domain,tld,extra]=url.hostname.split(".");
   if(url.protocol!=="https:"||url.port||extra!==undefined||!/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(label))return "";
   const allowed=provider==="cloudflare"?domain==="trycloudflare"&&tld==="com":
     provider==="ngrok"&&(domain==="ngrok-free"||domain==="ngrok")&&(tld==="app"||tld==="dev");
   return allowed?url.origin:"";
 }catch{return ""}
}
type Live={provider:TunnelProvider,url:string,remaining:number|null,paused:boolean,request:Request,
  users:{user:string,role:string,enabled:boolean}[],stop:()=>Promise<void>};
export function TunnelLive({provider,url,remaining,paused,users,request,stop}:Live){
 const address=publicAddress(url,provider);
 const [left,tick]=useState(remaining??0),[copied,note]=useState("");
 const field=useRef<HTMLInputElement>(null);
 useEffect(()=>{
   const expires=Date.now()+(remaining??0)*1000;
   const update=()=>tick(Math.max(0,Math.ceil((expires-Date.now())/1000)));
   update();
   const timer=setInterval(update,1000);
   return ()=>clearInterval(timer);
 },[remaining]);
 async function copy(){
   try{await navigator.clipboard.writeText(address);note("Address copied. Send the pairing code separately.")}
   catch{field.current?.select();note("Copy the selected address manually.")}
 }
 return <>
   <div className="directNotice tunnelLive">
     <section><h3>Temporary tunnel · {names[provider]}</h3>
       <strong role="timer">{paused?"Paused · ":""}{left?Math.floor(left/60)+":"+String(left%60).padStart(2,"0")+" left":"Checking expiry…"}</strong>
     </section>
     {paused?<p>The timer keeps running while access is paused.</p>:left>0&&(address?<div className="tunnelAddress">
       <QRCodeSVG value={address} size={160} marginSize={4} level="M" title="Temporary tunnel address only"/>
       <div><label>Viewer sign-in address<input ref={field} value={address} readOnly onFocus={e=>e.currentTarget.select()}/></label>
         <button type="button" onClick={copy}><Copy size={15}/>Copy address</button>
         {copied&&<p role="status">{copied}</p>}
         <p>Open in a browser or enter the address on Hostia TV 0.2.2 or later. Create a separate pairing code for each device below.</p>
       </div>
     </div>:<p role="alert">No public HTTPS address was returned. Stop the tunnel and try again.</p>)}
     <p>{provider==="ngrok"?"ngrok can reuse this address on a later tunnel. ":""}The provider can read credentials and media. Stopping disconnects Viewers and clears approvals.</p>
     <button type="button" onClick={stop}>Stop tunnel</button>
   </div>
   {left>0&&<Devices tunnel paused={paused||!address} key={String(paused)} request={request} users={users} url={address}/>}
 </>
}
