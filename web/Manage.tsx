import type {GuestActivity} from "./Sharing";
import {Activity,MonitorSmartphone,Radio,WifiOff} from "lucide-react";
import {Resources} from "./Resources";
import {HubCheck} from "./HubCheck";
import {Timers,useActivity} from "./Timers";
import {Photos} from "./Photos";
import {Cinema,History} from "./Cinema";
import "./home.css";
import {Music2,Clapperboard,Images,House,LogOut,LayoutGrid,SlidersHorizontal,ChevronRight,PlayCircle,Files} from "lucide-react";
import {Drive} from "./Drive";
import {Passwords} from "./Passwords";
import {Factor} from "./Factor";
import {Security} from "./Security";
import {Sites} from "./Sites";
import "./sites.css";
import {Internet} from "./Internet";
import {TunnelLive,type TunnelProvider} from "./Tunnel";
import {Visibility} from "./Nearby";
import {TVRequests} from "./TVRequests";
import {Devices} from "./Devices";
import {Chat} from "./Chat";
import {Startup,Reminder,startScreen} from "./Startup";
import {Updates} from "./Updates";
import {Backups} from "./Backups";
import React,{useState,useEffect} from 'react';
import {FolderOpen,MessagesSquare,Users,Wifi,Database,Globe,Route,PanelsTopLeft,ShieldCheck,Download,Trash2,Upload,RefreshCw,Link2} from 'lucide-react';
import './manage.css';

