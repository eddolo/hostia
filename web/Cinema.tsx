import {HostiaMark} from "./HostiaMark";
import {Music, song} from "./Music";
import {Together} from "./Together";
import {Cast} from "./Cast";
import React,{useEffect,useState,useRef} from "react";
import {Clapperboard,FolderOpen,ChevronsRight,Image as Picture,Ellipsis,Folder,X,Play,RefreshCw,ArrowLeft,Search,SkipForward,Square} from "lucide-react";
import {fmt,type Props} from "./Drive";
import "./cinema.css";
import {Bookmark,BookmarkCheck} from "lucide-react";
import {Subtitles,episode,companions,type Episode,type Sidecar} from "./Episodes";
import {Theater,Fullscreen,Shelf,Horizon} from "./Theater";
import {Cover} from "./Cover";

type Item={tags?:{artist:string,album:string,genre:string},compatible?:boolean,description?:string,cover?:boolean,id:number,name:string,size:number,author:string};
type Disk={settings?:{phone:boolean,compatible:boolean,native:boolean,path:string|null,people:string[],revision:number}|null,configured:boolean,online:boolean,scanning:boolean,partial:boolean,guest:string|null,items:(Item&{folder:string})[]};
export type Movie=Item & {ep?:Episode,subs:Sidecar[],manage:boolean,key:string,title:string,folder:string,source:"drive"|"files"|"disk",location:string};
type Position={seconds:number,length:number};
export type History=Map<string,Position>;
type Options={network:()=>void,blocked?:string,startMusic:boolean,rememberPage:(page:string)=>void,exit:()=>void,queue:React.MutableRefObject<Promise<void>>,request:Props["request"],url:string,history:History,drive:()=>void,viewer:boolean,owner:boolean};
const supported=(f:Item)=>f.size>0&&/\.(mp4|m4v|mov|webm|ogv|mkv|avi|mpg|mpeg|ts|m2ts|flv|wmv|3gp)$/i.test(f.name);
const clock=(v:number)=>Math.floor(v/60)+":"+String(Math.floor(v%60)).padStart(2,"0");
function movie(f:Item,folder:string,location:string,manage:boolean,files:Item[]):Movie{
 const source=location.startsWith("disk:")?"disk":location==="files"?"files":"drive";
 return {...f,ep:episode(f.name,folder.split(" · ")[0]),subs:companions(f.name,files,f.id),manage,source,key:source+f.id,folder,location,title:f.name.replace(/\.[^.]+$/,"").replace(/[_.]+/g," ").trim()||f.name}
}

