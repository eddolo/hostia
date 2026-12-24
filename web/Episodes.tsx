import React,{useEffect,useRef,useState} from "react";
import type {Props} from "./Drive";

export type Episode={series:string,season:number,number:number,name:string};
export type Sidecar={name:string,id:number,size:number};

const stem=(name:string)=>name.replace(/\.[^.]+$/,"");
const clean=(name:string)=>name.replace(/[_.]+/g," ").replace(/^[\s-]+|[\s-]+$/g,"").replace(/\s+/g," ");
export function episode(name:string,folder:string):Episode|undefined{
 const match=stem(name).match(/^(?:(.*?)[ ._-]+)?(?:s(\d{1,2})[ ._-]*e(\d{1,3})|(\d{1,2})x(\d{1,3}))(?=$|[ ._-])(.*)$/i);
 if(!match)return;
 return {series:clean(match[1]||folder),season:Number(match[2]||match[4]),number:Number(match[3]||match[5]),name:clean(match[6])}
}
export function companions(name:string,files:Sidecar[]){
 const base=stem(name).toLowerCase();
 return files.filter(f=>{
   const text=stem(f.name).toLowerCase();
   return /\.(srt|vtt)$/i.test(f.name)&&f.size>0&&f.size<=1048576&&
    (text===base||text.startsWith(base+".")&&/^[a-z]{2,3}(?:-[a-z]{2,4})?$/.test(text.slice(base.length+1)))
 })
}

function seconds(s:string){
 const m=/^(?:(\d{1,3}):)?([0-5]\d):([0-5]\d)[.,](\d{3})$/.exec(s);
 return m?Number(m[1]||0)*3600+Number(m[2])*60+Number(m[3])+Number(m[4])/1000:NaN
}
function parse(text:string){
 const cues:VTTCue[]=[];
 for(const block of text.replace(/\r\n?/g,"\n").split(/\n[ \t]*\n/)){
   const lines=block.trim().split("\n");
   const i=lines[0].includes("-->")?0:1;
   const match=/^(\S+)\s+-->\s+(\S+)/.exec(lines[i]||"");
   if(!match)continue;
   const a=seconds(match[1]),b=seconds(match[2]);
   const value=lines.slice(i+1).join("\n").replace(/<[^>\n]*>/g,"").trim();
   if(value&&b>a&&value.length<=4096)cues.push(new VTTCue(a,b,value));
   if(cues.length>10000)throw Error()
 }
 if(!cues.length)throw Error();
 return cues
}

export function Subtitles({video,files,source,request}:{video:React.RefObject<HTMLVideoElement|null>,files:Sidecar[],source:"drive"|"files"|"disk",request:Props["request"]}){
 const [selection,choose]=useState(""),[local,pick]=useState<File>(),[message,tell]=useState("");
 const track=useRef<TextTrack|undefined>(undefined);
 useEffect(()=>{
   const controller=new AbortController();
   const t=track.current??=video.current!.addTextTrack("subtitles","Cinema");
   t.mode="hidden";
   while(t.cues?.length)t.removeCue(t.cues[0]);
   t.mode="disabled";tell("");
   async function read(){
     const data=selection==="local"?local:await (await request(source==="disk"?"cinema/subtitle/"+selection:source==="drive"?"drive/"+selection+"/0":"files/"+selection,{signal:controller.signal})).blob();
     if(!data||data.size>1048576)throw Error();
     const text=await data.text();
     if(controller.signal.aborted)return;
     const cues=parse(text);
     for(const cue of cues)t.addCue(cue);
     t.mode="showing";tell("Subtitles on")
   }
   if(selection)read().catch(()=>{if(!controller.signal.aborted)tell("Check the timing and encoding. Use a UTF-8 SRT or VTT up to 1 MiB.")});
   return ()=>controller.abort()
 },[selection,local]);
 return <div className="captions">
 <label>Subtitles<select aria-label="Subtitles" value={selection} onChange={e=>choose(e.target.value)}>
  <option value="">Off</option>
  {files.map(f=><option key={f.id} value={f.id}>{f.name}</option>)}
  {local&&<option value="local">{local.name} · local</option>}
 </select></label>
 <label className="pick">Load subtitles<input aria-label="Load subtitles" type="file" accept=".srt,.vtt" onChange={e=>{const f=e.target.files?.[0];if(f){pick(f);choose("local")}e.target.value=""}}/></label>
 {message&&<span role="status">{message}</span>}
 </div>
}
