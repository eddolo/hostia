import React,{useEffect,useRef,useState} from "react";
import {Heart,SkipBack,SkipForward,Shuffle,Repeat,Disc3,Play,Pause,Volume2,VolumeX,ListMusic,ListPlus,Square,RefreshCw,Folder,Library,Mic2,Tags,ArrowLeft} from "lucide-react";
import type {Movie} from "./Cinema";
import type {Props} from "./Drive";
import "./music.css";

export const song=(f:{name:string,size:number})=>f.size>0&&/\.(mp3|m4a|aac|flac|ogg|opus|wav)$/i.test(f.name);
type Options={tracks:Movie[],visible:boolean,video:boolean,request:Props["request"],url:string,saved:string[],like:(m:Movie)=>void,refresh:()=>void,busy:boolean,error:boolean,drive?:()=>void};
function Sleeve({id}:{id:string}){
 let hue=0;
 for(const c of id)hue=(31*hue+c.charCodeAt(0))%360;
 return <span aria-hidden className="sleeve" style={{filter:"hue-rotate("+hue+"deg)"}}/>
}
function Timeline({audio}:{audio:React.RefObject<HTMLAudioElement|null>}){
 const [seconds,tick]=useState(0),[length,size]=useState(0);
 useEffect(()=>{
   const el=audio.current!;
   function update(){tick(el.currentTime);size(Number.isFinite(el.duration)?el.duration:0)}
   const events=["timeupdate","durationchange","emptied"];
   events.forEach(e=>el.addEventListener(e,update));
   return ()=>events.forEach(e=>el.removeEventListener(e,update))
 },[]);
 const time=(t:number)=>Math.floor(t/60)+":"+String(Math.floor(t%60)).padStart(2,"0");
 return <div className="timeline">{time(seconds)}<input aria-label="Seek" type="range" min={0} max={length||1} step={.1} disabled={!length} value={seconds} onChange={e=>audio.current!.currentTime=+e.target.value}/>{time(length)}</div>
}
type Kind="Folders"|"Artists"|"Albums"|"Genres";
const categories=[["Folders",Folder],["Artists",Mic2],["Albums",Disc3],["Genres",Tags]] as const;
const folderName=(t:Movie)=>t.folder.replace(/^Music[\\/]/i,"")||"Music";
const artist=(t:Movie)=>t.tags?.artist||"Unknown artist";
function group(t:Movie,kind:Kind){
 switch(kind){
  case "Folders":return {id:t.location,title:folderName(t),subtitle:""};
  case "Artists":return {id:JSON.stringify([t.tags?.artist||null]),title:artist(t),subtitle:""};
  case "Albums":return {id:JSON.stringify([t.tags?.album||null,t.tags?.artist||null]),title:t.tags?.album||"Unknown album",subtitle:artist(t)};
  case "Genres":return {id:JSON.stringify([t.tags?.genre||null]),title:t.tags?.genre||"Unknown genre",subtitle:""};
 }
}
export function libraryGroups(tracks:Movie[],kind:Kind){
 const map=new Map<string,ReturnType<typeof group>&{count:number}>();
 for(const t of tracks){
   const item=group(t,kind);
   const found=map.get(item.id);
   if(found)found.count++;else map.set(item.id,{...item,count:1})
 }
 return [...map.values()].sort((a,b)=>a.title.localeCompare(b.title,undefined,{numeric:true})||a.subtitle.localeCompare(b.subtitle))
}
export function Music({tracks,visible,video,request,url,saved,like,refresh,busy,error,drive}:Options){
 const audio=useRef<HTMLAudioElement>(null), blocked=useRef(video);
 blocked.current=video;
 const [query,search]=useState(""),[folder,filter]=useState(""),[favorites,fav]=useState(false);
 const [queue,setQueue]=useState<string[]>([]),[index,select]=useState(0),[repeat,loop]=useState(false),[notice,report]=useState("");
 const [limit,show]=useState(50);
 const [kind,browse]=useState<Kind>("Folders"),[grid,openGrid]=useState(false);
 const [needle,findFolder]=useState("");
 const cursor=useRef<HTMLButtonElement>(null);
 const gridTop=useRef<HTMLButtonElement>(null);
 const groups=React.useMemo(()=>libraryGroups(tracks,kind),[tracks,kind]);
 const matches=groups.filter(g=>(g.title+" "+g.subtitle).toLowerCase().includes(needle.trim().toLowerCase()));
 const selected=groups.find(g=>g.id===folder);
 const list=tracks.filter(t=>(!favorites||saved.includes(t.key))&&(!folder||group(t,kind).id===folder)&&
  [t.title,t.folder,t.tags?.artist,t.tags?.album,t.tags?.genre].join(" ").toLowerCase().includes(query.toLowerCase().trim()));
 function catalog(mode:Kind){
   if(mode!==kind){filter("");findFolder("")}
   browse(mode);fav(false);openGrid(true);
 }
 useEffect(()=>{
   if(!visible)return;
   if(grid&&cursor.current){cursor.current.focus({preventScroll:true});cursor.current.scrollIntoView({block:"center"})}
   if(!grid&&folder&&gridTop.current){gridTop.current.focus({preventScroll:true});gridTop.current.scrollIntoView({block:"center"})}
 },[grid,kind,visible,folder]);
 const current=tracks.find(t=>t.key===queue[index]);
 function start(t:Movie,shuffle=false){
   const order=list.map(m=>m.key);
   if(shuffle)for(let i=order.length-1;i>0;i--){
     const j=Math.floor(Math.random()*(i+1));
     [order[i],order[j]]=[order[j],order[i]]
   }
   const n=shuffle?0:order.indexOf(t.key);
   if(order[n]===current?.key&&audio.current?.error){audio.current.load()}
   if(order[n]===current?.key){audio.current!.currentTime=0;audio.current!.play().catch(()=>report("Press Play to continue."))}
   setQueue(order);select(n)
 }
 useEffect(()=>{if(video)audio.current?.pause()},[video]);
 useEffect(()=>{
   if(!current)return;
   const el=audio.current!;
   let disposed=false,key="";
   report("");
   const stop=()=>{if(key)request("cinema/stop/"+key,{method:"POST"}).catch(()=>{})};
   async function play(){
     const {source,id}=current!;
     const r=await request("cinema",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({source,id})});
     key=await r.json();
     if(disposed){stop();return}
     el.src=url+"/api/cinema/"+key;
     if(!blocked.current)await el.play().catch(()=>{if(!disposed&&!blocked.current)report("Press Play to continue or try another format.")})
   }
   play().catch(()=>{if(!disposed)report("Track unavailable. Check access and update the hub to 0.39.0 or later.")});
   return ()=>{disposed=true;el.pause();el.removeAttribute("src");el.load();stop()}
 },[current?.key]);
 const [playing,setPlaying]=useState(false),[volume,gain]=useState(1),[muted,mute]=useState(false),[expanded,expand]=useState(false);
 const byKey=new Map(tracks.map(t=>[t.key,t]));
 const upcoming=queue.slice(index+1, index+51).map(key=>byKey.get(key));
 const heading=favorites?"Liked songs":selected?.title||(folder?"Unavailable":"All tracks");
 function collection(id="",liked=false){openGrid(false);filter(id);fav(liked);show(50);search("")}
 function toggle(){
   const el=audio.current!;
   if(!current){if(list.length)start(list[0]);return}
   if(el.paused)el.play().catch(()=>report("Choose the song again to retry."));else el.pause()
 }
 const art=(t:Movie)=><><Sleeve id={t.title}/><span><strong>{t.title}</strong><small>{[t.tags?.artist,t.tags?.album].filter(Boolean).join(" · ")||folderName(t)}</small></span></>;
 return <section className="jukebox" hidden={video||(!visible&&!current)}>
   <audio ref={audio} muted={muted} loop={repeat} onPause={()=>setPlaying(false)} onPlaying={()=>{if(blocked.current)audio.current?.pause();else {setPlaying(true);report("")}}} onError={()=>report("Playback failed. Check access or try MP3.")} onEnded={()=>{setPlaying(false);if(!blocked.current&&index+1<queue.length)select(index+1)}}/>
   {visible&&<div className={"studio"+(expanded?" queueOpen":"")}>
    <aside className="recordBin">
     <h3><Library/> Library</h3>
     <button aria-pressed={!grid&&!folder&&!favorites} onClick={()=>collection()}><Disc3/> All tracks</button>
     <button aria-pressed={favorites} onClick={()=>collection("",true)}><Heart/> Liked songs</button>
     {categories.map(([mode,Icon])=><button key={mode} aria-pressed={kind===mode&&(grid||!!folder)} onClick={()=>catalog(mode)}><Icon/>{mode}</button>)}
    </aside>
    <div className="recordList">
     {grid?<div className="musicCatalog">
      <h2>{kind}</h2>
      <input type="search" aria-label={"Search "+kind.toLowerCase()} placeholder={"Search "+kind.toLowerCase()} value={needle} onChange={e=>findFolder(e.target.value)}/>
      {!matches.length&&<p>{error?"Couldn’t load music.":busy?"Loading…":"No matching "+kind.toLowerCase()}</p>}
      <div className="musicTiles">{matches.map(g=><button key={g.id} ref={g.id===folder?cursor:undefined}
       aria-pressed={g.id===folder} title={[g.title,g.subtitle].filter(Boolean).join(" · ")} onClick={()=>collection(g.id)}>
       <Sleeve id={g.id}/><strong>{g.title}</strong>
       {g.subtitle&&<small>{g.subtitle}</small>}<small>{g.count} {g.count===1?"track":"tracks"}</small>
      </button>)}</div>
     </div>:<>
     {folder&&<button ref={gridTop} className="musicBack" onClick={()=>catalog(kind)}><ArrowLeft/> Back to {kind}</button>}
     <div className="recordHead"><Sleeve id={heading}/><div><small>HOSTIA &nbsp; / &nbsp; MUSIC</small><h2>{heading}</h2>{selected?.subtitle&&<p>{selected.subtitle}</p>}{list.length} {list.length===1?"track":"tracks"}</div></div>
     <div className="recordTools">
      <button className="spin" disabled={!list.length} aria-label="Play collection" onClick={()=>start(list[0])}><Play fill="currentColor"/></button>
      <button disabled={!list.length} aria-label="Shuffle collection" title="Shuffle collection" onClick={()=>start(list[0],true)}><Shuffle/></button>
      <input type="search" aria-label="Search music" placeholder="Songs, artists, albums or genres" value={query} onChange={e=>{search(e.target.value);show(50)}}/>
      <button aria-label="Refresh music" title="Refresh music" disabled={busy} onClick={refresh}><RefreshCw/></button>{drive&&<button onClick={drive}>Drive</button>}
     </div>
     {error?<p role="alert">Couldn’t load music. Refresh to retry.</p>:!list.length&&<p>{busy?"Loading…":tracks.length?"No matches. Check your filters.":"Add songs to Music inside the linked Cinema folder, then refresh."}</p>}
     {list.slice(0,limit).map((t,i)=><div className="songRow" key={t.key}>
      <button aria-pressed={current?.key===t.key} onClick={()=>current?.key===t.key&&!audio.current?.error?toggle():start(t)}><small>{current?.key===t.key?"♫":i+1}</small>{art(t)}</button>
      <button aria-label={"Play next "+t.title} title="Play next" disabled={!current||current.key===t.key} onClick={()=>{setQueue([...queue.slice(0,index+1),t.key,...queue.slice(index+1).filter(k=>k!==t.key)]);expand(window.innerWidth<=1000)}}><ListPlus/></button>
      <button aria-label={"Like "+t.title} aria-pressed={saved.includes(t.key)} onClick={()=>like(t)}><Heart fill={saved.includes(t.key)?"currentColor":"none"}/></button>
     </div>)}
     {limit<list.length&&<button onClick={()=>show(limit+50)}>More songs</button>}
     </>}
    </div>
    <aside className="recordQueue">
     <h3>Now playing</h3>
     {current?<div className="bigSong">{art(current)}</div>:<><Sleeve id="Hostia"/><p>Choose a song to start your queue.</p></>}
     <h3>Up next</h3>
     {upcoming.map((t,i)=>t&&<button key={i} onClick={()=>select(index+i+1)}>{art(t)}</button>)}
     {current&&!upcoming.length&&<p>Use Play next to add a song.</p>}
    </aside>
   </div>}
   <div className="musicDock">
    <div className="songInfo">{current?art(current):<><Disc3/>Ready to play</>}</div>
    <div>
     <div className="transport">
      <button aria-label="Previous song" disabled={!index||!current} onClick={()=>select(index-1)}><SkipBack/></button>
      <button className="spin" disabled={!current&&!list.length} aria-label={playing?"Pause song":"Play song"} onClick={toggle}>{playing?<Pause fill="currentColor"/>:<Play fill="currentColor"/>}</button>
      <button aria-label="Next song" disabled={index+1>=queue.length} onClick={()=>select(index+1)}><SkipForward/></button>
      <button aria-label="Repeat song" aria-pressed={repeat} onClick={()=>loop(!repeat)}><Repeat/></button>
      <button aria-label="Stop music" disabled={!current} onClick={()=>{setQueue([]);select(0);setPlaying(false);report("")}}><Square/></button>
     </div>
     <Timeline audio={audio}/>
    </div>
    <div className="levels">
     <button aria-label="Mute" aria-pressed={muted} onClick={()=>mute(!muted)}>{muted?<VolumeX/>:<Volume2/>}</button>
     <input type="range" aria-label="Volume" min={0} max={1} step={.01} value={volume} onChange={e=>{mute(false);gain(audio.current!.volume=+e.target.value)}}/>
     {visible&&<button aria-label="Toggle queue" onClick={()=>expand(!expanded)}><ListMusic/></button>}
    </div>
    {notice&&<span role="status">{notice}</span>}
   </div>
 </section>
}
