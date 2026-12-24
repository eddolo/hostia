import React,{useEffect,useRef,useState} from "react";
import {Heart,SkipBack,SkipForward,Shuffle,Repeat,Disc3} from "lucide-react";
import type {Movie} from "./Cinema";
import type {Props} from "./Drive";
import "./music.css";

export const song=(f:{name:string,size:number})=>f.size>0&&/\.(mp3|m4a|aac|flac|ogg|opus|wav)$/i.test(f.name);
type Options={tracks:Movie[],visible:boolean,video:boolean,request:Props["request"],url:string,saved:string[],like:(m:Movie)=>void,refresh:()=>void,busy:boolean,error:boolean,drive?:()=>void};
export function Music({tracks,visible,video,request,url,saved,like,refresh,busy,error,drive}:Options){
 const audio=useRef<HTMLAudioElement>(null), blocked=useRef(video);
 blocked.current=video;
 const [query,search]=useState(""),[folder,filter]=useState(""),[favorites,fav]=useState(false);
 const [queue,setQueue]=useState<string[]>([]),[index,select]=useState(0),[repeat,loop]=useState(false),[notice,report]=useState("");
 const [limit,show]=useState(50);
 const folders=new Map(tracks.map(t=>[t.location,t.folder]));
 const list=tracks.filter(t=>(!favorites||saved.includes(t.key))&&(!folder||t.location===folder)&&(t.title+" "+t.folder).toLowerCase().includes(query.toLowerCase().trim()));
 const current=tracks.find(t=>t.key===queue[index]);
 function start(t:Movie,shuffle=false){
   const order=list.map(m=>m.key);
   if(shuffle)for(let i=order.length-1;i>0;i--){
     const j=Math.floor(Math.random()*(i+1));
     [order[i],order[j]]=[order[j],order[i]]
   }
   const n=shuffle?0:order.indexOf(t.key);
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
 return <section className="jukebox" hidden={video||(!visible&&!current)}>
   <div hidden={!current} className="musicDock">
    <strong>{current?.title}</strong>
    <button aria-label="Previous song" disabled={!index} onClick={()=>select(index-1)}><SkipBack/></button>
    <audio controls ref={audio} loop={repeat} onPlaying={()=>{if(blocked.current)audio.current?.pause();else report("")}} onError={()=>report("Playback failed. Check access or try MP3.")} onEnded={()=>{if(!blocked.current&&index+1<queue.length)select(index+1)}}/>
    <button aria-label="Next song" disabled={index+1>=queue.length} onClick={()=>select(index+1)}><SkipForward/></button>
    <button aria-label="Repeat song" aria-pressed={repeat} onClick={()=>loop(!repeat)}><Repeat/></button>
    <button onClick={()=>setQueue([])}>Stop</button>
    {notice&&<span role="status">{notice}</span>}
   </div>
   {visible&&<>
    <div className="musicHeader"><Disc3 size={68}/><div><small>HOSTIA  /  MUSIC</small><h2>{favorites?"Liked songs":"Your library"}</h2>{list.length} tracks</div>
    <button disabled={!list.length} onClick={()=>start(list[0],true)}><Shuffle/> Shuffle</button></div>
    <div className="cineBar">
     <input type="search" aria-label="Search music" placeholder="Search songs or folders" value={query} onChange={e=>search(e.target.value)}/>
     <select aria-label="Music folder" value={folder} onChange={e=>filter(e.target.value)}><option value="">All folders</option>{Array.from(folders,([id,title])=><option key={id} value={id}>{title}</option>)}</select>
     <button aria-pressed={favorites} onClick={()=>fav(!favorites)}>Liked songs</button>
     <button disabled={busy} onClick={refresh}>Refresh</button>{drive&&<button onClick={drive}>Open Drive</button>}
    </div>
    {error?<p role="alert">Couldn’t load music. Refresh to retry.</p>:!list.length&&<p>{busy?"Loading…":tracks.length?"No matches. Check your filters.":"Add your own music to Drive or Shared Files, then refresh. Create a folder for each album."}</p>}
    {list.slice(0,limit).map((t,i)=><div className="songRow" key={t.key}>
      <button aria-pressed={current?.key===t.key} onClick={()=>start(t)}><span>{current?.key===t.key?"♫":i+1}</span><strong>{t.title}</strong><small>{t.folder}</small></button>
      <button aria-label={"Like "+t.title} aria-pressed={saved.includes(t.key)} onClick={()=>like(t)}><Heart fill={saved.includes(t.key)?"currentColor":"none"}/></button>
    </div>)}
    {limit<list.length&&<button onClick={()=>show(limit+50)}>More songs</button>}
   </>}
 </section>
}
