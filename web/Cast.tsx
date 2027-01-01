import React,{useEffect,useRef,useState} from "react";

type Request=(path:string,init?:RequestInit)=>Promise<Response>;
const desktop=location.hostname==="tauri.localhost";
import {Cast as CastIcon, PanelsTopLeft, Monitor, Globe2, Tv, ChevronRight, KeyRound, Radio, Check, ArrowRight} from "lucide-react";
import "./cast.css";

function Screens(){
 return <svg className="castArt" viewBox="0 0 280 114" fill="none" aria-hidden="true">
  <defs><linearGradient id="castSky" x2=".85" y2="1"><stop stopColor="#293961"/><stop offset=".6" stopColor="#467e87"/><stop offset="1" stopColor="#79dec1"/></linearGradient></defs>
  <ellipse cx="145" cy="103" rx="128" ry="6" fill="#071415" opacity=".42"/>
  <path d="M202 84v14m-25 1h50" stroke="#74999a" strokeWidth="4" strokeLinecap="round"/>
  <rect x="129" y="6" width="146" height="84" rx="7" fill="#0b1b20" stroke="#a0cdc6" strokeWidth="2"/>
  <rect x="135" y="12" width="134" height="72" rx="3" fill="url(#castSky)"/>
  <circle cx="229" cy="39" r="15" fill="#ffe4ae"/>
  <path d="M135 62l32-29 41 28 21-11 40 23v11H135" fill="#215365"/>
  <path d="M135 68l24-14 44 17 45-31 21 13v31H135" fill="#113645"/>
  <path d="M135 75l35-9 51 12 48-19v25H135" fill="#0e2633"/>
  <rect x="14" y="45" width="85" height="54" rx="5" fill="#10252b" stroke="#8bb8b7" strokeWidth="2"/>
  <rect x="19" y="50" width="75" height="44" rx="2" fill="url(#castSky)"/>
  <path d="M50 62l15 10-15 10z" fill="#b9ffe6"/>
  <path d="M7 100h99" stroke="#9fc7c5" strokeWidth="5" strokeLinecap="round"/>
  <path d="M66 35q15-31 51-14m-4-8 6 9-10 3" stroke="#85f7cf" strokeWidth="2.5" strokeDasharray="4 5" strokeLinecap="round"/>
 </svg>
}
type Target={id:string,name:string};
export function TabSender({ticket}:{ticket:string}){
 const [grant,set]=useState<(Target&{key:string})|null>(null);
 const [message,show]=useState("Connecting to your TV…");
 useEffect(()=>{
   document.title="Hostia · Share a tab";
   fetch("/api/cast/claim",{method:"POST",headers:{Authorization:"Bearer "+ticket}})
    .then(r=>{if(!r.ok)throw Error();return r.json()}).then(set)
    .catch(()=>show("This link expired or was already used. Return to Hostia on the desktop and choose the TV again."));
 },[]);
 return <main style={{maxWidth:720,margin:"8vh auto",padding:24}}>
  <h1>Hostia Cast</h1>
  {grant?<Cast target={grant} request={(path,init)=>fetch("/api/"+path,{...init,headers:{...init?.headers,Authorization:"Cast "+grant.key}})}/>:<p role="status">{message}</p>}
 </main>
}
export function Cast({request,target,network,blocked}:{request:Request,target?:Target,network?:()=>void,blocked?:string}){
 const [mode,setMode]=useState("tab");
 const [failed,fail]=useState(false);
 const [engine,select]=useState("chrome");
 const [finished,endTab]=useState(false);
 const [launching,lock]=useState(false);
 async function launch(id:string){
   lock(true);show("Opening the tab picker…");
   try{
     const r=await request("cast/launch/"+id+"/"+engine,{method:"POST"});
     show(r.ok?"Continue in "+(engine==="chrome"?"Chrome":"Edge")+". Click Choose tab, select your tab and press Share. Change or stop sharing there.":r.status===404?"Browser unavailable. Select the other browser and try again.":"Reopen More → Cast on the TV and choose it again.")
   }catch(e){show(e instanceof Error&&e.message.includes("Browser unavailable")?"Browser unavailable. Select the other browser and try again.":"Reopen More → Cast on your TV and try again.")}
   finally{lock(false)}
 }
 const [code,change]=useState(""),[busy,running]=useState(false),[message,show]=useState("");
 const [audio,include]=useState(!!target);
 const [controls,allow]=useState(false);
 const [connection,status]=useState("waiting");
 const enabled=useRef(false);
 function toggleRemote(on:boolean){enabled.current=on;allow(on);status("waiting")}
 const stop=useRef<()=>void>(()=>{});
 useEffect(()=>{const end=()=>stop.current();window.addEventListener("pagehide",end);
  return ()=>{window.removeEventListener("pagehide",end);end()};},[]);
 const [devices,list]=useState<{name:string,id:string}[]>([]),[available,support]=useState(false);
 useEffect(()=>{
   if(target||blocked||busy)return;
   let gone=false,timer=0;
   async function poll(){
     try{
       const r=await request("cast/receivers",{signal:AbortSignal.timeout(4000)});
       if(!r.ok)throw Error();
       const data=await r.json();
       if(!gone){fail(false);list(data.devices);support(data.browser)}
     }catch{if(!gone){fail(true);list([])}}
     if(!gone)timer=window.setTimeout(poll,1800)
   }
   poll();return ()=>{gone=true;clearTimeout(timer)}
 },[blocked,busy]);
 async function browse(id:string){
   let ended=false,timer=0;
   const finish=(why:string)=>{
     if(ended)return;ended=true;clearTimeout(timer);
     void request("cast/send/"+id,{method:"POST",keepalive:true}).catch(()=>{});
     show(why);running(false);list([])
   };
   stop.current=()=>finish("Private browser closed.");
   running(true);show("Opening the TV browser on this PC…");
   async function pulse(){
     if(ended)return;
     try{
       if(!(await request("cast/pulse/"+id,{method:"POST",signal:AbortSignal.timeout(5000)})).ok)throw Error();
       if(!ended){show("TV browser active. Keep this panel open. Use Menu on the remote to enter a website.");timer=window.setTimeout(pulse,2500)}
     }catch{finish("TV browser ended. Check Edge or Chrome on this PC and reopen Cast on the TV.")}
   }
   try{
     if(!(await request("cast/browser/"+id,{method:"POST"})).ok)throw Error();
     if(ended){void request("cast/send/"+id,{method:"POST"}).catch(()=>{});return}
     timer=window.setTimeout(pulse,1200)
   }catch{finish("Could not start the TV browser. Reopen Cast and try again.")}
 }
 const preview=useRef<HTMLCanvasElement>(null);
 const replace=useRef<()=>void>(()=>{});
 const [rate,measure]=useState(0);
 const [sharing,shared]=useState(false),[picking,pick]=useState(false);
 function start(code:string,windowMode=false){
  const kind=windowMode?"window":"browser";
  const label=windowMode?"window":"tab";
  const path="cast/send/"+code;
  let done=false,sending=false,timer=0,attempting=false;
  let since=performance.now(),pictures=0;
  let active:Source|undefined,pending:Source|undefined;
  const finish=(reason:string)=>{
   if(done)return;
   done=true;measure(0);toggleRemote(false);clearTimeout(timer);pending?.close();active?.close();
   if(target&&sending)endTab(true);
   if(sending)void request(path,{method:"POST",keepalive:true}).catch(()=>{});
   running(false);shared(false);pick(false);show(reason);change("");list([]);
  };
  stop.current=()=>finish("Casting stopped.");
  running(true);
  async function send(){
   if(done||!active)return;
   const source=active;
   try{
    const {number,body}=await source.packet();
    if(done)return;
    if(source===active&&source.valid()){
     sending=true;
     const requested=enabled.current;
     const response=await request(path,{method:"POST",body,headers:requested?{"Content-Type":"application/x-hostia-controls"}:{},signal:AbortSignal.timeout(5000)});
     if(!response.ok)throw Error();
     if(requested&&enabled.current&&!done){
      const state=response.headers.get("x-hostia-remote");
      if(state==="expired"||state==="disconnected"){
       toggleRemote(false);status(state);
      }else status(state==="connected"||state==="pointer"?state:"waiting")
     }
     if(done){void request(path,{method:"POST"}).catch(()=>{});return}
     if(source===active){
      if(number!==source.sentNumber){pictures++;source.sentNumber=number}
      const now=performance.now();
      if(now-since>=1000){measure(Math.round(pictures*1000/(now-since)));pictures=0;since=now}
      const canvas=preview.current;
      if(canvas&&now-source.previewAt>=150){
       source.previewAt=now;
       const height=Math.round(320*source.canvas.height/source.canvas.width);
       if(canvas.height!==height)canvas.height=height;
       canvas.getContext("2d")?.drawImage(source.canvas,0,0,320,canvas.height)
      }
      if(!attempting&&(!source.confirmed||source.audible!==source.sound())){
       source.audible=source.sound();
       source.confirmed=true;
       show(windowMode?(source.sound()?"Sharing window and system audio. Other apps may be heard.":"Sharing window without sound. Switch tabs on the PC to change the picture."):source.sound()?"Sharing tab and audio.":"Sharing tab without sound.");
      }
     }
    }
    // One upload in flight. Skip stale pictures instead of queueing them.
    // When the tab is still, keep the audio and receiver lease moving.
    if(active!==source||source.ready(number)||source.audioReady()){void send();return}
    const wake=()=>{source.wake=undefined;clearTimeout(timer);void send()};
    source.wake=wake;
    timer=window.setTimeout(wake,90);
   }catch{finish("Cast disconnected. Reopen More → Cast on the TV and select it again.")}
  }
  async function choose(){
   if(done||attempting)return;
   attempting=true;pick(true);
   show(active?"Select another "+label+" and press Share. The current "+label+" is still live.":
     windowMode?"Select your Chrome or Edge window and press Share.":"Select a browser tab and press Share.");
   let error="Capture cancelled or unavailable.";
   try{
    const stream=await navigator.mediaDevices.getDisplayMedia({
     video:{displaySurface:kind,frameRate:{ideal:60,max:60}},audio,selfBrowserSurface:"exclude",monitorTypeSurfaces:"exclude"
    } as DisplayMediaStreamOptions);
    if(done){stream.getTracks().forEach(t=>t.stop());return}
    error=windowMode?"Select one window. Entire screens cannot be shared.":"Choose a browser tab. Windows and screens are disabled.";
    if(stream.getVideoTracks()[0]?.getSettings().displaySurface!==kind){
     stream.getTracks().forEach(t=>t.stop());throw Error()
    }
    show(active?"Waiting for the new "+label+". The current "+label+" is still live.":"Waiting for the first frame…");
    error="No picture received. Bring the selection to the front and try again.";
    const next=pending=new Source(stream,kind);
    await next.open(audio);
    if(done)return;
    const previous=active;
    active=next;pending=undefined;
    next.track.onended=stop.current;
    // A background tab may throttle the old still-frame timer. Transfer
    // the idle sender now. An in-flight request picks up active on return.
    if(previous){toggleRemote(false);previous.wake?.();previous.close()}
    shared(true);show("Sending the selected "+label+"…");
    if(!previous)void send();
   }catch{
    pending?.close();pending=undefined;
    if(!done){
     if(active){active.confirmed=true;show(error+" Still sharing the previous "+label+".")}
     else finish(error)
    }
   }finally{attempting=false;if(!done)pick(false)}
  }
  replace.current=choose;
  void choose();
 }
 const canCapture=location.protocol==="http:"&&!!navigator.mediaDevices?.getDisplayMedia;
 const canShare=canCapture&&!desktop;
 const sources=[
  ...desktop||canShare?[{key:"tab",title:"Browser tab",icon:PanelsTopLeft}]:[],
  ...desktop&&canCapture?[{key:"window",title:"Window",icon:Monitor}]:[],
  ...available?[{key:"private",title:"TV browser",icon:Globe2}]:[]
 ];
 const selected=sources.find(s=>s.key===mode)?.key??sources[0]?.key;
 const tab=selected==="tab",win=selected==="window";
 const panel=<div className="castBody">
  {busy?<div>
   {sharing&&<><canvas width="320" height="180" ref={preview} aria-label="Shared tab preview" style={{display:"block",maxWidth:"100%",maxHeight:220,objectFit:"contain",height:"auto",marginBottom:10}}/>
    <p>Check the preview before opening private content. Canceling a change keeps the previous source live.</p>
    <button disabled={picking} onClick={()=>replace.current()}>{desktop?"Change window":"Change tab"}</button>{" "}</>}
   <button onClick={()=>stop.current()}>Stop casting</button>
   {sharing&&<><p>{desktop?"Window":"Tab"} capture · PC sending · {rate} fps · up to 60 when moving</p><label><input type="checkbox" style={{width:"auto"}} checked={controls} onChange={e=>toggleRemote(e.target.checked)}/> Allow TV playback controls · pointer optional in extension</label>
    {controls?<p role="status" style={{color:"#fff"}}>{connection==="pointer"?"Page pointer connected · Arrows move, OK clicks, Menu opens options. Stop before opening private content.":connection==="connected"?"TV controls connected · OK pauses or resumes. Only the approved page accepts controls.":"Waiting for the extension. Open the video tab in Chrome or Edge, click the puzzle piece, then open Hostia Cast Remote and select Page pointer or Playback only within 90 seconds. Look for ON."}</p>:
     (connection==="expired"||connection==="disconnected")&&<p role="alert" style={{color:"#fff"}}>{connection==="expired"?"No extension connected within 90 seconds.":"The browser extension disconnected."} Check Allow TV playback controls again, then click Hostia Cast Remote on the video tab.</p>}</>}</div>:<>
   {finished?<p>Return to the desktop app to start a new cast.</p>:target?<><h2 style={{color:"white"}}>{target.name||"Your TV"}</h2>
    <p>Select a tab in this browser and press Share. Keep this page open while casting.</p>
    {canShare?<><label><input type="checkbox" style={{width:"auto"}} checked={audio} onChange={e=>include(e.target.checked)}/> Include tab audio</label>
    <button onClick={()=>start(target.id)}>Choose tab</button></>:<p>Open Cast in a supported version of Chrome or Edge.</p>}</>:<>
   <div className="castSplit">
    <div className="castSource">
     <h4>What do you want to share?</h4>
     <div className="sourceChoices">{sources.map(({key,title,icon:Icon})=>
      <button key={key} aria-pressed={selected===key} onClick={()=>{setMode(key);show("")}}>
       <Icon size={23}/>{title}{selected===key&&<Check size={14}/>}
      </button>)}</div>
     {tab?<>{desktop?<><p>Share just one tab with optional sound. Other tabs stay private.</p>
      <label className="browserChoice">Open in<select aria-label="Tab browser" value={engine} onChange={e=>select(e.target.value)}><option value="chrome">Google Chrome</option><option value="edge">Microsoft Edge</option></select></label></>:
      <><p>Pick one tab in this browser. Select Share in the picker to start.</p><label><input type="checkbox" checked={audio} onChange={e=>include(e.target.checked)}/> Include tab audio</label></>}</>:
      win?<><p>Everyone sees the entire window, including the address bar and any tab you switch to. Keep it unminimized.</p>
       <label><input type="checkbox" checked={audio} onChange={e=>include(e.target.checked)}/> Include system audio if available</label><p>Other apps and notifications may be heard.</p></>:
      selected?<p>Browse public HTTPS sites with the TV remote in a separate, silent session. Avoid entering sensitive information.</p>:<p>Open the local dashboard in Chrome or Edge to share a tab.</p>}
    </div>
    <div className="castDestination">
     {!blocked&&!failed&&devices.length&&selected?<><h4>Select your TV</h4>
      {devices.map(d=><div className="castDevice" key={d.id}><Tv size={22}/><b>{d.name}</b>
       <button className="castPrimary" disabled={launching} onClick={()=>tab?(desktop?launch(d.id):start(d.id)):win?start(d.id,true):browse(d.id)}>
        {tab?"Choose tab":win?"Share browser window":"Start TV browser"}<ArrowRight size={16}/>
       </button></div>)}
       <p>Check the TV name before sharing. Keep the Cast page open.</p></>:
      <><Screens/><h4>{blocked|| (failed?"Can’t reach Cast":"Waiting for a TV")}</h4>
      {blocked?<button className="castPrimary" onClick={network}>Sharing settings <ArrowRight size={16}/></button>:<p>{failed?"Check home sharing and the hub connection. Retrying automatically.":<>Open <b>More → Cast</b> on your paired TV.<br/>Keep both devices on the same home network.</>}</p>}</>}
    </div>
   </div>
   {tab&&!blocked&&<details className="castCode"><summary><KeyRound size={16}/> Older TV with an eight-digit code <ChevronRight size={15}/></summary>
    <div><input aria-label="TV Cast code" placeholder="8-digit TV code" inputMode="numeric" value={code} onChange={e=>change(e.target.value.replace(/\D/g,"").slice(0,8))}/>
    <button className="castPrimary" disabled={launching||code.length!==8} onClick={()=>desktop?launch(code):start(code)}>Choose tab</button></div></details>}
   </>}
  </>}
  {message&&<p className="castMessage" role="status">{message}</p>}
 </div>;
 return <div className="castPanel">
  {!target&&<div className="castHead"><CastIcon size={23}/><h3>Hostia Cast</h3>
   <span className={busy||(!blocked&&!failed&&devices.length)?"isReady":""}><Radio size={16}/>{busy?"Casting":blocked?"Unavailable":failed?"Reconnecting":devices.length?"TV ready":"Searching"}</span>
  </div>}{panel}</div>
}

