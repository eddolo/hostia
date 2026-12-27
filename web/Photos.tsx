import React,{useState,useEffect,useRef} from "react";
import {Camera,Images,RefreshCw} from "lucide-react";
import type {Props,Listing,Doc,Dir} from "./Drive";
import {blob,Gallery} from "./Gallery";
import "./photos.css";

const chunk=1048576;
const supported=(file:{name:string,size:number})=>/\.(jpe?g|png|webp)$/i.test(file.name)&&file.size>0&&file.size<=32*chunk;
const photos=(dir:Dir)=>dir.files.filter(d=>supported(d)&&!d.trash&&d.size===d.received);
type FolderHandle={name:string,kind:"directory",values:()=>AsyncIterable<FolderHandle|FileSystemFileHandle>};
type Signature={size:number,modified:number,hash:string};
type Picker=Window & {showDirectoryPicker?:()=>Promise<FolderHandle>};

async function digest(file:Blob){
 const result=new Uint8Array(await crypto.subtle.digest("SHA-256",await file.arrayBuffer()));
 return Array.from(result,n=>n.toString(16).padStart(2,"0")).join("")
}

export function Photos({request,user,viewer,initial,showDrive}:Props&{initial:number,showDrive:(id:number)=>void}){
 const [dirs,set]=useState<Dir[]>([]),[id,select]=useState(initial);
 const [busy,wait]=useState(false),[note,tell]=useState(""),[error,warn]=useState("");
 const [watching,watch]=useState(""),[nested,include]=useState(false);
 const source=useRef<FolderHandle|null>(null);
 const hashes=useRef(new Map<string,Signature>());
 const verified=useRef(0);
 const cancel=useRef(false),timer=useRef<number|undefined>(undefined),alive=useRef(true);
 const album=dirs.find(d=>d.id===id),items=album?photos(album):[];
 const picker=(window as Picker).showDirectoryPicker;
 async function read(){
   const result:Listing=await (await request("drive")).json();
   if(alive.current){
     set(result.folders);
     if(id&&!result.folders.some(f=>f.id===id)){select(0);warn("Album unavailable. Check folder access in Drive.")}
   }
   return result.folders.find(d=>d.id===id)
 }
 function stop(){
   cancel.current=true;window.clearTimeout(timer.current);watch("");
   source.current=null;hashes.current.clear();verified.current=0;
 }
 useEffect(()=>{
   alive.current=true;
   read().catch(()=>warn("Could not load albums. Refresh Photos."));
   return ()=>{alive.current=false;cancel.current=true;window.clearTimeout(timer.current)}
 },[]);
 function open(next:number){stop();include(false);select(next);tell("");warn("")}
 async function change(data:object){
   const r=await request("drive",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(data)});
   return (await r.json()).id as number
 }
 async function create(name:string){
   wait(true);warn("");
   try{const next=await change({action:"create",name});await read();open(next)}
   catch(e){warn((e as Error).message)}finally{wait(false)}
 }
 async function sync(input:File[]|FolderHandle,full=false){
   window.clearTimeout(timer.current);
   wait(true);warn("");tell("Checking album…");
   const auto=!Array.isArray(input);
   const recheck=full||performance.now()-verified.current>=600000;
   const updatedHashes=new Map<string,Signature>();
   let added=0,duplicates=0,skipped=0,incomplete=0,unreadable=0;
   try{
     const dir=await read();
     if(!dir?.upload)throw Error("Upload permission changed. Refresh Photos.");
     if(auto&&(!dir.manage||dir.grants.length))throw Error("Folder backup needs your own private album.");
     if(!crypto.subtle)throw Error("Use a current browser over hub HTTPS or localhost.");
     const known=new Set(photos(dir).map(d=>d.digest).filter(Boolean));
     const files:{file:File,path:string}[]=[];
     if(Array.isArray(input))for(const file of input)files.push({file,path:file.name});
     else{
       let visited=0;
       async function collect(folder:FolderHandle,depth:number,prefix:string):Promise<void>{
         const entries:(FolderHandle|FileSystemFileHandle)[]=[];
         for await(const entry of folder.values()){
           if(cancel.current)return;
           if(++visited>20000)throw Error("Choose a smaller source folder.");
           if(entry.name.toLowerCase()===".nomedia"){skipped++;return}
           if(!entry.name.startsWith("."))entries.push(entry)
         }
         for(const entry of entries){
           if(cancel.current)return;
           const path=prefix+entry.name;
           if(entry.kind==="directory"){
             if(nested&&depth<8)await collect(entry,depth+1,path+"/");
             else skipped++;
           }else if(/\.(jpe?g|png|webp)$/i.test(entry.name)){
             if(files.length>=4096)throw Error("Choose a smaller source folder.");
             try{files.push({file:await entry.getFile(),path})}
             catch(e){if((e as Error).name==="NotAllowedError")throw e;unreadable++}
           }
         }
       }
       await collect(input,0,"");
     }
     const unfinished=dir.files.filter(d=>!d.trash&&d.received<d.size);
     const legacy=photos(dir).filter(d=>!d.digest);
     let index=0;
     for(const {file,path} of files){
       const position=(++index)+" of "+files.length+" · ";
       if(cancel.current)return;
       if(!supported(file)){skipped++;continue}
       tell(position+"Checking "+file.name);
       const prior=auto&&!recheck&&hashes.current.get(path);
       let hash:string;
       if(prior&&prior.size===file.size&&prior.modified===file.lastModified&&known.has(prior.hash))hash=prior.hash;
       else try{hash=await digest(file)}
       catch(e){
         if(!auto||!(e instanceof DOMException)||!["NotFoundError","NotReadableError"].includes(e.name))throw e;
         unreadable++;continue
       }
       if(auto)updatedHashes.set(path,{size:file.size,modified:file.lastModified,hash});
       if(known.has(hash)){duplicates++;continue}
       let duplicate=false;
       for(const old of legacy.filter(d=>d.size===file.size)){
         if(cancel.current)return;
         if(await digest(await blob(request,old,new AbortController().signal))===hash){duplicate=true;break}
       }
       if(duplicate){known.add(hash);duplicates++;continue}
       if(cancel.current)return;
       if(auto&&unfinished.some(d=>d.name===file.name&&d.size===file.size)){incomplete++;continue}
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
     if(auto&&!cancel.current){
       hashes.current=updatedHashes;
       if(recheck)verified.current=performance.now();
       const issues=[];
       if(incomplete)issues.push(incomplete+" unfinished. Resume or discard the incomplete copies in Drive.");
       if(unreadable)issues.push(unreadable+" unreadable. Check source files and folder permissions.");
       warn(issues.join(" "));
       timer.current=window.setTimeout(()=>sync(input),60000)
     }
   }catch(e){stop();warn((e as Error).message+" Check Drive for unfinished uploads.")}
   finally{if(alive.current){if(cancel.current){tell("Stopped. Check Drive for unfinished uploads.");read().catch(()=>{})}wait(false)}}
 }
 async function choose(){
   if(!picker)return;
   try{
     const folder=await picker.call(window);
     if(!alive.current||!window.confirm("Copy supported photos from "+folder.name+(nested?" including subfolders":" only")+" to "+album?.name+" now and every minute while this tab is open?"))return;
     source.current=folder;cancel.current=false;watch(folder.name+(nested?" including subfolders":""));sync(folder,true)
   }catch(e){if((e as Error).name!=="AbortError")warn("Folder unavailable. Use Add photos instead.")}
 }
 return <div className="photos">
   <section><h3><Images size={19}/>Hostia Photos</h3><button disabled={busy} onClick={()=>{warn("");read().catch(()=>warn("Check connection."))}}><RefreshCw size={15}/>Refresh Photos</button></section>
   {note&&<p role="status">{note}</p>}{error&&<p role="alert">{error}</p>}
   {watching&&<p>Checking {watching} every minute. Keep Photos open. Files are copied one way.</p>}
   {watching&&<button disabled={busy} onClick={()=>{if(source.current)sync(source.current,true)}}>Scan now</button>}
   {(watching||busy)&&<button onClick={()=>{stop();tell("Backup stopped.")}}>Stop backup</button>}
   {!album?<><p>Each Drive folder is an album. Manage sharing and deleted photos in Drive.</p>
     {!viewer&&<form onSubmit={e=>{e.preventDefault();create(String(new FormData(e.currentTarget).get("album")))}}>
       <label>Album name<input name="album" maxLength={64} placeholder="Summer trip" required/></label><button disabled={busy}>Create album</button>
     </form>}
     {dirs.map(d=><button key={d.id} className="album" disabled={busy} onClick={()=>open(d.id)}><Camera size={20}/><span>{d.name}<small>{photos(d).length} photos · {d.creator===user?(d.grants.length?"Shared":"Your folder"):"From "+d.creator}</small></span></button>)}
     {!dirs.length&&<p>No albums yet.</p>}</>:
   <>
    <section><button disabled={busy} onClick={()=>open(0)}>All albums</button><h3>{album.name}</h3><button disabled={busy||!!watching} onClick={()=>showDrive(id)}>Open in Drive</button></section>
    {album.upload&&<><p>JPEG, PNG or WebP · up to 32 MiB each. Original files can include location details. {album.manage&&!album.grants.length?"Private folder.":"Shared folder. Others can see your uploads."}</p>
     {!busy&&!watching&&<div className="group"><label className="pick">Add photos<input type="file" aria-label="Add photos" accept=".jpeg,.jpg,.png,.webp" multiple onChange={e=>{
       const files=Array.from(e.target.files??[]);e.target.value="";if(files.length){cancel.current=false;sync(files)}
     }}/></label>
     {album.manage&&!album.grants.length&&(picker?<><label className="photoNested"><input type="checkbox" checked={nested} onChange={e=>include(e.target.checked)}/>Include subfolders</label><button onClick={choose}>Back up a folder</button></>:<small>Folder backup requires a supported desktop browser.</small>)}</div>}</>}
    <Gallery key={album.id} items={items} request={request}/>
   </>}
 </div>
}
