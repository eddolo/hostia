import React,{useEffect,useState,useRef} from "react";
import type {Props} from "./Drive";
import "./together.css";

type Member={id:string,user:string,voice:boolean,quiet:boolean,speaking:boolean};
type Room={code:string,me:string,host:string,shared:boolean,position:number,revision:number,playing:boolean,
 people:Member[],messages:{id:number,user:string,text:string}[],signals:{from:string,data:string}[],phone:string};
type Peer={pc:RTCPeerConnection,stream:MediaStream};
type Params=Record<string,string|number|boolean>;
const device=()=>Array.from(crypto.getRandomValues(new Uint8Array(12)),x=>x.toString(16).padStart(2,"0")).join("");
const time=(ms:number)=>Math.floor(ms/60000)+":"+String(Math.floor(ms/1000)%60).padStart(2,"0");
function Feed({peer,user}:{peer:Peer,user:string}){
 const ref=useRef<HTMLVideoElement>(null);
 useEffect(()=>{const v=ref.current!;v.srcObject=peer.stream;v.play().catch(()=>{});return ()=>{v.srcObject=null}},[peer]);
 return <div><video ref={ref} aria-label={user+" call"} controls playsInline autoPlay/><small>{user}</small></div>
}
export function Together({request,video,invite,onRoom}:{request:Props["request"],video?:React.RefObject<HTMLVideoElement|null>,invite?:string,onRoom?:(v:boolean)=>void}){
 const [room,set]=useState<Room>(),[code,enter]=useState(""),[message,type]=useState(""),[error,fail]=useState("");
 const [busy,wait]=useState(false),[media,local]=useState<MediaStream>(),[muted,mute]=useState(false),[hidden,hide]=useState(false);
 const current=useRef<Room|undefined>(undefined),phone=useRef(""),id=useRef(device()),active=useRef(true);
 const streams=useRef(new Map<string,Peer>()),mic=useRef<MediaStream|undefined>(undefined),pending=useRef(false);
 const last=useRef(0),serial=useRef(0),log=useRef<HTMLDivElement>(null),baseVolume=useRef<number|undefined>(undefined);
 const speech=useRef(0),meter=useRef<AudioContext|undefined>(undefined);
 const host=room?.me===room?.host,can=host||room?.shared;
 async function api(action:string,params:Params={}):Promise<Room>{
   const res=await request("party",{method:"POST",headers:{"Content-Type":"application/json"},
    signal:AbortSignal.timeout(5500),body:JSON.stringify({action,speaking:Date.now()<speech.current,device:id.current,phone:phone.current,code:current.current?.code||code,...params})});
   if(!res.ok)throw Error("Party unavailable.");
   return res.json()
 }
 function state(){
   const v=video?.current;
   return {position:Math.round((v?.currentTime||0)*1000),playing:!!v&&!v.paused&&!v.ended&&v.readyState>=3}
 }
 function apply(r:Room){
   const v=video?.current;
   if(v&&v.readyState>=1&&(r.me!==r.host||r.revision!==last.current)){
     if(!v.seeking&&Math.abs(v.currentTime*1000-r.position)>900)v.currentTime=r.position/1000;
     if(!r.playing&&!v.paused)v.pause();
     if(r.playing&&v.paused&&!v.ended)v.play().catch(()=>fail("Press Play once to follow the host."));
   }
   if(v){
     const duck=r.people.some(p=>p.speaking);
     if(duck&&baseVolume.current==null){baseVolume.current=v.volume;v.volume*=.45}
     if(!duck&&baseVolume.current!=null){v.volume=baseVolume.current;baseVolume.current=undefined}
   }
   last.current=r.revision;current.current=r;set(r);onRoom?.(true);
 }
 function silence(){
   void meter.current?.close().catch(()=>{});meter.current=undefined;speech.current=0;
   mic.current?.getTracks().forEach(t=>t.stop());mic.current=undefined;
   streams.current.forEach(p=>p.pc.close());streams.current.clear();local(undefined);mute(false);
   if(video?.current&&baseVolume.current!=null)video.current.volume=baseVolume.current;
   baseVolume.current=undefined;
 }
 const [reconnecting,retry]=useState(false);
 function end(notify=true){
   retry(false);
   serial.current++;
   if(notify&&current.current)void api(invite?"unpair":"leave").catch(()=>{});
   silence();current.current=undefined;phone.current="";last.current=0;set(undefined);onRoom?.(false)
 }
 async function join(action:string){
   if(pending.current)return;
   pending.current=true;wait(true);fail("");
   try{
     const r=await api(action,invite?{code:invite.split(".")[0],phone:invite.split(".")[1]}:state());
     if(!active.current)return;
     phone.current=r.phone;apply(r);
   }catch{fail(invite?"This phone pass expired. Show a new QR on the TV.":"Open the same video, check the ten digits and use hub 0.38 or later.")}
   finally{pending.current=false;wait(false)}
 }
 async function command(action:string,params:Params={}){
   try{await api(action,params);fail("")}catch{fail("Action unavailable. Check host permissions and connection.")}
 }
 async function call(camera:boolean){
   if(mic.current){silence();await command("voice",{playing:false});return}
   const session=serial.current;
   wait(true);
   try{
     const tracks=await navigator.mediaDevices.getUserMedia({audio:{echoCancellation:true,noiseSuppression:true},video:camera?{width:320,height:180,frameRate:12}:false});
     if(!active.current||session!==serial.current){tracks.getTracks().forEach(t=>t.stop());return}
     mic.current=tracks;local(tracks);
     tracks.getAudioTracks()[0].onended=()=>{silence();void command("voice",{playing:false})};
     await api("voice",{playing:true});
     if(window.AudioContext&&mic.current===tracks){
       const ctx=new AudioContext();meter.current=ctx;
       const analyser=ctx.createAnalyser();analyser.fftSize=512;
       ctx.createMediaStreamSource(tracks).connect(analyser);
       const samples=new Uint8Array(512);
       const read=()=>{
         if(meter.current!==ctx)return;
         analyser.getByteTimeDomainData(samples);
         if(samples.some(s=>Math.abs(s-128)>15))speech.current=Date.now()+1000;
         setTimeout(read,120)
       };
       read()
     }
   }catch{silence();fail("Allow microphone or camera access on a trusted HTTPS connection. Chat still works.")}
   finally{wait(false)}
 }
 async function connect(r:Room){
   const stream=mic.current;
   if(!stream||busy)return;
   if(r.people.find(p=>p.id===r.me)?.quiet){silence();return}
   for(const [key,peer] of streams.current)if(!r.people.some(p=>p.id===key&&p.voice)){
     peer.pc.close();streams.current.delete(key)
   }
   async function send(to:string,pc:RTCPeerConnection){
     await pc.setLocalDescription();
     if(pc.iceGatheringState!=="complete")await new Promise<void>(resolve=>{
       const timer=setTimeout(resolve,1800);
       pc.onicegatheringstatechange=()=>{if(pc.iceGatheringState==="complete"){clearTimeout(timer);resolve()}}
     });
     if(mic.current===stream&&pc.localDescription&&pc.signalingState!=="closed")
       await api("signal",{to,text:JSON.stringify(pc.localDescription)})
   }
   for(const p of r.people){
     if(!p.voice||p.id===r.me||streams.current.has(p.id))continue;
     const pc=new RTCPeerConnection({iceServers:[]}),remote=new MediaStream();
     streams.current.set(p.id,{pc,stream:remote});
     pc.ontrack=e=>remote.addTrack(e.track);
     pc.onconnectionstatechange=()=>{if(pc.connectionState==="failed")fail("Direct call could not connect. Leave the call and retry on the same Wi-Fi.")};
     for(const kind of ["audio","video"]){
       const track=stream.getTracks().find(t=>t.kind===kind);
       pc.addTransceiver(track||kind,{direction:"sendrecv"});
     }
     if(r.me<p.id)void send(p.id,pc).catch(()=>fail("Call failed. Rejoin voice."))
   }
   for(const s of r.signals){
     const pc=streams.current.get(s.from)?.pc;
     if(!pc)continue;
     const d=JSON.parse(s.data);
     if((d.type==="offer"&&s.from<r.me)||(d.type==="answer"&&s.from>r.me)){
       await pc.setRemoteDescription(d);
       if(d.type==="offer")void send(s.from,pc).catch(()=>fail("Retry voice."))
     }
   }
 }
 const latest=useRef({api,state,connect,apply,end});latest.current={api,state,connect,apply,end};
 useEffect(()=>{
   active.current=true;
   const stop=()=>latest.current.end();
   window.addEventListener("pagehide",stop);
   return ()=>{active.current=false;window.removeEventListener("pagehide",stop);stop()}
 },[]);
 useEffect(()=>{
   if(!room)return;
   let cancelled=false,timer=0,errors=0;
   async function poll(){
     const r=current.current;
     if(!r||cancelled)return;
     try{
       if(video&&r.me===r.host)await latest.current.api("sync",{...latest.current.state(),revision:r.revision});
       if(cancelled)return;
       const data=await latest.current.api("poll");
       if(cancelled)return;
       if(errors)retry(false);errors=0;latest.current.apply(data);
       try{await latest.current.connect(data)}catch{fail("Voice connection interrupted. Rejoin the call.")}
     }catch{if(cancelled)return;retry(true);if(++errors>=2){latest.current.end(false);fail("Party ended or disconnected. Check your connection and ask the host for a current party code.");return}}
     if(!cancelled)timer=window.setTimeout(poll,850)
   }
   void poll();return ()=>{cancelled=true;clearTimeout(timer)}
 },[room?.code]);
 useEffect(()=>{if(log.current)log.current.scrollTop=log.current.scrollHeight},[room?.messages.at(-1)?.id]);
 return <section className={"together"+(invite?" companion":"")}>
 <header><strong>Hostia Together</strong>{room&&<button onClick={()=>end()}>{invite?"Disconnect":host?"End party":"Leave"}</button>}</header>
 {!room?invite?<><p>Use this phone for voice, chat and playback. Connect only if you recognise the TV and hub address.</p><button disabled={busy} onClick={()=>join("claim")}>Connect to TV</button></>:<div>
 <button disabled={busy} onClick={()=>join("create")}>Start watch party</button>
 <input aria-label="Party code" inputMode="numeric" placeholder="10-digit code" value={code} onChange={e=>enter(e.target.value.replace(/\D/g,"").slice(0,10))}/>
 <button disabled={busy||code.length!==10} onClick={()=>join("join")}>Join party</button></div>:<>
 <div><strong>{room.code.slice(0,5)} {room.code.slice(5)}</strong> · {time(room.position)} · {room.playing?"Playing":"Paused"} · {room.people.length}/6
 <button onClick={()=>hide(!hidden)}>{hidden?"Show chat":"Cinema mode"}</button></div>
 {can&&<div>{[-10000,0,10000].map(delta=><button key={delta} onClick={()=>command(delta<0?"rewind":delta>0?"forward":room.playing?"pause":"play")}>{delta===0?room.playing?"Pause":"Play":delta<0?"−10s":"+10s"}</button>)}</div>}
 {!hidden&&<>
 {host&&<button onClick={()=>command("share")}>{room.shared?"Restrict controls to host":"Let guests control playback"}</button>}
 <div>{room.people.map(p=><span className={p.speaking?"guestPill speaking":"guestPill"} key={p.id}>{p.voice?"● ":""}{p.user}{p.id===room.host?" · host":""}{p.id===room.me?" · you":""}
 {host&&p.id!==room.me&&<><button onClick={()=>command("mute",{to:p.id})}>{p.quiet?"Allow call":"Mute"}</button><button onClick={()=>command("remove",{to:p.id})}>Remove</button></>}</span>)}</div>
 <div className="partyLog" ref={log} role="log">{room.messages.map(m=><p key={m.id}><b>{m.user}</b> {m.text}</p>)}</div>
 <form onSubmit={e=>{e.preventDefault();if(message.trim()){void command("chat",{text:message});type("")}}}>
 <input placeholder="Message the party" aria-label="Party message" maxLength={240} value={message} onChange={e=>type(e.target.value)}/><button>Send</button></form>
 <div>{["❤️","😂","👏","😮"].map(text=><button key={text} onClick={()=>command("chat",{text})}>{text}</button>)}</div>
 {!media?<><small>Calls connect directly with participants and can reveal network addresses. Use headphones. Camera and mic start off.</small>
 <button disabled={busy} onClick={()=>call(false)}>Join voice</button><button disabled={busy} onClick={()=>call(true)}>Join with camera</button></>:<>
 <button onClick={()=>{media.getAudioTracks().forEach(t=>t.enabled=muted);mute(!muted)}}>{muted?"Unmute":"Mute mic"}</button>
 <button onClick={()=>call(false)}>Leave call</button></>}
 </>}
 {hidden&&media&&<button onClick={()=>call(false)}>Leave call</button>}
 <div className={hidden?"partyFeeds hiddenFeeds":"partyFeeds"}>{room.people.map(p=>{const peer=streams.current.get(p.id);return peer?<Feed key={p.id} peer={peer} user={p.user}/>:null})}</div>
 </>}
 {reconnecting&&<p role="status">Connection interrupted. Reconnecting to the party…</p>}{error&&<p role="alert">{error}</p>}</section>
}
export function Companion({invite}:{invite:string}){
 return <Together invite={invite} request={(path,init)=>fetch("/api/"+path,init)}/>
}
