import type {Doc,Listing,Props} from "./Drive";

type Handle=FileSystemDirectoryHandle&{values():AsyncIterable<FileSystemFileHandle|FileSystemDirectoryHandle>};
type Requester=Props["request"];
export type Copy={name:string,file?:File,doc?:Doc};
export type Plan={copies:Copy[],conflicts:Copy[],blocked:string[],same:number};
export const directoryPicker=(window as Window & {showDirectoryPicker?:(options:{mode:"readwrite"})=>Promise<Handle>}).showDirectoryPicker;
const chunk=1048576;
const key=(name:string)=>name.normalize("NFC").toLowerCase();
const folderError="Sync stopped. Check your connection, permissions and private folder.";
const changed="Files changed. Review the folder again.";
const allowed=(name:string)=>new TextEncoder().encode(name).length<=200&&name.trim()===name&&
 !/^[.$~]|[<>:"/\\|?*\p{Cc}\p{Cf}]|^(?:con|prn|aux|nul|com\d|lpt\d)\./iu.test(name)&&
 /\.(txt|md|csv|json|pdf|docx|xlsx|pptx|odt|ods|jpg|jpeg|png|webp|gif|heic|mp3|m4a|wav|flac|mp4|mov|webm|mkv|avi|srt|vtt|zip)$/i.test(name);

export class FolderSync{
 private matched=new Map<string,{id:number,modified:number}>();
 private hashes=new Map<number,string>();
 private previous=new Set<string>();
 private controller=new AbortController();
 constructor(private request:Requester,private folder:number,private dir:Handle,private report:(text:string)=>void){}
 get label(){return this.dir.name}
 stop(){this.controller.abort()}
 private check(){if(this.controller.signal.aborted)throw Error("Sync stopped.")}
 private async api(path:string,init?:RequestInit){
  this.check();
  const response=await this.request(path,{...init,signal:this.controller.signal});
  this.check();return response
 }
 private async remote(){
  const data:Listing=await (await this.api("drive")).json();
  const folder=data.folders.find(f=>f.id===this.folder);
  if(!folder?.manage||folder.grants.length)throw Error(folderError);
  return folder
 }
 private async part(d:Doc,start:number){
  const bytes=await (await this.api("sync/"+d.id+"/"+start/chunk)).arrayBuffer();
  if(bytes.byteLength!==Math.min(chunk,d.size-start))throw Error("Incomplete download. Check the connection.");
  return bytes
 }
 private async fingerprint(item:File|Doc){
  const cached="id" in item&&this.hashes.get(item.id);
  if(cached)return cached;
  const hashes=new Uint8Array(Math.ceil(item.size/chunk)*32);
  for(let i=0;i<item.size;i+=chunk){
   this.check();
   const bytes="id" in item?await this.part(item,i):await item.slice(i,i+chunk).arrayBuffer();
   hashes.set(new Uint8Array(await crypto.subtle.digest("SHA-256",bytes)),i/chunk*32)
  }
  const result=Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",hashes)),x=>x.toString(16).padStart(2,"0")).join("");
  if("id" in item)this.hashes.set(item.id,result);
  return result
 }
 async preview(automatic=false){
  const folder=await this.remote();
  const local=new Map<string,File>(),remote=new Map<string,Doc>(),skip=new Set<string>();
  const plan:Plan={copies:[],conflicts:[],blocked:[],same:0};
  for(const d of folder.files){
   const k=key(d.name);
   if(d.trash||d.author!==folder.creator||d.received!==d.size||!allowed(d.name)||remote.has(k))skip.add(k);
   remote.set(k,d)
  }
  for await(const handle of this.dir.values()){
   this.check();
   if(local.size+skip.size>8192)throw Error("Choose a smaller folder.");
   const k=key(handle.name);
   if(handle.kind!=="file"||!allowed(handle.name)||local.has(k)){skip.add(k);continue}
   const file=await (handle as FileSystemFileHandle).getFile();
   if(!file.size||file.size>8192*chunk)skip.add(k);
   local.set(k,file)
  }
  const seen=new Set([...local.keys(),...remote.keys()]);
  for(const k of seen){
   this.check();
   if(skip.has(k))continue;
   const file=local.get(k),doc=remote.get(k);
   const name=(file||doc)!.name;
   if(!file||!doc){
    if(automatic&&this.previous.has(k)){skip.add(k);continue}
    plan.copies.push({name,file,doc});continue
   }
   this.report("Comparing "+name);
   const old=automatic&&this.matched.get(k);
   if(file.size===doc.size&&((old&&old.id===doc.id&&old.modified===file.lastModified)||await this.fingerprint(file)===await this.fingerprint(doc))){
    this.matched.set(k,{id:doc.id,modified:file.lastModified});plan.same++;
   }else{
    this.matched.delete(k);plan.conflicts.push({name,file,doc})
   }
  }
  if(!automatic)this.previous=seen;
  else for(const k of seen)this.previous.add(k);
  plan.blocked=[...skip];return plan
 }
 private async upload(file:File,name:string){
  this.report("Sending "+name);
  const {id}=await (await this.api("drive",{method:"POST",headers:{"Content-Type":"application/json"},
    body:JSON.stringify({action:"sync-upload",name,size:file.size,folder:this.folder})})).json();
  for(let i=0;i<file.size;i+=chunk){
   await this.api("drive/"+id+"/"+i/chunk,{method:"POST",body:file.slice(i,i+chunk)})
  }
 }
 private async download(doc:Doc,name:string){
  this.report("Receiving "+name);
  // Check the grant and fetch the first part before creating anything on disk.
  const first=await this.part(doc,0);
  try{await this.dir.getFileHandle(name);throw Error(changed)}
  catch(e){if(!(e instanceof DOMException&&e.name==="NotFoundError"))throw e}
  this.check();
  const handle=await this.dir.getFileHandle(name,{create:true});
  const initial=await handle.getFile();
  if(initial.size)throw Error(changed);
  const sink=await handle.createWritable();
  try{
   for(let i=0;i<doc.size;i+=chunk){
    this.check();
    await sink.write(i===0?first:await this.part(doc,i))
   }
   const current=await handle.getFile();
   if(current.size||current.lastModified!==initial.lastModified)throw Error(changed);
   this.check();await sink.close()
  }catch(e){await sink.abort().catch(()=>{});throw e}
 }
 async apply(plan:Plan){
  const folder=await this.remote();
  for(const c of plan.copies){
   this.check();
   if(c.file){
    // Re-open the exact previewed file. Never substitute a newly created file.
    const file=await (await this.dir.getFileHandle(c.file.name)).getFile();
    if(file.lastModified!==c.file.lastModified||file.size!==c.file.size)throw Error(changed);
    await this.upload(c.file,c.name)
   }else if(c.doc){
    if(!folder.files.some(d=>d.id===c.doc!.id&&!d.trash&&d.name===c.doc!.name&&d.size===c.doc!.size))throw Error(changed);
    await this.download(c.doc,c.name)
   }
  }
  return plan.copies.length
 }
 async keepBoth(c:Copy){
  const suffix=(name:string,side:string)=>name.replace(/(\.[^.]+)$/," ("+side+" "+Date.now()+")$1");
  const a=suffix(c.file!.name,"device"),b=suffix(c.doc!.name,"hub");
  if(!allowed(a)||!allowed(b))throw Error("Shorten the filename before saving both versions.");
  return this.apply({copies:[{name:a,file:c.file},{name:b,doc:c.doc}],conflicts:[],blocked:[],same:0})
 }
}
