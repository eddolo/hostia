import React,{useState,useEffect,useRef} from "react";
import {Camera,Images,RefreshCw,X} from "lucide-react";
import type {Props,Listing,Doc,Dir} from "./Drive";
import {fmt} from "./Drive";
import "./photos.css";

const chunk=1048576;
const supported=(file:{name:string,size:number})=>/\.(jpe?g|png|webp)$/i.test(file.name)&&file.size>0&&file.size<=32*chunk;
const photos=(dir:Dir)=>dir.files.filter(d=>supported(d)&&!d.trash&&d.size===d.received);
type FolderHandle={name:string,values:()=>AsyncIterable<{kind:string,name:string,getFile:()=>Promise<File>}>};
type Picker=Window & {showDirectoryPicker?:()=>Promise<FolderHandle>};

async function blob(request:Props["request"],photo:Doc,signal:AbortSignal){
 const parts:Blob[]=[];
 for(let pos=0;pos<photo.size;pos+=chunk){
   const part=await (await request("drive/"+photo.id+"/"+pos/chunk,{signal})).blob();
   if(part.size!==Math.min(chunk,photo.size-pos))throw Error("Incomplete photo");
   parts.push(part)
 }
 return new Blob(parts,{type:/\.png$/i.test(photo.name)?"image/png":/\.webp$/i.test(photo.name)?"image/webp":"image/jpeg"})
}
async function digest(file:Blob){
 const result=new Uint8Array(await crypto.subtle.digest("SHA-256",await file.arrayBuffer()));
 return Array.from(result,n=>n.toString(16).padStart(2,"0")).join("")
}

function Picture({file,request,full=false}:{file:Doc,request:Props["request"],full?:boolean}){
 const [url,set]=useState(""),[error,fail]=useState(false);
 useEffect(()=>{
   const controller=new AbortController();
   let ref="";
   async function load(){
     let image=await blob(request,file,controller.signal);
     const header=new Uint8Array(await image.slice(0,12).arrayBuffer());
     const mark=String.fromCharCode(...header);
     if(!(header[0]===255&&header[1]===216 || mark.startsWith("\x89PNG") || mark.startsWith("RIFF")&&mark.endsWith("WEBP")))throw Error();
     if(!full&&"createImageBitmap" in window){
       const bitmap=await createImageBitmap(image);
       const canvas=document.createElement("canvas");canvas.width=360;canvas.height=260;
       const scale=Math.max(360/bitmap.width,260/bitmap.height);
       canvas.getContext("2d")!.drawImage(bitmap,(360-bitmap.width*scale)/2,(260-bitmap.height*scale)/2,bitmap.width*scale,bitmap.height*scale);
       bitmap.close();
       image=await new Promise<Blob>((ok,no)=>canvas.toBlob(b=>b?ok(b):no(),"image/jpeg",.84))
     }
     if(!controller.signal.aborted){ref=URL.createObjectURL(image);set(ref)}
   }
   load().catch(()=>{if(!controller.signal.aborted)fail(true)});
   return ()=>{controller.abort();if(ref)URL.revokeObjectURL(ref)}
 },[file.id,full]);
 return error?<span>Preview unavailable</span>:url?<img alt={file.name} src={url} onError={()=>fail(true)}/>:<span>Loading…</span>
}