const coverPath=(f:Movie)=>"cinema/cover/"+f.source+"/"+f.id;
type Conversion={state:"waiting"|"preparing"|"stopping"|"stopped"|"uncertain",percent?:number,stop?:()=>void};
function Preparation({job,title}:{job:Conversion,title:string}){
 const active=job.state==="preparing"||job.state==="waiting";
 const message={
   waiting:"Waiting for another conversion to finish",preparing:"Preparing compatible playback",
   stopping:"Stopping conversion…",stopped:"Conversion stopped. The original file is unchanged.",
   uncertain:"Couldn’t confirm the stop. The video may have finished converting. Check the hub before trying again."
 }[job.state];
 return <section className="converting" aria-label="Compatible playback">
   <h3>{title}</h3>
   <p role={job.state==="uncertain"?"alert":"status"}>{message}{job.percent!=null&&" · "+job.percent+"%"}</p>
   {active&&<progress aria-label="Video preparation" value={job.percent} max={100}/>}
   {active&&<p>{job.state==="waiting"?"Back to details stops waiting for this video.":"Back to details leaves the hub working on this video."}</p>}
   {job.stop&&<div className="conversionActions"><button type="button" onClick={job.stop}><Square size={15}/>Stop conversion</button>
     <span>Stops preparation for everyone waiting for this video. Your original stays unchanged.</span></div>}
 </section>
}
function Screening({auto,describe,queue,report,item,save,request,url,history,close,next}:Pick<Options,"request"|"url"|"history"|"queue">&{auto:boolean,describe:(v:string)=>void,report:(v:string)=>void,save:(b?:Blob)=>void,item:Movie,close:()=>void,next?:()=>void}){
 const ref=useRef<HTMLVideoElement>(null);
 const [party,inParty]=useState(false);
 const [speed,pace]=useState(1);
 const [editing,edit]=useState(false),[draft,write]=useState(item.description||""),[pending,wait]=useState(false);
 const [count,down]=useState<number>(),cancel=useRef<HTMLButtonElement>(null);
 useEffect(()=>{
   if(count===undefined)return;
   if(!auto||!next){down(undefined);return}
   if(count===5)cancel.current?.focus();
   if(count===0){next();return}
   const timer=window.setTimeout(()=>down(count-1),1000);
   return ()=>window.clearTimeout(timer)
 },[count,auto]);
 async function commit(){
   wait(true);
   try{
     await request("cinema/description/"+item.source+"/"+item.id,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({description:draft})});
     describe(draft.trim());edit(false);report("")
   }catch{report("Description could not be saved. Check your permission and connection.")}
   finally{wait(false)}
 }
 const keyRef=useRef(""),last=useRef(-1),tick=useRef(0);
 function checkpoint(video:HTMLVideoElement){
   const key=keyRef.current,length=video.duration;
   if(!key||!Number.isFinite(length)||length<=0||video.seeking||video.readyState<1)return;
   const seconds=history.get(item.key)?.seconds??0;
   if(seconds===last.current||(!seconds&&last.current<0&&!start))return;
   last.current=seconds;tick.current=Date.now();
   queue.current=queue.current.then(async()=>{
     await request("cinema/progress",{method:"POST",keepalive:true,headers:{"Content-Type":"application/json"},body:JSON.stringify({key,seconds,length})});
     report("")
   }).catch(()=>{last.current=-1;report("Could not sync playback. Check your connection and pause again.")})
 }
 const [error,fail]=useState(""),[ready,set]=useState(false);
 const [conversion,progress]=useState<Conversion|null>(null);
 useEffect(()=>{if(ref.current)ref.current.playbackRate=party?1:speed},[speed,party,ready]);
 const [compat,fallback]=useState(!!item.compatible&&item.source==="disk"&&/\.(avi|flv|wmv|mpg|mpeg)$/i.test(item.name));
 const [start]=useState(history.get(item.key)?.seconds||0);
 useEffect(()=>{
   const video=ref.current!;
   let disposed=false,key="",stopping=false,token="",timer:number|undefined;
   const release=()=>{const old=key;key="";if(old)queue.current=queue.current.then(async()=>{await request("cinema/stop/"+old,{method:"POST"})}).catch(()=>{})};
   const flush=()=>{remember(video);checkpoint(video)};
   window.addEventListener("pagehide",flush);
   const movie={id:item.id,source:item.source};
   const post=(body:object)=>({method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(body)});
   async function stop(cancelToken:string){
     if(disposed||stopping||key||!cancelToken||token!==cancelToken)return;
     stopping=true;window.clearTimeout(timer);
     progress({state:"stopping"});
     try{
       const response=await request("cinema/compatible/cancel",post({...movie,cancelToken}));
       if(!disposed)progress({state:response.status===204?"stopped":"uncertain"});
     }catch{if(!disposed)progress({state:"uncertain"})}
   }
   async function prepare(first:boolean){
     if(compat){
       // Only a deliberate Play may restart a stopped job. Polls must never start it again.
       const result=await (await request("cinema/compatible",post(first?{...movie,start:true}:movie))).json();
       if(!result.key){
         if(disposed||stopping)return;
         const {cancelToken,waiting,percent}=result;
         token=!waiting&&typeof cancelToken==="string"&&/^[0-9a-f]{64}$/.test(cancelToken)?cancelToken:"";
         progress({state:waiting?"waiting":"preparing",percent:!waiting&&Number.isFinite(percent)?percent:undefined,
            stop:token?()=>stop(cancelToken):undefined});
         timer=window.setTimeout(()=>prepare(false).catch(failed),2500);
         return
       }
       key=result.key
     }else key=await (await request("cinema",post(movie))).json();
     // Let an outstanding response finish so a lost race cannot leak a playback key.
     if(disposed||stopping){release();return}
     progress(null);fail("");keyRef.current=key;
     video.src=url+"/api/cinema/"+key;
     video.focus({preventScroll:true});
     video.scrollIntoView({block:"nearest"});
     video.play().catch(()=>{}); // Browsers can require a second tap on Play.
   }
   function failed(e:unknown){
     if(disposed||stopping)return;
     token="";progress(null);
     fail(compat&&e instanceof Error?e.message:"Could not open this video. Check your connection and refresh Cinema.")
   }
   if(compat){fail("");progress({state:"preparing"})}
   prepare(true).catch(failed);
   return ()=>{disposed=true;window.clearTimeout(timer);window.removeEventListener("pagehide",flush);flush();keyRef.current="";video.pause();video.removeAttribute("src");video.load();release()}
 },[item.key,compat]);
 function remember(v:HTMLVideoElement){
   if(!keyRef.current||!Number.isFinite(v.duration)||!v.duration||v.seeking||v.readyState<1)return;
   history.delete(item.key);
   if(!v.ended&&v.currentTime>1&&v.currentTime<v.duration-1)
     history.set(item.key,{seconds:v.currentTime,length:v.duration})
 }
 return <div className="screening">
   <div className="cineBar"><button onClick={close}><ArrowLeft size={16}/>{conversion?"Back to details":"Details"}</button>
   {!party&&!conversion&&<div className="cineBar transport">
    <button disabled={!ready} onClick={()=>{const v=ref.current!;v.currentTime=Math.max(0,v.currentTime-10)}}>−10 s</button>
    <button disabled={!ready} onClick={()=>{const v=ref.current!;v.currentTime=Math.min(v.duration,v.currentTime+10)}}>+10 s</button>
    <select aria-label="Playback speed" value={speed} onChange={e=>pace(Number(e.target.value))}>
     {[.5,.75,1,1.25,1.5,1.75,2].map(n=><option key={n} value={n}>{n}×</option>)}
    </select>
   </div>}
   {next&&<button onClick={next}>{item.ep?"Next episode":"Next video"}<SkipForward size={16}/></button>}</div>
   {count!==undefined&&<div className="upNext"><span role="status">Next episode in {count} seconds</span><button ref={cancel} onClick={()=>down(undefined)}>Cancel autoplay</button></div>}
   {conversion&&<Preparation job={conversion} title={item.title}/>}
   <video hidden={!!conversion} onKeyDownCapture={e=>{if(!party&&ready&&["ArrowLeft","ArrowRight"].includes(e.key)){e.preventDefault();e.stopPropagation();const v=e.currentTarget;v.currentTime=Math.max(0,Math.min(v.duration,v.currentTime+(e.key==="ArrowLeft"?-10:10)))}}} onPlay={()=>down(undefined)} crossOrigin="anonymous" ref={ref} aria-label={item.title} controls playsInline preload="metadata"
    onLoadedMetadata={e=>{const v=e.currentTarget;if(start&&start<v.duration)v.currentTime=start;set(true);if(compat)v.focus({preventScroll:true})}}
    onPause={e=>{remember(e.currentTarget);checkpoint(e.currentTarget)}}
    onSeeked={e=>{remember(e.currentTarget);checkpoint(e.currentTarget)}}
    onTimeUpdate={e=>{remember(e.currentTarget);if(Date.now()-tick.current>=10000)checkpoint(e.currentTarget)}}
    onEnded={e=>{history.delete(item.key);checkpoint(e.currentTarget);if(!party&&auto&&item.ep&&next&&!editing)down(5)}}
    onError={e=>{if(!compat&&item.source==="disk"&&[3,4].includes(e.currentTarget.error?.code||0)){set(false);fallback(true)}else fail("Playback interrupted. Check access and connection or try another format.")}}/>
   {!conversion&&<>{ready&&<Together video={ref} request={request} onRoom={inParty}/>}
   <Subtitles request={request} video={ref} files={item.subs} videoId={item.id} source={item.source}/>
   <h3>{item.title}</h3><p>{item.folder} · {fmt(item.size)}</p>
   {item.description&&!editing&&<p className="synopsis">{item.description}</p>}
   {item.manage&&!editing&&<button onClick={()=>{down(undefined);write(item.description||"");edit(true)}}>{item.description?"Edit description":"Add description"}</button>}
   {editing&&<div className="editNote"><label>Description · visible to everyone with access<textarea maxLength={500} value={draft} onChange={e=>write(e.target.value)}/></label>
    <div className="cineBar"><button disabled={pending} onClick={commit}>Save description</button><button disabled={pending} onClick={()=>edit(false)}>Cancel</button></div></div>}
   {item.manage&&<Cover video={ref} existing={!!item.cover} path={coverPath(item)} title={item.title} request={request} onSave={save}/>}
   {error?<p role="alert">{error}</p>:!ready?<p role="status">Opening video…</p>:start>0&&<button onClick={()=>{ref.current!.currentTime=0;history.delete(item.key)}}>Start over</button>}
   </>}
 </div>
}