type Person={user:string,role:string,enabled:boolean};
type Item={id:number,name:string,author:string,size:number};
type Guest={ip:string,viewer:boolean};
type Library={incoming:number,locked:boolean,files:Item[],users:Person[],used:number,quota:number,adapters:string[],network:null|{paused:boolean,vpn:boolean,tunnel?:TunnelProvider,guests:Guest[],persistent:boolean,behind_router:boolean,forwarding:null|{router:string,seconds:number,failed:boolean,renewals:number},guest:string|null,bind:string,remaining:number|null,pairing:boolean,url:string,fingerprint:string}};
const size=(n:number)=>n<1024?n+" B":n<1048576?(n/1024).toFixed(1)+" KiB":(n/1048576).toFixed(2)+" MiB";
const apps=[
 {title:"Cinema",icon:Clapperboard,caption:"Movies, series & music",color:"plum"},
 {title:"Drive",icon:FolderOpen,caption:"Your folders",color:"ocean"},
 {title:"Photos",icon:Images,caption:"Photo library",color:"coral"},
 {title:"Chat",icon:MessagesSquare,caption:"Conversations",color:"mint"},
 {title:"Sites",icon:PanelsTopLeft,caption:"Published pages",color:"indigo"},
 {title:"Files",icon:Files,caption:"Shared with everyone",color:"amber"}
];
const controls=["People","Connect","Network","Internet","Backups","Settings"];
function SharingSummary({on,paused,activity,tunnel}:{on:boolean,paused:boolean,activity?:GuestActivity,tunnel?:TunnelProvider}){
 const saved=activity?.rememberedDevices,recent=activity?.recentSessions;
 const Signal=on&&!paused?Radio:WifiOff;
 return <div className="sharingSummary" role="group" aria-label="Sharing and devices">
  <div><b><Signal size={17} aria-hidden/>{tunnel?paused?"Tunnel paused":"Temporary tunnel":paused?"Sharing paused":on?"Sharing on":"Sharing off"}</b>
   <p>{paused?"Guest access is suspended.":tunnel?"Viewer access via "+(tunnel==="cloudflare"?"Cloudflare":"ngrok")+".":on?"Listening for guest connections.":"Only this device can access the hub."}</p></div>
  {on&&!paused&&<div><b><Activity size={17} aria-hidden/>Guest activity</b>
   <p>{recent==null?"Activity unavailable":!recent?"No requests in the last 15 seconds.":"Requests from "+recent+(recent===1?" session":" sessions")+" in the last 15 seconds."}</p></div>}
  <div><b><MonitorSmartphone size={17} aria-hidden/>{tunnel?"Temporary pairing":"Remembered devices"}</b>
   <p>{tunnel?"Approvals end when the tunnel stops.":saved==null?"Count unavailable":saved===0?"None saved across restarts.":(saved===1?"1 saved approval":saved+" saved approvals")+(on?".":" · Start sharing at the same address to reconnect.")}</p></div>
 </div>
}
export function Manage({resume,rememberPage,changed,logout,name,overview,url,user,role,auth,onNetwork,guestActivity,sharingOn,sharingId,sharingPaused,platform,version,arch,installed}:{resume?:string,rememberPage:(page:string)=>void,changed:()=>void,version:string,arch:string,installed?:boolean,logout:()=>void,name:string,overview:React.ReactNode,platform:string,user:string,url:string,role:string,auth:()=>Record<string,string>,onNetwork:()=>void,guestActivity?:GuestActivity,sharingOn:boolean,sharingId:string|null,sharingPaused:boolean}){
 const cinemaQueue=React.useRef(Promise.resolve());
 const history=React.useRef<History>(new Map());
 const owner=role==="owner";
 const [deleting,ask]=useState<number|null>(null);
 const [tvSetup,setTvSetup]=useState(false);
 const [path,choose]=useState(""),[ready,advance]=useState(false);
 const [sending,transfer]=useState("");
 const localOwner=owner&&url.startsWith("http:");
 const [page,select]=useState(()=>resume??startScreen(localOwner)),[lib,set]=useState<Library>(),[busy,wait]=useState(false);
 const [error,fail]=useState(""),[notice,tell]=useState(""),[ip,address]=useState("");
 const locked=owner&&lib?.locked;
 const paused=localOwner&&!!(sharingPaused||lib?.network?.paused);
 const wizard=page==="Connect"&&!locked&&!paused;
 const tunnel=lib?.network?.tunnel;
 const viewerRequired=tvSetup||path==="Tunnel";
 const count=lib?.users.filter(u=>u.enabled&&(!viewerRequired||u.role==="viewer")).length??0;
 const step=lib?.network?(tvSetup&&lib.network.pairing&&!count?2:4):!path?1:!ready||!count?2:3;
 const tab=locked&&["Connect","Network","Internet"].includes(page)?"Security":paused&&page==="Connect"?"Network":!wizard?page:step===4?"Network":step===3?path:step===2?"People":"Connect";
 async function request(path:string,init:RequestInit={}){
   const timeout=path==="tunnel/install"?180000:path==="tunnel"&&init.method==="POST"?75000:init.signal?10000:30000;
   const r=await fetch(url+"/api/"+path,{...init,headers:{...auth(),...init.headers},signal:path==="cinema/folder"?init.signal:init.signal?AbortSignal.any([init.signal,AbortSignal.timeout(timeout)]):AbortSignal.timeout(timeout)});
   if(!r.ok)throw Error(r.status===413?"This file exceeds 8 MiB.":await r.text()||"Unable to complete request.");
   return r;
 }
 useActivity(request);
 const loading=React.useRef(0);
 async function load(){
   const generation=++loading.current;
   const data:Library=await (await request("library")).json();
   if(generation!==loading.current)return;
   set(data);
   if(localOwner&&((data.network?.fingerprint??null)!==(sharingId??null)||!!data.network?.paused!==!!sharingPaused))onNetwork();
 }
 async function run(fn:()=>Promise<void>,message=""){
   if(busy)return;
   wait(true);fail("");tell("");
   try{await fn();tell(message)}catch(e){fail(e instanceof Error?e.message:"Check the connection.")}
   finally{wait(false)}
 }
 useEffect(()=>{run(load)},[]);
 useEffect(()=>{
   if(localOwner&&lib){
     if(sharingPaused)tell("");
     void load().catch(()=>fail("Refresh the list to check sharing status."));
   }
 },[sharingId,sharingPaused]);
 useEffect(()=>{
   if(!lib?.network||busy)return;
   const id=setInterval(()=>load().catch(()=>fail("Sharing status may be stale. Refresh the list or check the hub.")),10000);
   return ()=>clearInterval(id)
 },[lib?.network?.fingerprint,busy,sharingId,sharingPaused]);
 async function stopDirect(){
   if(busy)return;
   wait(true);fail("");tell("");
   try{
     const r=await request("network",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({ip:null})});
     if(tunnel)tell("Tunnel stopped. Viewer sessions and approvals have ended.");
     else if(r.status===202)fail("Listener stopped. Router cleanup unconfirmed. Inspect TCP 47834 and remove the Hostia rule if present.");
     else tell(lib?.network?.vpn?"VPN sharing stopped. Your VPN connection is unchanged.":"Direct access stopped. Verify the router and remove any manual rules.");
     await load();
   }catch{tell("");fail(tunnel?"Couldn’t confirm the tunnel stopped. Refresh to check sharing status.":"Refresh to check sharing status and inspect the router for TCP 47834.")}
   finally{wait(false)}
 }
 function save(path:string,data:unknown,message:string,form?:HTMLFormElement){
   run(async()=>{
     await request(path,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(data)});
     form?.reset();await load();
   },message);
 }
 function download(item:Item){
   run(async()=>{
     const blob=await (await request("files/"+item.id)).blob();
     const link=document.createElement("a");
     link.href=URL.createObjectURL(blob);link.download=item.name;link.click();
     setTimeout(()=>URL.revokeObjectURL(link.href),30000)
   });
 }
 const [menu,expand]=useState(false);
 const [unfinished,countFilms]=useState(0);
 useEffect(()=>{
   if(page!=="Home")return;
   let alive=true;
   countFilms(0);
   cinemaQueue.current.then(()=>request("cinema/progress")).then(r=>r.json()).then(rows=>{if(alive)countFilms(rows.length)}).catch(()=>{});
   return ()=>{alive=false}
 },[page]);
 const [destination,locate]=useState(0);
 const [query,searchApps]=useState("");
 const trigger=React.useRef<HTMLButtonElement>(null);
 const term=query.trim().toLowerCase();
 const matches=[...apps,{title:"Music",icon:Music2,caption:"Songs, artists, albums and playlists"}]
   .filter(app=>(app.title+" "+app.caption).toLowerCase().includes(term))
   .sort((a,b)=>Number(b.title.toLowerCase().startsWith(term))-Number(a.title.toLowerCase().startsWith(term)));
 function closePicker(){expand(false);trigger.current?.focus()}
 function go(t:string,tv=false,folder=0){
   if(busy)return;
   locate(folder);setTvSetup(tv);ask(null);choose(tv?"Network":"");advance(false);expand(false);select(t);rememberPage(t);run(load);
   window.scrollTo(0,0)
 }
 const home=page==="Home",admin=owner&&(controls.includes(page)||page==="Control Centre");
 return <div className={"manage shell"+(home?" landing":"")} onKeyDown={e=>{if(e.key==="Escape"&&menu){e.preventDefault();closePicker()}}}>
 <div className="identity"><div><small>{home?(owner?"YOUR HUB":"CONNECTED TO"):name}</small><h1>{home?name:page}</h1></div><div className="userBadge"><span>{user} · {role}</span><button onClick={logout}><LogOut size={15}/>Sign out</button></div></div>
 {owner&&!paused&&lib&&!tunnel&&<TVRequests request={request}/>}
 {localOwner&&<Reminder version={version} platform={platform} open={()=>go("Settings")}/>}
 <div className="switcher">
 <nav aria-label="Hub navigation">
 <button disabled={busy} aria-pressed={home&&!menu} onClick={()=>go("Home")}><House size={18}/>Home</button>
 <button ref={trigger} aria-expanded={menu} aria-controls="appMenu" onClick={()=>{searchApps("");expand(!menu)}}><LayoutGrid size={18}/>Apps</button>
 <button disabled={busy} aria-pressed={page==="Security"} onClick={()=>go("Security")}><ShieldCheck size={18}/>Security</button>
 {owner&&<button disabled={busy} aria-pressed={admin} onClick={()=>go("Control Centre")}><SlidersHorizontal size={18}/>Control Centre</button>}
 </nav>
 <div hidden={!menu} id="appMenu">{menu&&<>
  <input type="search" autoFocus={window.matchMedia("(hover: hover)").matches} aria-label="Find an app" placeholder="Find an app" value={query} onChange={e=>searchApps(e.currentTarget.value)}
    onKeyDown={e=>{if(e.key==="Enter"&&!e.nativeEvent.isComposing&&matches.length){e.preventDefault();go(matches[0].title)}}}/>
  {!matches.length&&<p role="status">No matching apps. Try a different name.</p>}
  <div className="quickApps">{matches.map(({title,icon:Icon})=><button disabled={busy} key={title} onClick={()=>go(title)} aria-pressed={page===title}><Icon size={17}/>{title}</button>)}</div></>}</div>
 </div>
 {paused&&<p className="pausedNotice">Guest access is paused. Pairings and signed-in sessions remain until they expire. Cast and discovery have ended. Use Resume sharing at the top to let guests reconnect.</p>}
 {home&&!menu&&<>
 <div className="homeIntro"><h2>Welcome, {user}</h2><p>{role==="viewer"?"Browse what’s shared with you.":"Choose an app to get started."}</p></div>
 {localOwner&&lib&&!locked&&<div className="deviceStart">
   <SharingSummary on={sharingOn} paused={sharingPaused} activity={guestActivity} tunnel={tunnel}/>
   {!paused&&<div className="sharingActions">
    <button disabled={busy} onClick={()=>go(lib.network?.guest?"Internet":"Network")}>Sharing settings</button>
    {!tunnel&&<button disabled={busy} onClick={()=>go("Connect",true)}>Set up TV</button>}
    <button disabled={busy} onClick={()=>go("Connect")}>Phone or browser</button>
   </div>}
 </div>}
 <div className="launchGrid">{apps.map(({title,icon:Icon,caption,color})=><button key={title} className={color} aria-label={title} disabled={busy} onClick={()=>go(title)}>
 <span><Icon size={27}/></span><div>{title}<p>{caption}</p></div><ChevronRight size={16}/></button>)}</div>
 {!!lib?.incoming&&<button className="continueRow" disabled={busy} onClick={()=>go("Drive")}><Download size={20}/>{lib.incoming===1?"1 file transfer waiting":lib.incoming+" file transfers waiting"}<ChevronRight size={16}/></button>}
 {unfinished>0&&<button className="continueRow" disabled={busy} onClick={()=>go("Cinema")}><PlayCircle size={20}/>Continue watching · {unfinished} in progress<ChevronRight size={16}/></button>}
 {lib&&lib.files.length>0&&<div className="latest"><section><h3>Recently shared</h3><button disabled={busy} onClick={()=>go("Files")}>View all</button></section>
 {lib.files.slice(0,3).map(item=><button key={item.id} disabled={busy} onClick={()=>download(item)} aria-label={"Download "+item.name}><Files size={18}/><div>{item.name}<p>{item.author} · {size(item.size)}</p></div><Download size={16}/></button>)}</div>}
 </>}
 {admin&&<nav className="centre" aria-label="Control Centre">{controls.map((t,i)=>{
   const Icon=[Users,Route,Wifi,Globe,Database,SlidersHorizontal][i];
   return <button key={t} aria-pressed={page===t} disabled={busy||paused&&t==="Connect"||!!locked&&["Connect","Network","Internet"].includes(t)} onClick={()=>go(t)}><Icon size={17}/>{t}</button>
 })}</nav>}
 {owner&&page==="Settings"&&<>{localOwner&&<Startup windows={platform==="windows"} installed={!!installed}/>}<Timers request={request}/><Updates version={version} platform={platform} arch={arch} installed={installed}/></>}
 {page==="Control Centre"&&overview}
 {owner&&url.startsWith("http:")&&page==="Control Centre"&&<><Resources request={request}/><HubCheck key={String(paused)} request={request} go={go} busy={busy}/></>}
 {owner&&lib&&page==="Control Centre"&&!paused&&<details className="firstSteps" open={!lib.files.length&&!lib.users.length}>
 <summary>Get started with Hostia</summary>
 <p>Try Hostia with test data. Keep originals and a separate backup. Sharing starts off.</p>
 <div>{[["Drive","01","Store a private file"],["Security","02","Protect your account"],["Backups","03","Make a backup"],["Connect","04","Invite someone"]].map(([t,n,title])=><button key={t} type="button" disabled={busy||!!locked&&t==="Connect"} onClick={()=>{go(t)}}><small>{n}</small>{title}</button>)}</div>
 </details>}
 {!home&&["Files","People","Network","Internet","Connect"].includes(page)&&<button className="reload" aria-label="Refresh list" disabled={busy} onClick={()=>run(load,"Updated")}><RefreshCw size={16}/></button>}
 {error&&<p role="alert">{error}</p>}{(busy||notice)&&<p role="status">{busy?"Working…":notice}</p>}
 {locked&&<p className="lockBanner">Lockdown is on. Guest sign-ins and sharing are blocked. Open Security to unlock.</p>}
 {lib&&!home&&<fieldset disabled={busy}>
 {tab==="Security"&&<Passwords user={user} owner={owner&&url.startsWith("http:")} request={request} changed={changed}/>}
 {tab==="Security"&&<Factor request={request} user={user}/>}
 {owner&&tab==="Security"&&<Security paused={paused} request={request} reload={load}/>}
 {wizard&&<div className="wizard">
   <div className="wizardTop"><b>{tvSetup&&!tunnel?"TV setup":"Connection setup"}</b><span>Step {step} of 4</span></div>
   <ol>{["Route","Accounts","Sharing","Guests"].map((name,i)=><li key={name} aria-current={step===i+1?"step":undefined} className={step>=i+1?"filled":""}>{name}</li>)}</ol>
   {step===1&&<>
    <h3>Where is your guest?</h3>
    <div className="routes">
      <button onClick={()=>choose("Network")}><Wifi size={20}/><b>Same network</b><span>Use your home or office network. No router forwarding needed.</span></button>
      <button onClick={()=>choose("Internet")}><Globe size={20}/><b>Another network</b><span>Use a public IP and a restricted inbound route. Ask the guest for their public IP first.</span></button>
      <button onClick={()=>choose("VPN")}><ShieldCheck size={20}/><b>Private VPN</b><span>Use the same VPN on both devices. Share with one guest for up to an hour.</span></button>
      {localOwner&&<button onClick={()=>choose("Tunnel")}><Link2 size={20}/><b>Temporary link</b><span>Viewer access for up to one hour. A third-party provider can read the traffic.</span></button>}
    </div>
   </>}
   {step===2&&<>
     <h3>{tvSetup?"Choose a Viewer for the TV":path==="Tunnel"?"Prepare a Viewer account":"Prepare a guest account"}</h3>
     {path==="Tunnel"&&<p>The tunnel provider can read credentials and media. Use a dedicated Viewer with a unique password. Only enabled Viewers can connect.</p>}
     {tvSetup&&<p>Use a dedicated Viewer without two-step login for approval from this dashboard. Save the password privately. You won’t type it on the TV. For a two-step account, sign in manually instead.</p>}
     <p>{count?count+" enabled. Select the account when granting access.":"Add an account below. Use a separate account for each person."} Keep the owner password private.</p>
     <div className="group"><button onClick={()=>{setTvSetup(false);choose("");advance(false)}}>{lib.network?"Show sharing":tvSetup?"Other connections":"Change route"}</button><button className="primary" disabled={!count} onClick={()=>advance(true)}>Continue to sharing</button></div>
   </>}
   {step===3&&<>
     <h3>{path==="Tunnel"?"Set up a temporary link":path==="VPN"?"Set up private VPN sharing":path==="Network"?"Set up local sharing":"Set up direct sharing"}</h3>
     <p>{path==="Tunnel"?"Choose a provider and review the privacy notice below. You’ll pair your guest’s browser or TV after starting.":path==="VPN"?"Use an existing VPN tunnel. Select the hub’s VPN address and enter the guest’s VPN address below.":path==="Network"?"Choose the hub address on the guest’s private network. This guide keeps browser pairing on.":"Enter the guest IP, find the adapter and check the route. Review the duration and permissions before starting."}</p>
     <button onClick={()=>advance(false)}>Back to accounts</button>
   </>}
   {step===4&&(tunnel?<p>Share the address below. Send the pairing code privately and give your guest their Viewer username and password separately.</p>:<>
     <h3>{lib.network?.vpn?"Private VPN":lib.network?.guest?"Direct":"Local"} listener running</h3>
     {tvSetup&&lib.network?.pairing?<div className="pairSteps">
      <h3>Open Hostia Cinema on the TV</h3>
      <p>Enter <strong>{lib.network.url.replace(/^https:\/\//,"")}</strong> on the TV. Compare the entire fingerprint below before continuing.</p>
      <p>Choose <strong>Request access</strong>. Match all six digits with the request at the top of this dashboard, choose a Viewer and access duration, then select <strong>Approve TV</strong>. Deny unexpected requests.</p>
      <p>Empty library? Open Cinema → More and share a media folder with that Viewer.</p>
     </div>:<p>{lib.network?.pairing?"Compare the full fingerprint with your guest over a trusted channel. Then create their invitation in Browser pairing below. Check Guest activity after they sign in.":"Password-only sharing is active. Stop sharing to start again with browser pairing and guest activity."}</p>}
     <p>Stopping sharing disconnects all guests and clears approvals.</p>
   </>)}
 </div>}
 {(tab==="Cinema"||tab==="Music")&&<Cinema network={()=>go("Network")} blocked={paused?"Sharing is paused":!sharingOn?"Home sharing is off":lib?.network?.guest?"Cast needs home sharing":undefined} startMusic={tab==="Music"} rememberPage={rememberPage} exit={()=>go("Home")} queue={cinemaQueue} owner={owner} request={request} url={url} history={history.current} drive={()=>go("Drive")} viewer={role==="viewer"}/>}
 {tab==="Photos"&&<Photos initial={destination} showDrive={id=>go("Drive",false,id)} request={request} user={user} viewer={role==="viewer"}/>}
 {tab==="Drive"&&<Drive initial={destination} showPhotos={id=>go("Photos",false,id)} request={request} user={user} viewer={role==="viewer"}/>}
 {tab==="Sites"&&<Sites url={url} owner={owner} request={request}/>}
 {tab==="Chat"&&<Chat user={user} role={role} request={request}/>}
 {tab==="Files"&&<>
 <section><h3>Shared files</h3><span>{size(lib.used)} of {lib.quota} MiB · Files, Drive and Sites</span></section>
 <progress value={lib.used} max={lib.quota*1048576}/>
 {sending&&<p role="status">Sharing {sending} with everyone… <progress aria-label="Sharing file"/></p>}
 <p>Everyone signed in can download these files. {role==="viewer"?"You have read-only access.":"Uploads are limited to 8 MiB each."}</p>
 <section className="actions">
 {role!=="viewer"&&<label className="pick"><Upload size={16}/>Upload file<input type="file" aria-label="Upload file" onChange={e=>{
    const file=e.target.files?.[0];e.target.value="";
    if(file)run(async()=>{
      if(!file.size||file.size>8388608)throw Error("Select a nonempty file up to 8 MiB.");
      if(lib.files.some(f=>f.name.toLowerCase()===file.name.toLowerCase()))throw Error("A shared file already has this name. Rename your file before uploading.");
      transfer(file.name);
      try{await request("files?name="+encodeURIComponent(file.name),{method:"POST",body:file,headers:{"Content-Type":"application/octet-stream"}});
      await load()}
      catch{throw Error("Could not confirm the upload. Reopen Files and check for the name before retrying. Check the storage limit if it is missing.")}
      finally{transfer("")}
    },"Uploaded "+file.name);
 }}/></label>}
 {owner&&<form key={lib.quota} onSubmit={e=>{e.preventDefault();save("quota",{quota:Number(new FormData(e.currentTarget).get("quota"))},"Storage limit saved")}}>
 <label>Limit (MiB)<input name="quota" type="number" min="1" max="1048576" required defaultValue={lib.quota}/></label><button>Set limit</button></form>}
 </section>
 {!lib.files.length&&<div className="empty">No files shared yet</div>}
 {lib.files.map(f=><section className="row" key={f.id}><div><b>{f.name}</b><p>{size(f.size)} · {f.author}</p></div>
 <div className="group"><button aria-label={"Download "+f.name} onClick={()=>download(f)}><Download size={16}/>Download</button>
 {owner&&(deleting===f.id?<><button onClick={()=>ask(null)}>Cancel</button><button onClick={()=>{ask(null);save("remove/"+f.id,{},"File removed")}}>Delete permanently</button></>:<button aria-label={"Delete "+f.name} onClick={()=>ask(f.id)}><Trash2 size={16}/></button>)}</div></section>)}
 </>}
 {owner&&tab==="People"&&<>
 <h3>Hub accounts</h3><p>Members can post, send direct messages and share files. Viewers can read shared rooms and download files. Only the owner manages accounts, shared Files and the hub limit. Drive folder creators manage their own folders.</p>
 <form className="new" onSubmit={e=>{e.preventDefault();const f=new FormData(e.currentTarget);save("accounts",{...Object.fromEntries(f),enabled:true},"Account created",e.currentTarget)}}>
 <label>Username<input name="user" maxLength={32} required autoComplete="off"/></label>
 <label>Password<input type="password" name="password" minLength={12} maxLength={128} placeholder="12+ characters" required autoComplete="new-password"/></label>
 <label>Role<select name="role"><option value="viewer">Viewer</option>{!(wizard&&viewerRequired)&&<option value="member">Member</option>}</select></label>
 <button className="primary">Add user</button></form>
 {url.startsWith("http:")&&!!lib.users.length&&<Passwords owner={false} user={user} request={request} changed={changed} people={lib.users}/>}
 <p>Changing access signs that user out and clears their browser approvals and pending codes.</p>
 {lib.users.map(u=><section className="row" key={u.user}><div><b>{u.user}</b><p>{u.enabled?"Active":"Disabled"}</p></div>
 <div className="group"><select aria-label={"Role for "+u.user} value={u.role} onChange={e=>save("accounts",{...u,role:e.target.value},"Role updated")}><option value="viewer">Viewer</option><option value="member">Member</option></select>
 <button onClick={()=>save("accounts",{...u,enabled:!u.enabled},"Access updated")}>{u.enabled?"Disable":"Enable"}</button></div></section>)}
 </>}
 {localOwner&&!paused&&(tab==="Internet"||tab==="VPN"||tab==="Tunnel")&&!lib.network&&<Internet key={page+tab} mode={wizard?(tab==="VPN"?"vpn":tab==="Tunnel"?"tunnel":"direct"):undefined} request={request} reload={load} lock={wait} accounts={lib.users.some(u=>u.enabled)} viewers={lib.users.some(u=>u.enabled&&u.role==="viewer")}/>}
 {owner&&tab==="Internet"&&lib.network&&!tunnel&&!lib.network.guest&&<p>Local sharing is {paused?"paused":"running"}. To switch to direct internet, Private VPN or a temporary link, go to Network and stop sharing first. This disconnects guests and clears saved home device approvals.</p>}
 {localOwner&&(tab==="Internet"||tab==="Network")&&lib.network&&tunnel&&<TunnelLive key={lib.network.fingerprint} provider={tunnel} url={lib.network.url} remaining={lib.network.remaining} paused={paused} users={lib.users} request={request} stop={stopDirect}/>}
 {owner&&(tab==="Internet"||tab==="Network")&&!tunnel&&lib.network?.guest&&<>
 <h3>{lib.network.vpn?"Private VPN":"Direct access"} · {lib.network.persistent?"Until stopped":Math.ceil((lib.network.remaining??0)/60)+" min left"}</h3>
 <div className="directNotice">{!paused&&<><p>Listening on {lib.network.bind} for {lib.network.guests.length} guest {lib.network.guests.length===1?"address":"addresses"}. Check Guest activity for authenticated requests from invited browsers.</p>
 <p>Guest address</p><code>{lib.network.url}</code>
 <p>Compare this SHA-256 fingerprint with the guest over a trusted channel before sign-in.</p>
 <code>{lib.network.fingerprint}</code></>}
 <Guests paused={paused} vpn={lib.network.vpn} key={lib.network.fingerprint} list={lib.network.guests} locked={!!lib.network.forwarding}
   change={(action,g)=>save("internet/guests",{action,...g,fingerprint:lib.network?.fingerprint},action==="add"?"Guest address added. Check the source restriction on your firewall.":"Guest access updated. Sessions and browser approvals for this address were cleared.")}/>
 {!lib.network.vpn&&lib.network.behind_router&&lib.network.guests.length===1&&(lib.network.forwarding?
 lib.network.forwarding.failed?<p role="alert">Forwarding renewal failed. The listener is still on. Stop direct access, check TCP 47834 on the router and verify both addresses before starting again.</p>:
 <p role="status">PCP · {lib.network.forwarding.router} · {lib.network.forwarding.seconds>0?Math.ceil(lib.network.forwarding.seconds/60)+" min estimated lease remaining":"Lease time elapsed. Check the router and restart direct access if needed."}{lib.network.persistent&&" · Auto-renewal on · Renewals "+lib.network.forwarding.renewals}</p>:
 !paused&&<Forwarding persistent={lib.network.persistent} key={lib.network.fingerprint} guest={lib.network.guest} bind={lib.network.bind} apply={router=>save("internet/forward",{router,fingerprint:lib.network?.fingerprint,confirm:true,renew:!!lib.network?.persistent},"Router accepted temporary forwarding. Test from the guest’s network.")}/>)}
 <button onClick={stopDirect}>{lib.network.vpn?"Stop VPN sharing":"Stop direct access"}</button>
 {lib.network.vpn?<p>Keep both devices on the same VPN. If the route changes, sharing stops. Stop sharing before disconnecting the VPN or switching guests.</p>:
 <p>{lib.network.persistent?"The listener stays open until you stop it or the hub exits.":"The listener closes automatically."} Remove any forwarding or firewall rule you added.</p>}</div>
 <Devices paused={paused} guests={lib.network.guests.map(g=>g.ip)} key={lib.network.fingerprint+paused} url={lib.network.url} users={lib.users} request={request}/></>}
 {owner&&tab==="Network"&&!tunnel&&!lib.network?.guest&&<>
 <h3>Local network access</h3>
 {lib.network&&<p>Switching to Private VPN or a temporary link disconnects guests and clears approvals. To switch, stop sharing here and choose a method in Internet.</p>}
 {lib.network?<>{!paused&&<><p>Share this address with members and viewers on the same subnet. The owner signs in on this PC only.</p>
 <code>{lib.network.url}</code><p>Before signing in, compare the certificate’s SHA-256 fingerprint on the other device with the value below. If you cannot verify it, do not continue.</p>
 <code>{lib.network.fingerprint}</code></>}<button onClick={()=>save("network",{ip:null},"Network access stopped")}>Stop sharing</button>
 {!paused&&<Visibility key={"visibility"+lib.network.fingerprint} request={request}/>}{lib.network.pairing?<Devices paused={paused} key={lib.network.fingerprint+paused} url={lib.network.url} users={lib.users} request={request}/>:!paused&&<p>Password-only access is on. Stop sharing and turn on browser pairing to manage devices.</p>}</>:
 !paused&&<><p>Off by default. Choose your trusted private network. This enables HTTPS on port 47832 until you stop sharing or restart the hub. No firewall or router settings are changed. With pairing off, members and viewers can sign in using their password alone.</p>
 {lib.adapters.length?<form onSubmit={e=>{e.preventDefault();save("network",{ip,pairing:wizard||new FormData(e.currentTarget).has("pairing")},"Sharing enabled")}}><label>Local address<select value={ip} required onChange={e=>address(e.target.value)}><option value="">Choose an adapter</option>{lib.adapters.map(a=><option key={a}>{a}</option>)}</select></label><label className="pairOption"><input type="checkbox" name="pairing" disabled={wizard} defaultChecked/>Require browser pairing</label><button className="primary">Start sharing</button></form>:<p>No private IPv4 adapter found. Connect to your local network and refresh.</p>}</>}
 </>}
 {owner&&tab==="Backups"&&<Backups platform={platform} url={url} auth={auth}/>}
 </fieldset>}
 </div>
}

function Forwarding({persistent,guest,bind,apply}:{persistent:boolean,guest:string,bind:string,apply:(router:string)=>void}){
 const [router,setRouter]=useState(""),[consent,setConsent]=useState(false);
 return <details className="forwarding">
   <summary>Temporary forwarding</summary>
   <p>Use only on a trusted network you administer. Your router must support PCP with guest filtering. Skip this if you already set up a manual rule.</p>
   <label>Router local IPv4<input autoComplete="off" placeholder="Gateway on this network" value={router} onChange={e=>{setRouter(e.target.value);setConsent(false)}}/></label>
   <label><input type="checkbox" checked={consent} disabled={!router.trim()} onChange={e=>setConsent(e.target.checked)}/>Allow TCP 47834 from {guest} to {bind} {persistent?"and renew automatically until direct access stops":"for the remaining session"}.</label>
   <p>Hostia requests removal when sharing stops. After a crash or lost reply, check the router yourself. Firewall settings stay unchanged.</p>
   <button type="button" disabled={!router.trim()||!consent} onClick={()=>{setConsent(false);apply(router.trim())}}>Request forwarding</button>
 </details>
}

function Guests({list,locked,paused,vpn,change}:{list:Guest[],locked:boolean,paused:boolean,vpn:boolean,change:(action:string,g:Guest)=>void}){
 const [ip,edit]=useState(""),[viewer,limit]=useState(true);
 const [pending,confirm]=useState<{action:string,guest:Guest}>();
 useEffect(()=>{confirm(undefined);edit("");limit(true)},[JSON.stringify(list)]);
 return <div className="guestList">
   <h3>{vpn?"Allowed VPN guest":"Guest networks · "+list.length+"/8"}</h3>
   {list.map(g=><div className="guestRow" key={g.ip}>
     <strong>{g.ip}</strong><p>{g.viewer?"Viewer only":"Account permissions"}</p>
     {pending?.guest.ip===g.ip?<><p>Sign out everyone at this address and clear their invitations and browser approvals? {pending.action==="remove"?"You will also need to remove its manual router rule.":g.viewer?"New invitations will use account permissions.":"New invitations will allow viewing only."}</p>
     <div className="group"><button onClick={()=>confirm(undefined)}>Keep current access</button>
     <button onClick={()=>{change(pending.action,pending.guest);confirm(undefined)}}>{pending.action==="remove"?"Confirm revocation":"Confirm change"}</button></div></>:
     <div className="group"><button onClick={()=>confirm({action:"permission",guest:{ip:g.ip,viewer:!g.viewer}})}>{g.viewer?"Use account permissions":"Limit to Viewer"}</button>
     {list.length>1&&<button onClick={()=>confirm({action:"remove",guest:g})}>Revoke network</button>}</div>}
   </div>)}
   {!paused&&!vpn&&(locked?<p>Automatic forwarding supports one address. Stop direct access and restart with manual rules to add more.</p>:list.length<8&&<>
    <p>Use a separate restricted router or firewall rule for each public IP. Adding a guest here changes only Hostia. Everyone sharing that address can reach sign-in.</p>
    <form onSubmit={e=>{e.preventDefault();if(ip.trim())change("add",{ip:ip.trim(),viewer})}}>
     <label>Additional guest IP<input required value={ip} autoComplete="off" onChange={e=>edit(e.target.value.trim())}/></label>
     <label>Permissions<select value={viewer?"viewer":"account"} onChange={e=>limit(e.target.value==="viewer")}>
       <option value="viewer">Viewer only</option><option value="account">Account permissions</option></select></label>
     <button disabled={!ip.trim()||list.some(g=>g.ip===ip)}>Add guest IP</button>
    </form>
   </>)}
 </div>
}
