import React,{useEffect,useState} from "react";
import {Activity,DatabaseBackup,HardDrive,Users,Wifi} from "lucide-react";
import "./hubCheck.css";

type Library={locked:boolean,used:number,quota:number,users:{enabled:boolean,role?:string}[],adapters:string[],
 network:null|{paused:boolean,vpn?:boolean,tunnel?:string,guest:string|null,bind:string,pairing:boolean,forwarding:null|{failed:boolean}}};
type Security={remote_sessions:number,local_guests:number};
type Backups={running:boolean,error:string|null,daily:boolean,schedule_error?:string|null,entries:{time:number}[]};
type Result={library?:Library,security?:Security,backups?:Backups,at:string};
type Props={request:(path:string,init?:RequestInit)=>Promise<Response>,go:(page:string)=>void,busy:boolean};

export function connection(l:Library){
 const n=l.network;
 if(l.locked)return ["Locked","Guest access is blocked. Only unlock sharing if you intend to let guests in.","Security"];
 if(n?.paused)return [n.tunnel?"Tunnel paused":"Sharing paused","Guests cannot use the hub until you resume sharing. Expiry timers continue.",n.guest?"Internet":"Network"];
 if(n?.tunnel)return l.users.some(u=>u.enabled&&u.role==="viewer")
   ?["Temporary tunnel","Check the time left and pair each new Viewer browser. The provider can read credentials and media.","Internet"]
   :["No Viewers","Create or enable a Viewer before sharing the temporary link.","People"];
 if(n?.forwarding?.failed)return ["Check router","The router did not renew the forwarding rule. Review the rule before inviting guests.","Internet"];
 if(n&&!n.guest&&!l.adapters.includes(n.bind))return ["Address changed","The sharing address is missing. Check Wi-Fi or Ethernet before restarting sharing. Stopping disconnects guests.","Network"];
 if(!l.users.some(u=>u.enabled))return [n?"No guest accounts":"Local only","Create or enable a viewer or member before inviting a guest.","People"];
 if(!n&&!l.adapters.length)return ["Local only","No private IPv4 address detected. Check Wi-Fi or Ethernet for home sharing.","Network"];
 if(!n)return ["Local only","Sharing is off. Use Connect if you want to invite someone.","Connect"];
 if(n.vpn)return ["Private VPN","Check both devices are connected to the same VPN and the guest’s VPN address still matches.","Internet"];
 if(n.guest)return ["Direct access","Check the allowed guest address and try the guest link from that network.","Internet"];
 return ["Home network",n.pairing?"Pairing is on. Open the guest link on another device on your home network.":"Password-only access is on. Review pairing before sharing the guest link.","Network"];
}

export function HubCheck({request,go,busy}:Props){
 const [turn,again]=useState(0),[data,set]=useState<Result>();
 useEffect(()=>{
  const controller=new AbortController();
  const signal=AbortSignal.any([controller.signal,AbortSignal.timeout(6500)]);
  async function read<T>(path:string):Promise<T|undefined>{
   try{return await (await request(path,{signal})).json()}catch{return undefined}
  }
  Promise.all([read<Library>("library"),read<Security>("security"),read<Backups>("backups")]).then(([library,security,backups])=>{
   if(!controller.signal.aborted)set({library,security,backups,at:new Date().toLocaleTimeString()})
  });
  return ()=>controller.abort()
 },[turn]);
 return <div className="hubCheck">
   <div className="checkTitle"><h3><Activity size={18}/>Hub check</h3>
    <button type="button" disabled={!data||busy} onClick={()=>{set(undefined);again(n=>n+1)}}>Run again</button></div>
   <p role="status">{data?"Checked at "+data.at+" on this device. Guest access needs a test from another device.":"Checking this hub…"}</p>
   {data&&<Results data={data} go={go} busy={busy}/>}
   <button type="button" className="checkHelp" onClick={()=>window.dispatchEvent(new Event("hostia-hub-check-help"))}>Troubleshoot hub checks</button>
 </div>
}

export function Results({data,go,busy}:{data:Result,go:Props["go"],busy:boolean}){
 const {library:l,security:s,backups:b}=data;
 const [mode,hint,target]=l?connection(l):["Unavailable","Check the hub connection and run again.",""];
 const limit=l?l.quota*1048576:0;
 const remaining=l?Math.max(0,limit-l.used):0;
 const latest=b?.entries.reduce((time,item)=>Math.max(time,item.time),0);
 const card=(icon:React.ReactNode,label:string,value:string,detail:string,page:string)=> <div className="checkItem">
  <div>{icon}{label}</div><strong>{value}</strong><p>{detail}</p>
  {page&&<button disabled={busy} type="button" onClick={()=>go(page)}>Open {page}</button>}
 </div>;
 return <div className="checkGrid">
  {card(<Wifi size={18}/>,"Sharing",mode,hint,target)}
  {card(<Users size={18}/>,"Guest sessions",s?String(s.remote_sessions+s.local_guests):"Unavailable",s?
    s.remote_sessions+" remote · "+s.local_guests+" on this host. One person can have several sessions.":"Run again to check signed-in guests.","Security")}
  {card(<HardDrive size={18}/>,"Hub quota",l?(remaining<1048576?(remaining?"Under 1 MiB left":"Full"):Math.floor(remaining/1048576)+" MiB left"):"Unavailable",
   l?l.quota+" MiB limit for stored content. "+(remaining<limit*.1?"Review uploads and Drive’s recycle bin.":"Disk space is separate."):"Run again to check the limit.","Files")}
  {card(<DatabaseBackup size={18}/>,"Local backups",b?((b.error||b.schedule_error)?"Check backup":b.running?"In progress":latest?new Date(latest*1000).toLocaleDateString():"None yet"):"Unavailable",
   b?((b.error||b.schedule_error)?"Open Backups for the error and next steps.":(b.daily?"Automatic schedule on. ":"Automatic schedule off. ")+(latest?"Verify the latest copy in Backups.":"Make a copy before upgrading.")):"Open Backups to check the folder.","Backups")}
 </div>
}