function Preview({src}:{src:Blob}){
 const [url,set]=useState("");
 useEffect(()=>{const u=URL.createObjectURL(src);set(u);return ()=>URL.revokeObjectURL(u)},[src]);
 return url?<img src={url} alt=""/>:null
}

async function frame(file:Movie,request:Props["request"],signal:AbortSignal,duration:(seconds:number)=>void){
 const response=await request("cinema/preview",{method:"POST",signal,headers:{"Content-Type":"application/json"},body:JSON.stringify({source:file.source,id:file.id})});
 const url=URL.createObjectURL(await response.blob());
 const v=document.createElement("video");
 v.muted=true;v.playsInline=true;v.preload="auto";
 try{
   await new Promise<void>((ok,no)=>{
     const stop=()=>no(Error("Frame unavailable"));
     const timer=setTimeout(stop,4000);
     const finish=(done:()=>void)=>{clearTimeout(timer);signal.removeEventListener("abort",stop);done()};
     v.onloadeddata=()=>finish(ok);v.onerror=()=>finish(stop);
     if(signal.aborted){finish(stop);return}
     signal.addEventListener("abort",stop,{once:true});
     v.src=url;
   });
   if(!v.videoWidth||!v.videoHeight||signal.aborted)return;
   if(Number.isFinite(v.duration)&&v.duration>0)duration(v.duration);
   const c=document.createElement("canvas");c.width=768;c.height=432;
   const scale=Math.max(c.width/v.videoWidth,c.height/v.videoHeight);
   const w=v.videoWidth*scale,h=v.videoHeight*scale;
   c.getContext("2d")!.drawImage(v,(c.width-w)/2,(c.height-h)/2,w,h);
   return await new Promise<Blob|null>(ok=>c.toBlob(ok,"image/jpeg",.85))
 }finally{v.removeAttribute("src");v.load();URL.revokeObjectURL(url)}
}

function Tile({item,position,play,poster}:{poster?:Blob,item:Movie,position?:Position,play:()=>void}){
 const hue=Array.from(item.name).reduce((n,c)=>(n*31+c.charCodeAt(0))%360,173);
 return <button data-return={item.key} className="cineTile" onClick={play} aria-label={"Details for "+item.name}>
   <span className="cineArt" style={{"--tone":hue} as React.CSSProperties}>
     <span className="cineSun"/><span className="cineRidge"/><span className="cineRidge near"/>
     {poster&&<Preview src={poster}/>}{!poster&&<strong>{item.title}</strong>}<Play size={17} fill="currentColor"/><small>{position?clock(position.seconds):item.name.split(".").pop()?.toUpperCase()}</small>
     {position&&<progress aria-label="Watched" max={position.length} value={position.seconds}/>}
   </span>
   <b>{item.title}</b><span>{item.folder} · {fmt(item.size)}</span>
 </button>
}

function TitleSheet({title,close,children}:{title:string,close:()=>void,children:React.ReactNode}){
 const ref=useRef<HTMLDialogElement>(null);
 React.useLayoutEffect(()=>{
   const d=ref.current!;
   d.showModal();
   return ()=>d.close()
 },[]);
 React.useLayoutEffect(()=>{ref.current!.scrollTop=0},[title]);
 return <dialog className="titleSheet" ref={ref} aria-label={title} onCancel={e=>{e.stopPropagation();e.preventDefault();close()}}
   onClick={e=>{if(e.target===ref.current)close()}}>
   <div><button className="closeSheet" aria-label="Close details" onClick={close}><ArrowLeft size={18}/> Back</button>{children}</div>
 </dialog>
}

