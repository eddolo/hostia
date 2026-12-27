import React,{useState,useEffect,useRef} from "react";
import {ChevronLeft,ChevronRight,X} from "lucide-react";
import type {Doc,Props} from "./Drive";
import {fmt} from "./Drive";
const chunk=1048576;
export async function blob(request:Props["request"],photo:Doc,signal:AbortSignal){
 const parts:Blob[]=[];
 for(let pos=0;pos<photo.size;pos+=chunk){
   const part=await (await request("drive/"+photo.id+"/"+pos/chunk,{signal})).blob();
   if(part.size!==Math.min(chunk,photo.size-pos))throw Error("Incomplete photo");
   parts.push(part)
 }
 return new Blob(parts,{type:/\.png$/i.test(photo.name)?"image/png":/\.webp$/i.test(photo.name)?"image/webp":"image/jpeg"})
}
// Keep large originals out of memory until a thumbnail has a decoder slot.
const lanes=[Promise.resolve(),Promise.resolve(),Promise.resolve()];
let slot=0;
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
   async function render(){
     if(controller.signal.aborted)return;
     try{await load()}catch{if(!controller.signal.aborted)fail(true)}
   }
   if(full)render();
   else{
     const i=slot++%lanes.length;
     lanes[i]=lanes[i].then(render);
   }
   return ()=>{controller.abort();if(ref)URL.revokeObjectURL(ref)}
 },[file.id,full]);
 return error?<span>Preview unavailable</span>:url?<img alt={file.name} src={url} onError={()=>fail(true)}/>:<span>Loading…</span>
}

type Options={items:Doc[],request:Props["request"]};
function Thumbnail({file,request,open}:{file:Doc,request:Props["request"],open:()=>void}){
 const ref=useRef<HTMLButtonElement>(null);
 const [near,set]=useState(false);
 useEffect(()=>{
   if(!("IntersectionObserver" in window)){set(true);return}
   const observer=new IntersectionObserver(([entry])=>set(entry.isIntersecting),{rootMargin:"160px"});
   observer.observe(ref.current!);
   return ()=>observer.disconnect()
 },[]);
 return <button ref={ref} aria-label={file.name} onClick={open}>
   <span className="thumb">{near&&<Picture file={file} request={request}/>}</span><small>{file.name}</small>
 </button>
}
function Viewer({items,index,request,select,close}:Options&{index:number,select:(id:number)=>void,close:()=>void}){
 const modal=useRef<HTMLDialogElement>(null),touch=useRef<{x:number,y:number}|null>(null);
 React.useLayoutEffect(()=>{
   const dlg=modal.current!;
   dlg.showModal();
   const focus=document.activeElement;
   return ()=>{dlg.close();if(focus instanceof HTMLElement)focus.focus({preventScroll:true})}
 },[]);
 const file=items[index];
 function move(delta:number){if(items[index+delta])select(items[index+delta].id)}
 return <dialog className="preview" ref={modal} aria-label="Photo viewer" onCancel={close}
  onKeyDown={e=>{
    if(e.key==="ArrowLeft"||e.key==="ArrowRight"){
      e.preventDefault();move(e.key==="ArrowLeft"?-1:1)
    }
  }}>
   <section><button onClick={close}><X size={16}/>Close photo</button>
    <span>{index+1} of {items.length}</span></section>
   <div className="fullPhoto" onTouchStart={e=>{
      const t=e.touches[0];touch.current=e.touches.length===1?{x:t.clientX,y:t.clientY}:null
    }} onTouchEnd={e=>{
      const t=e.changedTouches[0],from=touch.current;touch.current=null;
      if(!from||!t)return;
      const dx=t.clientX-from.x;
      if(Math.abs(dx)>60&&Math.abs(dx)>Math.abs(t.clientY-from.y)*2)move(dx<0?1:-1)
    }}>
    <Picture key={file.id} file={file} request={request} full/>
   </div>
   <section>
    <button aria-label="Previous photo" disabled={!index} onClick={()=>move(-1)}><ChevronLeft/></button>
    <div aria-live="polite"><strong>{file.name}</strong><small>{fmt(file.size)} · {file.author}</small></div>
    <button aria-label="Next photo" disabled={index===items.length-1} onClick={()=>move(1)}><ChevronRight/></button>
   </section>
 </dialog>
}
export function Gallery({items,request}:Options){
 const [query,search]=useState(""),[order,sort]=useState("new"),[selected,select]=useState<number>();
 const list=items.filter(item=>item.name.toLowerCase().includes(query.trim().toLowerCase()));
 if(order==="old")list.reverse();
 if(order==="name")list.sort((a,b)=>a.name.localeCompare(b.name,undefined,{numeric:true}));
 if(order==="size")list.sort((a,b)=>b.size-a.size);
 const index=list.findIndex(f=>f.id===selected);
 useEffect(()=>{if(index<0)select(undefined)},[index]);
 if(!items.length)return <p>No supported photos yet.</p>;
 return <>
  <section className="photoSort">
   <input type="search" aria-label="Find photos" placeholder="Find photos by name" value={query} onChange={e=>search(e.target.value)}/>
   <select aria-label="Sort photos" value={order} onChange={e=>sort(e.target.value)}>
    <option value="new">Newest added</option><option value="old">Oldest added</option>
    <option value="name">Filename</option><option value="size">Largest first</option>
   </select>
   <small>{list.length} {list.length===1?"photo":"photos"}</small>
  </section>
  {!list.length&&<p>No matches. Try another filename.</p>}
  <div className="gallery">{list.map(file=><Thumbnail key={file.id} file={file} request={request} open={()=>select(file.id)}/>)}</div>
  {index>=0&&<Viewer request={request} items={list} index={index} select={select} close={()=>select(undefined)}/>}
 </>
}
