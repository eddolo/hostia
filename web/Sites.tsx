import React,{useState,useEffect,useRef} from "react";
import {Globe,Upload,RefreshCw,X} from "lucide-react";
import "./sites.css";

type Site={id:number,title:string,revision:number,published:boolean,live:number|null,draft:number|null,draft_scripts:boolean,live_scripts:boolean};
type Props={owner:boolean,url:string,request:(path:string,init?:RequestInit)=>Promise<Response>};
type Action="disable"|"publish"|"hide"|"restore"|"delete";
const labels={disable:"Disable scripts",publish:"Publish draft",hide:"Unpublish",restore:"Republish",delete:"Delete site"};
const sample=`<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<title>Focus timer</title><style>
body{background:#113739;color:#f3fff9;font:16px system-ui;display:grid;place-items:center;margin:0;min-height:100vh;text-align:center}
h1{font-size:14px;letter-spacing:3px;color:#95e4c6}output{display:block;font-size:clamp(52px,16vw,96px);font-variant-numeric:tabular-nums;margin:12px}
button{background:#9cebc9;border:0;color:#113739;font:bold 16px system-ui;padding:12px 22px;border-radius:30px;cursor:pointer;margin:4px}
</style><main><h1>FOCUS TIMER</h1><output>25:00</output><button id="go">Start</button><button id="reset">Reset</button></main>
<script>
const out=document.querySelector("output"),go=document.querySelector("#go");
let left=1500000,end=0;
function draw(){
 if(end)left=Math.max(0,end-Date.now());
 if(!left)end=0;
 let n=Math.ceil(left/1000);
 out.textContent=String(Math.floor(n/60)).padStart(2,"0")+":"+String(n%60).padStart(2,"0");
 go.textContent=end?"Pause":"Start";
}
go.onclick=()=>{draw();end=end?0:Date.now()+(left||1500000);draw()};
document.querySelector("#reset").onclick=()=>{end=0;left=1500000;draw()};
setInterval(draw,250);
</script></html>`;

function Viewer({url,title,html,allowed,close}:{url:string,title:string,html:string,allowed:boolean,close:()=>void}){
 const [active,enable]=useState(false);
 const ref=useRef<HTMLIFrameElement>(null);
 const [status,set]=useState("Opening…");
 useEffect(()=>{
   const frame=ref.current!;
   const timer=setTimeout(()=>set("Preview unavailable. Close and reopen in a current browser."),8000);
   function ready(e:MessageEvent){
     if(e.source!==frame.contentWindow||e.origin!=="null"||e.data!=="hostia-frame-ready"||!e.ports[0])return;
     window.removeEventListener("message",ready);
     clearTimeout(timer);
     e.ports[0].postMessage(html);
     e.ports[0].close();
     set("");
   }
   window.addEventListener("message",ready);
   frame.src=url+"/site-frame?mode="+(active?"interactive":"static");
   return ()=>{clearTimeout(timer);window.removeEventListener("message",ready)};
 },[active,url,html]);
 return <div className="siteViewer">
   <section><h3>{title}</h3><button onClick={close}><X size={16}/>Close site</button></section>
   <p>Hosted content · Keep passwords and hub credentials out of this page.</p>
   {active?<p>Scripts running for this visit.</p>:allowed?<div className="group"><button disabled={!!status} onClick={()=>{set("Opening…");enable(true)}}>Run scripts</button><small>Only for a site you trust. This restarts the page.</small></div>:<p>Scripts off</p>}
   {status&&<p role="status">{status}</p>}
   <iframe key={String(active)} ref={ref} sandbox="allow-scripts" title={title} referrerPolicy="no-referrer"/>
 </div>
}