function QuickCard({item,poster,progress,play,details,saved,save}:{item:Movie,poster?:Blob,progress?:Position,play:()=>void,details:()=>void,saved:boolean,save:()=>void}){
 const ref=useRef<HTMLDivElement>(null);
 const [pos,place]=useState<{left:number,top:number,width:number}>();
 useEffect(()=>{
   if(!pos)return;
   const hide=()=>place(undefined);
   window.addEventListener("scroll",hide,true);window.addEventListener("resize",hide);
   return ()=>{window.removeEventListener("scroll",hide,true);window.removeEventListener("resize",hide)}
 },[pos]);
 const timer=useRef<number>(0);
 useEffect(()=>()=>clearTimeout(timer.current),[]);
 useEffect(()=>{
   const parent=ref.current!.parentElement!;
   function enter(e:PointerEvent){
   if(e.pointerType!=="mouse"||window.innerWidth<760||window.innerHeight<460)return;
   timer.current=window.setTimeout(()=>{
     if(!parent.matches(":hover"))return;
     const rect=parent.getBoundingClientRect(),width=Math.min(410,Math.max(310,rect.width*1.24));
     place({width,left:Math.min(innerWidth-width-23,Math.max(12,rect.left+(rect.width-width)/2)),top:Math.min(innerHeight-width*.5625-137,Math.max(12,rect.top-24))})
   },420)
   }
   function leave(){clearTimeout(timer.current);place(undefined)}
   parent.addEventListener("pointerenter",enter);parent.addEventListener("pointerleave",leave);
   return ()=>{parent.removeEventListener("pointerenter",enter);parent.removeEventListener("pointerleave",leave)}
 },[]);
 return <div className="quickAnchor" ref={ref}>
  {pos&&<div className="quickCard" style={pos}>
    <button tabIndex={-1} className="quickImage" onClick={details}>{poster?<Preview src={poster}/>:<Horizon/>}</button>
    <div className="cineBar">
     <button tabIndex={-1} className="quickPlay" onClick={play}><Play size={15} fill="currentColor"/>{progress?"Resume":"Play"}</button>
     <button tabIndex={-1} onClick={save} aria-label={saved?"Remove from watchlist":"Add to watchlist"}>{saved?<BookmarkCheck size={17}/>:<Bookmark size={17}/>}</button>
     <button tabIndex={-1} onClick={details}>Details</button>
    </div>
    <strong>{item.title}</strong><small>{item.folder} · {progress?clock(progress.length-progress.seconds)+" left":fmt(item.size)}</small>
  </div>}
 </div>
}

