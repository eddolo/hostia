import React,{useEffect,useState} from "react";
import {Activity,MonitorPlay,Music,HardDrive,Cpu} from "lucide-react";
import "./resources.css";

type Metrics={
 uptime_ms:number,cpu_us:number|null,memory_bytes:number|null,peak_memory:boolean,free_bytes:number|null,
 video:number,music:number,video_bytes:number,music_bytes:number
};
type Request=(path:string,init:RequestInit)=>Promise<Response>;

export function rates(previous:Metrics|undefined,next:Metrics){
 const ms=previous?next.uptime_ms-previous.uptime_ms:0;
 if(!previous||ms<250||ms>15000)return {};
 const bytes=next.video_bytes+next.music_bytes-previous.video_bytes-previous.music_bytes;
 const cpu=next.cpu_us!==null&&previous.cpu_us!==null?next.cpu_us-previous.cpu_us:-1;
 return {cpu:cpu>=0?cpu/(10*ms):undefined,rate:bytes>=0?bytes*1000/ms:undefined};
}

export function formatBytes(bytes:number|null){
 if(bytes===null)return "Unavailable";
 const units=["B","KiB","MiB","GiB","TiB"];
 let n=0;
 while(bytes>=1024&&n<units.length-1){bytes/=1024;n++}
 return bytes.toFixed(n>0&&bytes<100?1:0)+" "+units[n]
}

export function Resources({request}:{request:Request}){
 const [sample,set]=useState<(Metrics&ReturnType<typeof rates>)|null>();
 useEffect(()=>{
   let last:Metrics|undefined,timer:number|undefined;
   let current:AbortController|undefined;
   async function poll(){
     const controller=new AbortController();
     current=controller;
     try{
       const r=await request("resources",{signal:AbortSignal.any([controller.signal,AbortSignal.timeout(6000)])});
       const next:Metrics=await r.json();
       if(controller.signal.aborted)return;
       set({...next,...rates(last,next)});
       last=next;
     }catch{
       if(controller.signal.aborted)return;
       set(null);last=undefined;
     }
     timer=window.setTimeout(poll,3000);
   }
   function stop(){clearTimeout(timer);current?.abort();last=undefined}
   function visible(){
     stop();set(undefined);
     if(!document.hidden)poll();
   }
   document.addEventListener("visibilitychange",visible);
   visible();
   return ()=>{stop();document.removeEventListener("visibilitychange",visible)}
 },[]);
 const rate=sample?.rate;
 const cpu=sample?.cpu;
 return <div className="liveHub">
  <div className="liveTitle"><h3><Activity size={18}/>Live activity</h3><small>{sample?"Updates every 3 seconds":sample===null?"Unavailable · retrying":"Measuring…"}</small></div>
  {sample&&<>
   <div className="liveGrid">
    <div><span><MonitorPlay size={16}/>Video streams</span><strong>{sample.video}</strong></div>
    <div><span><Music size={16}/>Music streams</span><strong>{sample.music}</strong></div>
    <div><span>Media sent</span><strong>{rate===undefined?"Measuring…":formatBytes(rate)+"/s"}</strong></div>
    <div><span><Cpu size={16}/>Hub CPU</span><strong>{sample.cpu_us===null?"Unavailable":cpu===undefined?"Measuring…":cpu.toFixed(1)+"%"}</strong></div>
    <div><span>{sample.peak_memory?"Peak memory":"Hub memory"}</span><strong>{formatBytes(sample.memory_bytes)}</strong></div>
    <div><span><HardDrive size={16}/>Disk free</span><strong>{formatBytes(sample.free_bytes)}</strong></div>
   </div>
   <p>Streams count open transfers. Buffered playback can show zero. CPU uses 100% per core. Disk space is for the hub data drive.</p>
  </>}
 </div>
}