// Read tab frames directly so switching focus to the captured tab cannot
// suspend a background video element and stall the entire sender.
class Source {
 readonly canvas=document.createElement("canvas");
 readonly track:MediaStreamTrack;
 confirmed=false;
 audible=false;
 number=0;
 sentNumber=0;
 previewAt=-Infinity;
 wake?:()=>void;
 private closed=false;
 private reader?:ReadableStreamDefaultReader<VideoFrame>;
 private video?:HTMLVideoElement;
 private context?:AudioContext;
 private processor?:ScriptProcessorNode;
 private chunks:ArrayBuffer[]=[];
 private encoded?:{number:number,blob:Blob};
 private encoding?:Promise<void>;
 private encodeFailed=false;
 private flushAudio?:()=>void;
 ready(sent:number){return !this.encoding&&this.number!==sent}
 private cancel?:()=>void;
 constructor(private stream:MediaStream,private kind:"window"|"browser"){this.track=stream.getVideoTracks()[0]}
 valid(){return !this.closed&&this.track.readyState==="live"&&!this.track.muted&&this.track.getSettings().displaySurface===this.kind}
 // Three 512-sample blocks are 64 ms at 24 kHz. Dispatch before the
 // five-block cap even if there is no new picture to wake the sender.
 audioReady(){return this.chunks.length>=3}
 sound(){return this.context?.state==="running"&&!!this.processor}
 async open(audio:boolean){
  const ctx=this.canvas.getContext("2d");
  if(!ctx||!("drawImage" in ctx))throw Error();
  const Processor=(window as Window & {MediaStreamTrackProcessor?:new(options:{track:MediaStreamTrack})=>{readable:ReadableStream<VideoFrame>}}).MediaStreamTrackProcessor;
  await new Promise<void>((resolve,reject)=>{
   const timeout=setTimeout(()=>reject(Error()),9000);
   this.cancel=()=>{clearTimeout(timeout);reject(Error())};
   this.track.onended=this.cancel;
   const draw=(image:CanvasImageSource,w:number,h:number)=>{
    if(!w||!h||!this.valid())return;
    const scale=Math.min(1,1280/w,720/h);
    const width=Math.max(1,Math.floor(w*scale)),height=Math.max(1,Math.floor(h*scale));
    if(this.canvas.width!==width)this.canvas.width=width;
    if(this.canvas.height!==height)this.canvas.height=height;
    ctx.drawImage(image,0,0,this.canvas.width,this.canvas.height);
    this.number++;if(!this.encoding)this.wake?.();
    clearTimeout(timeout);resolve();
   };
   if(Processor){
    const reader=this.reader=new Processor({track:this.track}).readable.getReader();
    const read=async()=>{
     while(!this.closed){
      const {value,done}=await reader.read();
      if(done)break;
      try{draw(value,value.displayWidth,value.displayHeight)}finally{value.close()}
     }
     if(!this.closed)throw Error()
    };
    void read().catch(()=>{if(!this.closed)this.track.onended?.call(this.track,new Event("ended"))});
   }else{
    const video=this.video=document.createElement("video");
    video.muted=true;video.playsInline=true;
    video.srcObject=new MediaStream([this.track]);
    const frame=()=>{
     if(this.closed)return;
     draw(video,video.videoWidth,video.videoHeight);
     video.requestVideoFrameCallback(frame)
    };
    video.requestVideoFrameCallback(frame);void video.play().catch(reject)
   }
  });
  if(!this.valid())throw Error();
  if(audio&&this.stream.getAudioTracks().length){
   try{
    const context=this.context=new AudioContext({sampleRate:24000});
    const source=context.createMediaStreamSource(this.stream);
    const processor=this.processor=context.createScriptProcessor(512,1,1);
    processor.onaudioprocess=e=>{
     if(!this.valid())return;
     const input=e.inputBuffer.getChannelData(0),pcm=new DataView(new ArrayBuffer(input.length*2));
     for(let i=0;i<input.length;i++)pcm.setInt16(i*2,Math.max(-1,Math.min(1,input[i]))*32767,true);
     if(this.chunks.length>=5)this.chunks.shift();
     this.chunks.push(pcm.buffer);
     if(this.audioReady()){this.flushAudio?.();this.wake?.()}
    };
    source.connect(processor);processor.connect(context.destination);
    void context.resume().catch(()=>{})
   }catch{this.closeAudio()}
  }
 }
 // At most one JPEG conversion and one upload at a time. A background
 // browser can postpone toBlob for a second. Send sound with the last
 // picture from this source while waiting, without inflating the FPS count.
 private async encode(){
  const jpeg=(quality:number)=>new Promise<Blob>((resolve,reject)=>this.canvas.toBlob(b=>b?resolve(b):reject(Error()),"image/jpeg",quality));
  const number=this.number;
  let blob=await jpeg(.63);
  if(blob.size>500000)blob=await jpeg(.4);
  this.encoded={number,blob}
 }
 async packet(){
  if(this.encodeFailed)throw Error();
  if(!this.encoding&&this.number!==this.encoded?.number){
   this.encoding=this.encode().catch(()=>{this.encodeFailed=true}).finally(()=>{this.encoding=undefined;this.wake?.()})
  }
  if(this.encoding){
   if(!this.encoded||!this.sound())await this.encoding;
   else if(!this.audioReady()){
    const audio=new Promise<void>(resolve=>{this.flushAudio=resolve});
    try{await Promise.race([this.encoding,audio])}finally{this.flushAudio=undefined}
   }
  }
  if(!this.encoded||this.encodeFailed)throw Error();
  const {number,blob}=this.encoded;
  if(!this.sound())return {number,body:blob};
  const pcm=this.chunks.splice(0);
  const header=new DataView(new ArrayBuffer(8));
  header.setUint32(0,0x48544131);header.setUint32(4,pcm.reduce((n,b)=>n+b.byteLength,0));
  return {number,body:new Blob([header,...pcm,blob])}
 }
 private closeAudio(){
  if(this.processor){this.processor.onaudioprocess=null;this.processor.disconnect();this.processor=undefined}
  if(this.context)void this.context.close().catch(()=>{});
  this.chunks.length=0
 }
 close(){
  if(this.closed)return;
  this.closed=true;this.wake=undefined;this.track.onended=null;this.cancel?.();this.closeAudio();
  void this.reader?.cancel().catch(()=>{});
  if(this.video)this.video.srcObject=null;
  this.stream.getTracks().forEach(t=>t.stop())
 }
}