export function Cinema({network,blocked,startMusic,rememberPage,exit,queue,request,url,history,owner}:Options){
 const [syncError,report]=useState(""),[clearing,lock]=useState(false);
 async function clear(){
   lock(true);
   try{
     await queue.current;
     await request("cinema/clear",{method:"POST"});
     history.clear();set([...items]);report("")
   }catch{report("Could not clear progress. Check the connection and try again.")}
   finally{lock(false)}
 }
 const [watchlist,mark]=useState<string[]>([]),[changing,pending]=useState("");
 const [auto,setAuto]=useState(false),[setting,setBusy]=useState(false);
 async function changeAuto(){
   setBusy(true);
   try{
     await request("cinema/autoplay",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(!auto)});
     setAuto(!auto);report("")
   }catch{report("Autoplay setting could not be saved. Refresh Cinema.")}
   finally{setBusy(false)}
 }
 const [disk,setDisk]=useState<Disk>(),[scanning,scan]=useState(false);
 const alive=useRef(true);
 useEffect(()=>{alive.current=true;return ()=>{alive.current=false}},[]);
 async function readDisk(){
   let d:Disk=await (await request("cinema/media?refresh=true")).json();
   for(let tries=0;tries<4&&d.scanning&&alive.current;tries++){
     await new Promise(resolve=>setTimeout(resolve,750));
     d=await (await request("cinema/media")).json()
   }
   setDisk(d);return d
 }
 const [path,setPath]=useState(""),[sharing,share]=useState(""),[saving,saveFolder]=useState(""),[message,notice]=useState("");
 const [disconnect,confirmDisconnect]=useState(false);
 const settings=disk?.settings;

 async function compatible(){
   saveFolder("compatible");
   try{
     await request("cinema/compatibility",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({enabled:!settings?.compatible})});
     await refresh();notice(settings?.compatible?"Compatible playback disabled. Cache cleared.":"Compatible playback enabled.")
   }catch{notice("Check access and available storage on this hub.")}
   finally{saveFolder("")}
 }
 async function configure(action:"link"|"share"|"disconnect",guest=""){
   if(!settings||saving)return;
   saveFolder(action);notice("");
   try{
     await request("cinema/folder",{method:"POST",headers:{"Content-Type":"application/json"},
       body:JSON.stringify({action,revision:settings.revision,guest:guest||null,path:action==="link"&&!settings.native?path:undefined})});
     const next:Disk=await (await request("cinema/media")).json();
     if(next.settings?.revision===settings.revision){notice("No changes made.");return}
     setPath("");share("");confirmDisconnect(false);search("");browse(next.configured?"On disk":"Home");
     await refresh();
     notice(action==="disconnect"?"Disconnected. Your files are still on disk.":action==="link"?"Folder linked privately.":guest?"Shared with "+guest+".":"Sharing stopped.")
   }catch{notice(action==="link"?"Could not link this folder. Choose a readable local folder outside hub storage. Refresh Cinema before retrying.":"Could not save. Refresh Cinema and check the account and storage permissions.")}
   finally{saveFolder("")}
 }
 async function rescan(){
   scan(true);
   try{await request("cinema/media",{method:"POST"});await refresh()}
   catch{report("Could not scan this folder. Check the disk and refresh Cinema.")}
   finally{scan(false)}
 }
 const [view,browse]=useState("Home"),[series,selectSeries]=useState(""),[season,selectSeason]=useState("");
 const [music,setMusic]=useState(startMusic),[songs,tracks]=useState<Movie[]>([]);
 function tab(value:boolean){setMusic(value);rememberPage(value?"Music":"Cinema")}
 async function bookmark(item:Movie){
   if(changing)return;
   const saved=!watchlist.includes(item.key);
   pending(item.key);
   try{
     await request("cinema/watchlist",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({source:item.source,id:item.id,saved})});
     mark(old=>saved?[item.key,...old]:old.filter(k=>k!==item.key));report("")
   }catch{report("Could not update the watchlist. Refresh Cinema and check access.")}
   finally{pending("")}
 }
 const [panel,panelTo]=useState(""),[detail,inspect]=useState(""),[hover,highlight]=useState("");
 const durations=useRef(new Map<string,number>());
 const [previews,toggle]=useState(()=>{try{return localStorage.getItem("cinema.stills")!=="off"}catch{return true}}),[frames,paint]=useState<Map<string,Blob>>(new Map());
 const [items,set]=useState<Movie[]>([]),[active,open]=useState<Movie>(),[filter,choose]=useState("");
 const [query,search]=useState(""),[busy,wait]=useState(true),[error,fail]=useState(false),[limit,show]=useState(24);
 async function refresh(){
   wait(true);fail(false);paint(new Map());
   try{
     await queue.current;
     const progress:(Position&{key:string})[]=await (await request("cinema/progress")).json();
     setAuto(await (await request("cinema/autoplay")).json());
     mark(await (await request("cinema/watchlist")).json());
     selectSeries("");selectSeason("");
     history.clear();
     for(const p of progress)history.set(p.key,p);
     report("");
     const audio:Movie[]=[];
     const media=await readDisk();
     const groups=new Map<string,Item[]>();
     for(const item of media.items){
       const group=groups.get(item.folder)??[];
       group.push({...item,author:"Linked folder"});groups.set(item.folder,group)
     }
     const linked=Array.from(groups).flatMap(([name,group])=>{
       audio.push(...group.filter(song).map(f=>movie(f,name,"disk:"+name,owner,[])));
       const subs=group.filter(f=>!supported(f)&&!song(f));
       return group.filter(supported).map(f=>movie(f,name||"Linked folder","disk:"+name,owner,subs))
     });
     const list=linked;
     tracks(audio.sort((a,b)=>a.title.localeCompare(b.title,undefined,{numeric:true})));set(list);choose("");show(24);
     for(const k of history.keys())if(!list.some(f=>f.key===k))history.delete(k)
   }catch{tracks([]);set([]);fail(true)}finally{wait(false)}
 }
 useEffect(()=>{refresh()},[]);
 const linkedCount=items.filter(f=>f.source==="disk").length;
 const folders=new Map(items.map(f=>[f.location,f.source==="disk"?"On disk · "+f.folder:f.folder]));
 const shows=Array.from(new Set(items.flatMap(f=>f.ep?[f.ep.series]:[]))).sort((a,b)=>a.localeCompare(b));
 const seasons=Array.from(new Set(items.flatMap(f=>f.ep&&f.ep.series===series?[f.ep.season]:[]))).sort((a,b)=>a-b);
 const ordered=items.filter(f=>f.ep).sort((a,b)=>a.ep!.series.localeCompare(b.ep!.series)||a.ep!.season-b.ep!.season||a.ep!.number-b.ep!.number);
 const byKey=new Map(items.map(f=>[f.key,f]));
 const scope=view==="Series"?ordered.filter(f=>(!series||series===f.ep!.series)&&(!season||Number(season)===f.ep!.season)):
   view==="Watchlist"?watchlist.flatMap(k=>byKey.get(k)??[]):view==="On disk"?items.filter(f=>f.source==="disk"):items;
 const list=scope.filter(f=>(!filter||f.location===filter)&&[f.title,f.name,f.folder,f.author,f.description].join(" ").toLowerCase().includes(query.trim().toLowerCase()));
 const watching=Array.from(history.keys()).reverse().map(k=>list.find(i=>i.key===k)).filter((f):f is Movie=>!!f);
 const saved=watchlist.flatMap(k=>byKey.get(k)??[]);
 const selected=byKey.get(detail);
 const feature=byKey.get(hover)||watching[0]||items[0];
 const home=view==="Home"&&!query&&!filter&&!panel;
 const episodes=selected?.ep?ordered.filter(f=>f.ep!.series===selected.ep!.series):[];
 const seasonPeers=episodes.filter(f=>f.key!==selected?.key&&f.ep!.season===selected?.ep?.season);
 const related=selected?items.filter(f=>f.key!==selected.key&&f.location===selected.location&&(!selected.ep||f.ep?.series!==selected.ep.series)):[];
 function top(){document.querySelector("dialog.theater")?.scrollTo(0,0)}
 function go(t:string,p=""){
   inspect("");highlight("");panelTo(p);browse(t);choose("");search("");show(24);tab(false);top()
 }
 function details(f:Movie){inspect(f.key)}
 function play(f:Movie){inspect(f.key);open(f)}

 function describe(description:string){
   if(!active)return;
   const updated={...active,description};
   open(updated);set(prev=>prev.map(f=>f.key===updated.key?updated:f))
 }
 const queueItems=active?.ep?ordered.filter(f=>f.ep!.series===active.ep!.series&&(!filter||f.location===filter)):list;
 const index=active?queueItems.findIndex(f=>f.key===active.key):-1;
 function save(b?:Blob){
   if(!active)return;
   const updated={...active,cover:!!b};
   open(updated);set(prev=>prev.map(f=>f.key===updated.key?updated:f));
   paint(prev=>{const copy=new Map(prev);if(b)copy.set(updated.key,b);else copy.delete(updated.key);return copy})
 }
 useEffect(()=>{
   if(active||busy)return;
   const controller=new AbortController();
   const {signal}=controller;
   const timer=setTimeout(async()=>{
     const visible=selected?[selected,...seasonPeers.slice(0,12),...related.slice(0,12)]:home?Array.from(new Set([feature,...watching.slice(0,12),...saved.slice(0,12),...items.slice(0,limit),...ordered.slice(0,12)])):list.slice(0,limit);
     for(const [i,f] of visible.entries()){
       if(!f)continue;
       if(signal.aborted)return;
       if(frames.has(f.key))continue;
       if(!f.cover&&(!previews||i>=24))continue;
       const result=f.cover?await request(coverPath(f),{signal}).then(r=>r.blob()).catch(()=>null):await frame(f,request,signal,n=>durations.current.set(f.key,n)).catch(()=>null);
       if(result&&!signal.aborted)paint(prev=>new Map(prev).set(f.key,result))
     }
   },250);
   return ()=>{clearTimeout(timer);controller.abort()}
 },[previews,active,busy,detail,panel,query,filter,items,limit,view,series,season,watchlist]);
 const cards=(movies:Movie[])=>movies.map(item=><div className="cineCard" key={item.key} onPointerEnter={e=>{if(home&&!selected&&e.pointerType==="mouse")highlight(item.key)}} onFocus={()=>{if(home&&!selected)highlight(item.key)}}><Tile poster={item.cover||previews?frames.get(item.key):undefined} key={item.key} item={item} position={history.get(item.key)} play={()=>details(item)}/>
   <button className="bookmark" disabled={!!changing} aria-pressed={watchlist.includes(item.key)} aria-label={(watchlist.includes(item.key)?"Remove from watchlist ":"Add to watchlist ")+item.name} onClick={()=>bookmark(item)}>
    {watchlist.includes(item.key)?<BookmarkCheck size={17}/>:<Bookmark size={17}/>}
   </button>
   {!selected&&<QuickCard item={item} progress={history.get(item.key)} poster={item.cover||previews?frames.get(item.key):undefined}
     play={()=>play(item)} details={()=>details(item)} saved={watchlist.includes(item.key)} save={()=>bookmark(item)}/>}
   </div>);
 function back(){
   if(music){tab(false);return}
   if(active){inspect(active.key);open(undefined);return}
   if(selected){inspect("");return}
   if(panel||view!=="Home"||query||filter){go("Home");return}
   exit()
 }
 function hero(f:Movie,isDetail:boolean){
   const progress=history.get(f.key);
   const length=progress?.length||durations.current.get(f.key);
   const poster=(f.cover||previews)&&frames.get(f.key);
   const row=!isDetail?[]:f.ep?episodes:items.filter(i=>i.location===f.location);
   const pos=row.findIndex(i=>i.key===f.key);
   const unit=Math.min(4,Math.max(0,Math.floor(Math.log10(Math.max(1,f.size))/3)));
   const size=new Intl.NumberFormat("en",{maximumSignificantDigits:3}).format(f.size/1000**unit)+" "+["B","kB","MB","GB","TB"][unit];
   return <div className="feature">
    {poster&&<Preview src={poster}/>}
    <div className="featureCopy">
     <small>{f.folder}</small>
     <h2 title={f.title}>{f.title}</h2>
     <span>{[length?clock(length):"",f.name.split(".").pop()?.toUpperCase(),size,progress?clock(Math.max(0,progress.length-progress.seconds))+" left":""].filter(Boolean).join("    ·    ")}</span>
     {isDetail&&f.description&&<p>{f.description}</p>}
     <div className="cineBar">
      <button className="playFeature" data-return="featured" onClick={()=>play(f)}><Play size={15} fill="currentColor"/>{progress?"Resume":"Play"}</button>
      {isDetail?<><button disabled={!!changing} onClick={()=>bookmark(f)}>{watchlist.includes(f.key)?"★  Saved":"＋ Watchlist"}</button>
       {pos>0&&<button onClick={()=>play(row[pos-1])}>Previous</button>}
       {pos>=0&&pos+1<row.length&&<button onClick={()=>play(row[pos+1])}>Next</button>}</>:
       !selected&&<button data-return="details" onClick={()=>details(f)}>Details</button>}
     </div>
    </div>
   </div>
 }
 return <Theater playing={!!active} back={back}>
 <div className="theaterNav">
  <button className="cineBrand" aria-label="Cinema" onClick={()=>{open(undefined);go("Home")}}>
   <HostiaMark cinema/>
   <span><b>Hostia</b> Cinema</span>
  </button>
  {!active&&<div role="navigation" aria-label="Browse Cinema">
   {["Home","Movies","Series","Folders"].map(t=><button key={t} aria-pressed={!music&&!selected&&view===t&&!panel} onClick={()=>go(t)}>{t}</button>)}
   <button aria-pressed={music} onClick={()=>{panelTo("");tab(true);top()}}>Music</button>
  </div>}
  <div className="cineBar">
   {!active&&!music&&<>
    <button aria-label="Search" aria-pressed={panel==="search"&&!selected} onClick={()=>go("Movies",panel==="search"&&!selected?"":"search")}><Search size={17}/><span>Search</span></button>
    <button aria-label="More" aria-expanded={panel==="more"&&!selected} onClick={()=>go("Home",panel==="more"&&!selected?"":"more")}><Ellipsis size={20}/><span>More</span></button>
   </>}
   <Fullscreen/><button title="Exit Cinema" aria-label="Exit Cinema" onClick={exit}><X size={19}/></button>
  </div>
 </div>
 <Music tracks={songs} visible={music} video={!!active} request={request} url={url} saved={watchlist} like={bookmark} refresh={refresh} busy={busy} error={error}/>

 {syncError&&<p role="alert">{syncError}</p>}
 {music?null:active?<Screening auto={auto} describe={describe} queue={queue} report={report} save={save} key={active.key} item={active} request={request} url={url} history={history} close={back} next={index>=0&&index+1<queueItems.length?()=>open(queueItems[index+1]):undefined}/>:<>
   {!selected&&panel==="more"&&<section className="cineTools">
    <div className="moreTitle"><h2>More</h2>
     <button onClick={()=>go("Watchlist")}><Bookmark size={16}/>Watchlist · {saved.length}</button>
     {disk?.configured&&<button onClick={()=>go("On disk")}><Folder size={16}/>On disk</button>}
     <button onClick={refresh} disabled={busy}><RefreshCw size={16}/>Refresh Cinema</button>
     <button className="done" onClick={()=>go("Home")}>Done</button>
    </div>
    {owner&&<Cast request={request} blocked={blocked} network={network}/>}
    <div className="moreCards">
    <div className="preferences">
     <h3><Clapperboard size={20}/>Playback</h3>
     <button aria-label={auto?"Autoplay on":"Autoplay off"} aria-pressed={auto} disabled={setting} onClick={changeAuto}><ChevronsRight size={20}/>Autoplay next video<i/></button>
     <button aria-label={previews?"Hide previews":"Show previews"} aria-pressed={previews} onClick={()=>{try{localStorage.setItem("cinema.stills",previews?"off":"on")}catch{}toggle(!previews)}}><Picture size={18}/>Video previews<i/></button>
     <p>Previews use up to 512 KiB per title for the first 24 matches. Progress syncs to your account.</p>
    </div>
    {(disk?.configured||owner&&settings)&&<div className="mediaFolder">
    <h3><FolderOpen size={21}/>Video folder</h3>
   {disk?.configured?<div className="diskStatus">
    <span>{disk.scanning?"Scanning… Refresh Cinema in a moment.":!disk.online?"Linked folder offline · reconnect the drive, check folder permissions and scan again":linkedCount+" linked video"+(linkedCount===1?"":"s")+" · read only"}{owner&&(disk.guest?" · Shared with "+disk.guest:" · Only you")}</span>
    {disk.partial&&disk.online&&<span>Some files were skipped. Check file access and scan limits in Help.</span>}
    {owner&&<button disabled={busy||scanning||disk.scanning} onClick={rescan}>{scanning?"Scanning…":"Scan now"}</button>}
   </div>:null}
   {owner&&settings&&<details className="diskSetup" onToggle={()=>{notice("");confirmDisconnect(false)}}>
     <summary>{disk?.configured?"Manage video folder":"Link a video folder"}</summary>
     <fieldset disabled={!!saving||busy||scanning}>
       <div>{settings.path&&<p><b>Linked folder</b><br/>{settings.path}</p>}
       <p>Videos and subtitles include subfolders. Put songs in the Music subfolder. Files stay outside Hostia backups and encryption. A new folder replaces the current link and starts private.</p>
       <div className="cineBar">
         {!settings.native&&<label>Folder on this server <input aria-label="Folder on this server" placeholder="/mnt/movies" value={path} onChange={e=>setPath(e.target.value)}/></label>}
         {settings.phone?<><p>Use Import video or song in the Android hub app.</p>{!disk?.configured&&<button onClick={()=>configure("link")}>Link app Cinema folder</button>}</>:<button className="linkVideo" disabled={!settings.native&&!path.startsWith("/")} onClick={()=>configure("link")}>{settings.native?(disk?.configured?"Change folder":"Choose folder"):(disk?.configured?"Change folder":"Link folder")}</button>}
       </div>
       {!settings.native&&<p>Use an absolute path. For Docker, enter the mounted folder inside the container.</p>}
       </div>{disk?.configured&&<div>
         {!settings.phone&&<><p><b>Compatible playback · {settings.compatible?"On":"Off"}</b> Allow viewers to prepare unsupported linked videos with local FFmpeg. Cached MP4 files use up to 8 GiB on the hub outside encryption and backups. Turning this off deletes cached copies and interrupts those streams.</p>
         <button onClick={compatible}>{settings.compatible?"Disable and clear cache":"Enable compatible playback"}</button>
         </>}
         <p><b>Folder access</b>One account can see current and future videos, subtitles and songs. Viewers can save copies.</p>
         <div className="cineBar">
           {settings.people.length?<><select aria-label="Share video folder with" value={sharing} onChange={e=>share(e.target.value)}>
             <option value="">Choose an account</option>{settings.people.map(u=><option key={u}>{u}</option>)}
           </select><button disabled={!sharing||sharing===disk.guest} onClick={()=>configure("share",sharing)}>Share folder</button></>:<span>Add an account in People to share.</span>}
           {disk.guest&&<button onClick={()=>configure("share")}>Stop sharing</button>}
         </div>
         <div className="cineBar">{disconnect?<><span>Remove this link for everyone? Files stay on disk.</span><button onClick={()=>configure("disconnect")}>Confirm disconnect</button><button onClick={()=>confirmDisconnect(false)}>Cancel</button></>:<button onClick={()=>confirmDisconnect(true)}>Disconnect folder</button>}</div>
       </div>}
     </fieldset>
     {(saving||message)&&<p role="status">{saving?(saving==="link"&&settings.native?"Choose a folder on the host computer…":"Saving…"):message}</p>}
   </details>}
    </div>}
    </div>
    <PlaybackHelp/>
   </section>}
   {busy?<p role="status">Finding videos…</p>:error?<p role="alert">Could not load the library. Check your connection and refresh Cinema.</p>:!items.length&&panel!=="more"?
   <div className="cineWelcome"><h3>Your first screening</h3><p>{!owner?"Ask the owner to share the linked Cinema folder with you.":"Link your Cinema folder. Put songs in its Music subfolder."}</p>
   {owner&&!panel&&<button onClick={()=>go("Home","more")}>Link a video folder</button>}</div>:<>

   {!home&&panel!=="more"&&<>
   <h3>{panel==="search"?"Search":view}</h3>
   {view==="Folders"&&<div className="folderChoices">{Array.from(folders,([k,name])=><button key={k} aria-pressed={filter===k} onClick={()=>{choose(k);show(24)}}><Folder size={18}/>{name}</button>)}</div>}
   {view==="Series"&&!!shows.length&&<div className="cineFilters">
    <select aria-label="Series title" value={series} onChange={e=>{selectSeries(e.target.value);selectSeason("");show(24)}}><option value="">All series</option>{shows.map(s=><option key={s}>{s}</option>)}</select>
    <select aria-label="Season" disabled={!series} value={season} onChange={e=>{selectSeason(e.target.value);show(24)}}><option value="">All seasons</option>{seasons.map(n=><option key={n} value={n}>Season {n}</option>)}</select>
   </div>}
   <div className="cineFilters"><label><Search size={16}/><input autoFocus={panel==="search"} aria-label="Search videos" placeholder="Search videos" type="search" value={query} onChange={e=>{search(e.target.value);show(24)}}/></label>
   <select aria-label="Video folder" value={filter} onChange={e=>{choose(e.target.value);show(24)}}><option value="">All folders</option>{Array.from(folders,([key,label])=><option key={key} value={key}>{label}</option>)}</select></div>
   </>}
   {panel==="more"?null:home&&feature?<div className="cineHome">
     {hero(feature,false)}
     {!!watching.length&&<Shelf title="Continue watching">{cards(watching.slice(0,12))}</Shelf>}

     {!!saved.length&&<Shelf title="Watchlist">{cards(saved.slice(0,12))}</Shelf>}
     {!!ordered.length&&<Shelf title="Series">{cards(ordered.slice(0,12))}</Shelf>}
     <Shelf title="All videos">{cards(items.slice(0,limit))}</Shelf>
     {items.length>limit&&<button onClick={()=>show(limit+24)}>Show more videos</button>}
     {!!history.size&&<button disabled={clearing} onClick={clear}>Clear progress</button>}
   </div>:<>
   {!!history.size&&<><div className="cineBar"><h4>Continue watching</h4><button disabled={clearing} onClick={clear}>Clear progress</button></div>
   <div className="cineGrid">{watching.length?cards(watching.slice(0,3)):<p>No unfinished videos match.</p>}</div></>}
   <h4>{query||filter?"Results":view} · {list.length}</h4>
   {list.length?<div className="cineGrid">{cards(list.slice(0,limit))}</div>:<p>{view==="Watchlist"&&!saved.length?"Use the bookmark on a video to save it here.":view==="Series"&&!shows.length?"Use a name like Coast.S01E02.Tides.mp4 for automatic episode detection.":"No matching videos. Try a different folder or title."}</p>}
   {list.length>limit&&<button onClick={()=>show(limit+24)}>Show more</button>}</>}
   {selected&&<TitleSheet title={selected.title} close={back}>
     {hero(selected,true)}
     <div className="titleBody">
      {!!seasonPeers.length&&<Shelf title={selected.ep!.series+"   ·   Season "+selected.ep!.season}>{cards(seasonPeers.slice(0,12))}</Shelf>}
      {syncError&&<p role="alert">{syncError}</p>}
      {!!episodes.length&&<><h4>Episodes</h4>{episodes.map((f,i)=><React.Fragment key={f.key}>
        {episodes[i-1]?.ep?.season!==f.ep!.season&&<h5>Season {f.ep!.season}</h5>}
        <button className="episodeLine" aria-current={f.key===selected.key} onClick={()=>play(f)}>
         <Play size={16}/><b>{f.ep!.number}</b><span>{f.ep!.name||f.title}</span><small>{history.has(f.key)?clock(history.get(f.key)!.seconds):fmt(f.size)}</small>
        </button></React.Fragment>)}</>}
      {!!related.length&&<Shelf title="In this folder">{cards(related.slice(0,12))}</Shelf>}
     </div>
   </TitleSheet>}
   {panel!=="more"&&<PlaybackHelp/>}
   </>}
 </>}
 </Theater>
}
function PlaybackHelp(){return <details className="convertHelp"><summary>Video won’t play?</summary><p>For a linked video, the owner can open Manage video folder on the host and enable Compatible playback with FFmpeg on Windows or Linux. Keep the drive connected until preparation finishes. For a manual conversion, search Help for “convert video”.</p></details>}