export function Photos({request,user,viewer}:Props){
 const [dirs,set]=useState<Dir[]>([]),[id,select]=useState(0),[page,turn]=useState(0);
 const [busy,wait]=useState(false),[note,tell]=useState(""),[error,warn]=useState("");
 const [opened,view]=useState<Doc>(),[watching,watch]=useState("");
 const cancel=useRef(false),timer=useRef<number|undefined>(undefined),alive=useRef(true);
 const album=dirs.find(d=>d.id===id),items=album?photos(album):[];
 const picker=(window as Picker).showDirectoryPicker;
 async function read(){
   const result:Listing=await (await request("drive")).json();
   if(alive.current)set(result.folders);
   return result.folders.find(d=>d.id===id)
 }
 function stop(){
   cancel.current=true;window.clearTimeout(timer.current);watch("");
 }
 useEffect(()=>{
   alive.current=true;
   read().catch(()=>warn("Could not load albums. Refresh Photos."));
   return ()=>{alive.current=false;cancel.current=true;window.clearTimeout(timer.current)}
 },[]);
 function open(next:number){stop();select(next);turn(0);view(undefined);tell("");warn("")}
 async function change(data:object){
   const r=await request("drive",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(data)});
   return (await r.json()).id as number
 }
 async function create(name:string){
   wait(true);warn("");
   try{const next=await change({action:"create",name});await read();open(next)}
   catch(e){warn((e as Error).message)}finally{wait(false)}
 }
 async function sync(input:File[]|FolderHandle){
   wait(true);warn("");tell("Checking album…");
   const auto=!Array.isArray(input);
   let added=0,duplicates=0,skipped=0;
   try{
     const dir=await read();
     if(!dir?.upload)throw Error("Upload permission changed. Refresh Photos.");
     if(auto&&(!dir.manage||dir.grants.length))throw Error("Folder backup needs your own private album.");
     if(!crypto.subtle)throw Error("Use a current browser over hub HTTPS or localhost.");
     const known=new Set(photos(dir).map(d=>d.digest).filter(Boolean));
     const files:File[]=[];
     if(Array.isArray(input))files.push(...input);
     else for await(const entry of input.values()){
       if(cancel.current)return;
       if(entry.kind==="file"&&/\.(jpe?g|png|webp)$/i.test(entry.name))files.push(await entry.getFile())
     }
     let index=0;
     for(const file of files){
       const position=(++index)+" of "+files.length+" · ";
       if(cancel.current)return;
       if(!supported(file)){skipped++;continue}
       tell(position+"Checking "+file.name);
       const hash=await digest(file);
       if(known.has(hash)){duplicates++;continue}
       let duplicate=false;
       for(const old of photos(dir).filter(d=>!d.digest&&d.size===file.size)){
         if(cancel.current)return;
         if(await digest(await blob(request,old,new AbortController().signal))===hash){duplicate=true;break}
       }
       if(duplicate){known.add(hash);duplicates++;continue}
       if(cancel.current)return;
       const doc=await change({action:auto?"photo-backup":"upload",folder:id,name:file.name,size:file.size});
       for(let start=0;start<file.size;start+=chunk){
         if(cancel.current)return;
         tell(position+"Adding "+file.name+" · "+Math.floor(100*start/file.size)+"%");
         await request("drive/"+doc+"/"+start/chunk,{method:"POST",headers:{"Content-Type":"application/octet-stream"},body:file.slice(start,start+chunk)})
       }
       added++;known.add(hash)
     }
     if(cancel.current)return;
     const updated=await read();
     if(!updated)throw Error("Album unavailable.");
     if(auto&&(updated.grants.length||!updated.manage))throw Error("The album is no longer private. Backup stopped.");
     tell("Checked "+new Date().toLocaleTimeString()+" · "+added+" added · "+duplicates+" duplicates · "+skipped+" skipped");
     if(added)turn(0);
     if(auto&&!cancel.current)timer.current=window.setTimeout(()=>sync(input),60000)
   }catch(e){stop();warn((e as Error).message+" Check Drive for unfinished uploads.")}
   finally{if(alive.current){if(cancel.current){tell("Stopped. Check Drive for unfinished uploads.");read().catch(()=>{})}wait(false)}}
 }
 async function choose(){
   if(!picker)return;
   try{
     const folder=await picker.call(window);
     if(!alive.current||!window.confirm("Copy supported photos from "+folder.name+" to "+album?.name+" now and every minute while this tab is open?"))return;
     cancel.current=false;watch(folder.name);sync(folder)
   }catch(e){if((e as Error).name!=="AbortError")warn("Folder unavailable. Use Add photos instead.")}
 }
 return <div className="photos">
   <section><h3><Images size={19}/>Hostia Photos</h3><button disabled={busy} onClick={()=>{turn(0);view(undefined);warn("");read().catch(()=>warn("Check connection."))}}><RefreshCw size={15}/>Refresh Photos</button></section>
   {note&&<p role="status">{note}</p>}{error&&<p role="alert">{error}</p>}
   {watching&&<p>Checking {watching} every minute. Keep Photos open. Files are copied one way.</p>}
   {(watching||busy)&&<button onClick={()=>{stop();tell("Backup stopped.")}}>Stop backup</button>}
   {!album?<><p>Each Drive folder is an album. Manage sharing and deleted photos in Drive.</p>
     {!viewer&&<form onSubmit={e=>{e.preventDefault();create(String(new FormData(e.currentTarget).get("album")))}}>
       <label>Album name<input name="album" maxLength={64} placeholder="Summer trip" required/></label><button disabled={busy}>Create album</button>
     </form>}
     {dirs.map(d=><button key={d.id} className="album" disabled={busy} onClick={()=>open(d.id)}><Camera size={20}/><span>{d.name}<small>{photos(d).length} photos · {d.creator===user?(d.grants.length?"Shared":"Your folder"):"From "+d.creator}</small></span></button>)}
     {!dirs.length&&<p>No albums yet.</p>}</>:
   <>
    <section><button disabled={busy} onClick={()=>open(0)}>All albums</button><h3>{album.name}</h3></section>
    {album.upload&&<><p>JPEG, PNG or WebP · up to 32 MiB each. Original files can include location details. {album.manage&&!album.grants.length?"Private folder.":"Shared folder. Others can see your uploads."}</p>
     {!busy&&!watching&&<div className="group"><label className="pick">Add photos<input type="file" aria-label="Add photos" accept=".jpeg,.jpg,.png,.webp" multiple onChange={e=>{
       const files=Array.from(e.target.files??[]);e.target.value="";if(files.length){cancel.current=false;sync(files)}
     }}/></label>
     {album.manage&&!album.grants.length&&(picker?<button onClick={choose}>Back up a folder</button>:<small>Folder backup requires a supported desktop browser.</small>)}</div>}</>}
    {opened?<div className="preview"><button onClick={()=>view(undefined)}><X size={15}/>Close photo</button>
      <Picture file={opened} request={request} full/><p>{opened.name} · {fmt(opened.size)} · {opened.author}</p><small>Download or move to bin in Drive.</small></div>:
    <><div className="gallery">{items.slice(page*6,page*6+6).map(d=><button key={d.id} onClick={()=>view(d)}><Picture file={d} request={request}/><small>{d.name}</small></button>)}</div>
    {!items.length&&<p>No supported photos yet.</p>}
    {items.length>6&&<section><button disabled={!page} onClick={()=>turn(page-1)}>Previous</button><span>{page+1} / {Math.ceil(items.length/6)}</span><button disabled={(page+1)*6>=items.length} onClick={()=>turn(page+1)}>Next</button></section>}</>}
   </>}
 </div>
}