export function Sites({owner,url,request}:Props){
 const [rows,list]=useState<Site[]>([]),[busy,wait]=useState(false),[error,warn]=useState(""),[note,tell]=useState("");
 const [view,open]=useState<{title:string,html:string,allowed:boolean}>(),[edit,choose]=useState<Site>();
 const [title,name]=useState(""),[file,pick]=useState<File>(),[confirm,ask]=useState<{site:Site,action:Action}>();
 const [scripts,allow]=useState(false);
 const input=useRef<HTMLInputElement>(null);
 function clear(){allow(false);choose(undefined);pick(undefined);name("");if(input.current)input.current.value=""}
 async function load(){list(await (await request("sites")).json());ask(undefined)}
 async function run(fn:()=>Promise<void>){
   if(busy)return;
   wait(true);warn("");tell("");
   try{await fn()}catch(e){warn(e instanceof Error?e.message:"Check the hub connection.")}
   finally{wait(false)}
 }
 useEffect(()=>{run(load)},[]);
 function upload(){
   if(!file)return;
   run(async()=>{
     if(!file.size||file.size>2097152||!/[.]html?$/i.test(file.name))throw Error("Choose one .html or .htm file up to 2 MiB.");
     const query=edit?"id="+edit.id+"&revision="+edit.revision:"title="+encodeURIComponent(title.trim());
     await request("sites/upload?"+query+"&scripts="+scripts,{method:"POST",body:file,headers:{"Content-Type":"application/octet-stream"}});
     clear();tell("Draft saved. Preview the page before publishing.");await load();
   });
 }
 function read(site:Site,version:string){
   run(async()=>{
     const response=await request("sites/"+site.id+"/"+version);
     const allowed=response.headers.get("x-hostia-scripts")==="allowed";
     const html=await response.text();
     open({html,allowed,title:site.title+(version==="draft"?" · Draft":"")});
   });
 }
 function apply(site:Site,action:Action){
   run(async()=>{
     await request("sites/edit",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({id:site.id,revision:site.revision,action})});
     ask(undefined);tell(action==="disable"?"Scripts disabled for new opens.":action==="delete"?"Site deleted.":action==="hide"?"Site unpublished.":"Published to signed-in hub users.");await load();
   });
 }
 if(view)return <Viewer {...view} url={url} close={()=>{open(undefined);tell("");run(load)}}/>;
 return <fieldset className="sites" disabled={busy}>
   <section><h3><Globe size={18}/>Sites</h3><button onClick={()=>{clear();run(load)}}><RefreshCw size={15}/>Refresh sites</button></section>
   <p>{owner?"Publish self-contained HTML pages and browser apps to everyone signed in. Drafts are private to the owner.":"Open a page published by the hub owner. Only open sites you trust."}</p>
   {owner&&<div className="siteEditor">
     <h3>{edit?"Update "+edit.title:"New site"}</h3>
     <p>One UTF-8 HTML file up to 2 MiB. Include styles, scripts and images in the file. Use only content you trust.</p>
     <form onSubmit={e=>{e.preventDefault();upload()}}>
       {!edit&&<label>Site name<input required value={title} maxLength={60} onChange={e=>name(e.target.value)}/></label>}
       <label>HTML document<input ref={input} type="file" accept=".html,.htm" onChange={e=>{allow(false);pick(e.target.files?.[0])}}/></label>
       {file&&<><p>{file.name} · {Math.ceil(file.size/1024)} KiB</p>
       <label className="scriptChoice"><input type="checkbox" checked={scripts} onChange={e=>allow(e.target.checked)}/>Allow scripts for this draft</label>
       <small>Only for trusted code. The example timer needs scripts. Viewers decide each time they open the page.</small></>}
       <div className="group">
         <button className="primary" disabled={!file||(!edit&&!title.trim())}><Upload size={15}/>{edit?.draft?"Replace draft":"Save draft"}</button>
         {edit?<button type="button" onClick={clear}>Cancel update</button>:<button type="button" onClick={()=>{clear();name("Focus timer");pick(new File([sample],"focus.html",{type:"text/html"}))}}>Use example</button>}
       </div>
     </form>
     {edit&&<p>Saving replaces any previous draft. The published page stays unchanged.</p>}
   </div>}
   {busy&&<p role="status">Working…</p>}{error&&<p role="alert">{error}</p>}{note&&<p role="status">{note}</p>}
   {!rows.length&&!busy&&!error&&<p className="empty">{owner?"No sites yet. Try the example timer.":"No sites published yet."}</p>}
   {rows.map(s=><div className="siteItem" key={s.id}>
    <section><h3>{s.title}</h3><span>{s.published?"Published":s.live?"Unpublished":"Private draft"}{s.live&&s.draft?" · Private draft ready":""}</span></section>
    <p>{s.live?("Saved page · "+(s.live_scripts?"Scripts optional":"Scripts off")):""}{s.live&&s.draft?" / ":""}{s.draft?("Draft · "+(s.draft_scripts?"Scripts optional":"Scripts off")):""}</p>
    <div className="group">
     {s.live&&<button onClick={()=>read(s,"live")}>{s.published?"Open site":"Preview saved site"}</button>}
     {s.draft&&<button onClick={()=>read(s,"draft")}>Preview draft</button>}
     {owner&&!edit&&<>
      {s.draft&&<button className="primary" onClick={()=>ask({site:s,action:"publish"})}>Publish draft</button>}
      <button onClick={()=>{clear();choose(s);ask(undefined);input.current?.focus()}}>Upload update</button>
      {s.live_scripts&&<button onClick={()=>ask({site:s,action:"disable"})}>Disable scripts</button>}
      {s.live&&<button onClick={()=>ask({site:s,action:s.published?"hide":"restore"})}>{s.published?"Unpublish":"Republish"}</button>}
      <button onClick={()=>ask({site:s,action:"delete"})}>Delete site</button>
     </>}
    </div>
    {confirm?.site.id===s.id&&<div className="siteConfirm">
      <strong>{s.title} · {labels[confirm.action]}</strong>
      <p>{confirm.action==="disable"?"Turn off scripts on the saved page for future opens? Open copies and drafts are unchanged.":confirm.action==="delete"?"Permanently delete the saved site and any draft?":confirm.action==="hide"?"Prevent new opens? Already loaded copies may remain visible.":confirm.action==="restore"?"Share the saved version again? Any draft stays private.":"Publish this draft to all signed-in users? It replaces the saved version. "+(s.draft_scripts?"Viewers can run scripts.":"Scripts will be off.")}</p>
      <div className="group"><button onClick={()=>ask(undefined)}>Cancel</button><button onClick={()=>apply(s,confirm.action)}>Confirm {labels[confirm.action].toLowerCase()}</button></div>
    </div>}
   </div>)}
 </fieldset>
}
