import React,{useEffect,useState,useRef} from "react";
import type {Props} from "./Drive";

type ImageSource=HTMLVideoElement|ImageBitmap;
function capture(image:ImageSource){
 const w=image instanceof HTMLVideoElement?image.videoWidth:image.width;
 const h=image instanceof HTMLVideoElement?image.videoHeight:image.height;
 if(!w||!h)throw Error();
 const c=document.createElement("canvas");c.width=800;c.height=450;
 const ratio=Math.max(800/w,450/h);
 const ctx=c.getContext("2d")!;
 ctx.fillStyle="#101b24";ctx.fillRect(0,0,800,450);
 ctx.drawImage(image,(800-w*ratio)/2,(450-h*ratio)/2,w*ratio,h*ratio);
 return c
}

export function Cover({video,path,request,title,existing,onSave}:{video:React.RefObject<HTMLVideoElement|null>,path:string,request:Props["request"],title:string,existing:boolean,onSave:(image?:Blob)=>void}){
 const [base,set]=useState<HTMLCanvasElement>(),[label,write]=useState(title.slice(0,70)),[overlay,include]=useState(true);
 const [busy,wait]=useState(false),[error,warn]=useState(""),[saved,tell]=useState("");
 const canvas=useRef<HTMLCanvasElement>(null);
 useEffect(()=>{
   if(!base||!canvas.current)return;
   const ctx=canvas.current.getContext("2d")!;
   ctx.drawImage(base,0,0);
   if(!overlay||!label.trim())return;
   const fade=ctx.createLinearGradient(0,220,0,450);
   fade.addColorStop(0,"transparent");fade.addColorStop(1,"#000e");
   ctx.fillStyle=fade;ctx.fillRect(0,220,800,230);
   ctx.fillStyle="white";ctx.font="bold 49px sans-serif";ctx.textAlign="center";
   const text=label.trim();
   if(ctx.measureText(text).width<720){ctx.fillText(text,400,403,720);return}
   const words=text.split(" ");
   let i=1;
   while(i<words.length-1&&words.slice(0,i).join(" ").length<text.length/2)i++;
   if(words.length===1){ctx.fillText(text,400,403,720);return}
   ctx.fillText(words.slice(0,i).join(" "),400,348,720);ctx.fillText(words.slice(i).join(" "),400,405,720)
 },[base,label,overlay]);
 async function pick(file?:File){
   warn("");tell("");wait(true);
   const v=video.current!;v.pause();
   try{
     if(!file){if(v.readyState<2||v.seeking)throw Error();set(capture(v));return}
     if(!["image/jpeg","image/png","image/webp"].includes(file.type)||file.size>8*1048576)throw Error();
     const image=await createImageBitmap(file);
     try{set(capture(image))}finally{image.close()}
   }catch{warn(file?"Choose a readable JPEG, PNG or WebP up to 8 MiB.":"Pause on a visible frame and try again, or choose an image.")}
   finally{wait(false)}
 }
 async function save(remove=false){
   wait(true);warn("");tell("");
   try{
     const result=remove?undefined:await new Promise<Blob>((ok,no)=>canvas.current!.toBlob(b=>b?ok(b):no(Error("Could not create a cover.")),"image/jpeg",.82));
     if(result&&result.size>262144)throw Error("This frame is too detailed. Choose a different image.");
     await request(path,{method:"POST",body:result??new Uint8Array()});
     set(undefined);onSave(result);tell(remove?"Title cover restored.":"Cover saved.")
   }catch(e){warn(e instanceof Error?e.message:"Unable to save cover.")}
   finally{wait(false)}
 }
 return <div className="coverEdit">
  <div className="cineBar"><button disabled={busy} onClick={()=>pick()}>Use current frame</button>
  <label className="pick">Choose image<input aria-label="Choose cover image" disabled={busy} type="file" accept="image/jpeg,image/png,image/webp" onChange={e=>{const f=e.target.files?.[0];e.target.value="";if(f)pick(f)}}/></label>
  {existing&&!base&&<button disabled={busy} onClick={()=>{if(confirm("Remove this cover for everyone who can watch this video?"))save(true)}}>Remove cover</button>}</div>
  {base&&<><canvas ref={canvas} aria-label="Cover preview" width={800} height={450}/>
   <label><input type="checkbox" checked={overlay} onChange={e=>include(e.target.checked)}/> Show title on cover</label>
   {overlay&&<input aria-label="Cover title" value={label} maxLength={70} onChange={e=>write(e.target.value)}/>}
   <p>Everyone with access to this video will see the saved cover.</p>
   <div className="cineBar"><button disabled={busy} onClick={()=>save()}>Save cover</button><button disabled={busy} onClick={()=>{set(undefined);warn("")}}>Cancel</button></div></>}
  {error&&<p role="alert">{error}</p>}{saved&&<p role="status">{saved}</p>}
 </div>
}
