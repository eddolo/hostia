import React,{useEffect,useRef,useState} from "react";

type Request=(path:string,init?:RequestInit)=>Promise<Response>;
export function Cast({request}:{request:Request}){
 const [code,change]=useState(""),[busy,running]=useState(false),[message,show]=useState("");
 const [audio,include]=useState(false);
 const stop=useRef<()=>void>(()=>{});
 useEffect(()=>{const end=()=>stop.current();window.addEventListener("pagehide",end);
  return ()=>{window.removeEventListener("pagehide",end);end()};},[]);
 const [opened,expand]=useState(false),[devices,list]=useState<{name:string,id:string}[]>([]),[available,support]=useState(false);
 useEffect(()=>{
   if(!opened||busy)return;
   let gone=false,timer=0;
   async function poll(){
     try{
       const r=await request("cast/receivers",{signal:AbortSignal.timeout(4000)});
       if(!r.ok)throw Error();
       const data=await r.json();
       if(!gone){list(data.devices);support(data.browser)}
     }catch{if(!gone){list([]);support(false)}}
     if(!gone)timer=window.setTimeout(poll,1800)
   }
   poll();return ()=>{gone=true;clearTimeout(timer)}
 },[opened,busy]);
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
 async function start(code:string){
  const path="cast/send/"+code;
  let done=false,sent=false,stream:MediaStream|undefined,timer=0;
  let context:AudioContext|undefined,processor:ScriptProcessorNode|undefined;
  const chunks:ArrayBuffer[]=[];
  const video=document.createElement("video"),canvas=document.createElement("canvas");
  const finish=(reason:string)=>{
   if(done)return;
   done=true;clearTimeout(timer);
   if(processor){processor.onaudioprocess=null;processor.disconnect()}
   if(context)void context.close().catch(()=>{});
   chunks.length=0;
   stream?.getTracks().forEach(t=>t.stop());video.srcObject=null;
   if(sent)void request(path,{method:"POST",keepalive:true}).catch(()=>{});
   running(false);show(reason);change("");
  };
  stop.current=()=>finish("Casting stopped.");
  running(true);show("Choose one browser tab to share.");
  try{
   stream=await navigator.mediaDevices.getDisplayMedia({video:{frameRate:{max:8}},audio});
   if(done){stream.getTracks().forEach(t=>t.stop());return}
   const track=stream.getVideoTracks()[0];
   if(track.getSettings().displaySurface!=="browser"){finish("Choose a browser tab. Window and screen sharing are disabled.");return}
   track.onended=stop.current;
   if(audio&&stream.getAudioTracks().length){
     context=new AudioContext({sampleRate:24000});
     const source=context.createMediaStreamSource(stream);
     processor=context.createScriptProcessor(1024,1,1);
     processor.onaudioprocess=e=>{
       if(done||track.muted||track.readyState!=="live")return;
       const input=e.inputBuffer.getChannelData(0),pcm=new DataView(new ArrayBuffer(input.length*2));
       for(let i=0;i<input.length;i++)pcm.setInt16(i*2,Math.max(-1,Math.min(1,input[i]))*32767,true);
       if(chunks.length>=10)chunks.shift();
       chunks.push(pcm.buffer)
     };
     source.connect(processor);processor.connect(context.destination);
     await context.resume();if(done)return
   }
   video.muted=true;video.srcObject=stream;await video.play();
   const ctx=canvas.getContext("2d")!;
   async function draw(){
    if(done)return;
    try{
     if(track.readyState!=="live"||track.muted||track.getSettings().displaySurface!=="browser"){stop.current();return}
     const scale=Math.min(1,1280/video.videoWidth,720/video.videoHeight);
     canvas.width=Math.floor(video.videoWidth*scale);canvas.height=Math.floor(video.videoHeight*scale);
     ctx.drawImage(video,0,0,canvas.width,canvas.height);
     const blob=await new Promise<Blob|null>(resolve=>canvas.toBlob(resolve,"image/jpeg",0.73));
     if(done)return;
     if(!blob)throw Error();
     const pcm=chunks.splice(0);
     const header=new DataView(new ArrayBuffer(8));
     header.setUint32(0,0x48544131);header.setUint32(4,pcm.reduce((n,b)=>n+b.byteLength,0));
     const body=context?new Blob([header,...pcm,blob]):blob;
     if(!(await request(path,{method:"POST",body,signal:AbortSignal.timeout(5000)})).ok)throw Error();
     if(done){void request(path,{method:"POST"}).catch(()=>{});return}
     sent=true;show(context?"Sharing tab and audio. Keep this open.":audio?"Sharing silently. Share tab audio was unavailable or unchecked.":"Sharing one tab without sound. Stay in Cinema.");
     timer=window.setTimeout(draw,130);
    }catch{finish("Cast disconnected. Check Network sharing and start again with a new TV code.")}
   }
   await draw();
  }catch{finish("Capture unavailable or cancelled. Try Chrome or Edge on the hub PC.")}
 }
 const canShare=location.protocol==="http:"&&!!navigator.mediaDevices?.getDisplayMedia;
 return <details className="firstSteps" onToggle={e=>{expand(e.currentTarget.open);if(!e.currentTarget.open)stop.current()}}>
  <summary>Hostia Cast · TV browser and tab sharing</summary>
  {busy?<button onClick={()=>stop.current()}>Stop casting</button>:<>
   <p>On your paired TV, open More → Cast. Select only the TV in front of you. Keep this panel open.</p>
   {canShare?<label><input type="checkbox" style={{width:"auto"}} checked={audio} onChange={e=>include(e.target.checked)}/> Include tab audio</label>:
    <p>For mirroring, open http://127.0.0.1:47831 in Chrome or Edge on the hub PC and sign in as owner.</p>}
   {!devices.length&&<p>Waiting for a paired TV on your home network…</p>}
   {devices.map(d=><div key={d.id} className="cineBar">
     <strong>{d.name}</strong>
     {available&&<button onClick={()=>browse(d.id)}>Start TV browser</button>}
     {canShare&&<button onClick={()=>start(d.id)}>Choose tab</button>}
   </div>)}
   {available&&<p>TV browser gives the remote control of a temporary, silent Edge or Chrome session. Public HTTPS sites only. Avoid sensitive information. Choose tab mirrors a personal tab without remote control. Select Share in the browser prompt.</p>}
   {canShare&&<details><summary>Older TV with an eight-digit code</summary>
    <input aria-label="TV Cast code" placeholder="8-digit TV code" inputMode="numeric" value={code} onChange={e=>change(e.target.value.replace(/\D/g,"").slice(0,8))}/>
    <button disabled={code.length!==8} onClick={()=>start(code)}>Choose tab</button></details>}
  </>}
  <p role="status">{message}</p>
 </details>
}
