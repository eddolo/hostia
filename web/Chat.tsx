import React,{useEffect,useLayoutEffect,useRef,useState} from 'react';
import {Hash,AtSign,Send,Plus,ChevronDown} from 'lucide-react';
import './chat.css';

type Target={room:number,peer?:never}|{room?:never,peer:string};
type Line={id:number,sender:string,sent:number,body:string};
type Link={name:string,latest:number};
type Page={rooms:(Link&{id:number})[],contacts:Link[],messages:Line[],more:boolean};
type Query=(path:string,init?:RequestInit)=>Promise<Response>;
type Draft={text:string,nonce:string};
const general:Target={room:1};
const id=(t:Target)=>t.room?'#'+t.room:'@'+t.peer;
const nonce=()=>Array.from(crypto.getRandomValues(new Uint8Array(16)),b=>b.toString(16).padStart(2,'0')).join('');
const post=(data:unknown)=>({method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(data)});
const problem=(e:unknown)=>e instanceof Error?e.message:'Check the connection.';

export function Chat({request,user,role}:{request:Query,user:string,role:string}){
 const [target,select]=useState<Target>(general);
 const [links,update]=useState<Pick<Page,'rooms'|'contacts'>>({rooms:[],contacts:[]});
 const [creating,create]=useState(false),[pending,wait]=useState(false),[error,fail]=useState('');
 const drafts=useRef(new Map<string,Draft>()),seen=useRef(new Map<string,number>());
 const key=id(target);
 async function add(e:React.FormEvent<HTMLFormElement>){
   e.preventDefault();if(pending)return;
   const name=String(new FormData(e.currentTarget).get('roomName')||'').trim();
   wait(true);fail('');
   try{
     const r=await request('rooms',post({name}));
     const room:number=await r.json();
     create(false);select({room});
   }catch(e){fail(problem(e))}finally{wait(false)}
 }
 function item(t:Target,l:Link){
   const k=id(t);
   if(!seen.current.has(k))seen.current.set(k,l.latest);
   const fresh=k!==key&&l.latest>(seen.current.get(k)||0);
   return <button key={k} aria-pressed={k===key} onClick={()=>select(t)} type="button">
     {t.room?<Hash size={15}/>:<AtSign size={15}/>}<span>{l.name}</span>{fresh&&<i aria-label="New activity"/>}
   </button>
 }
 return <div className="chat">
   <div className="threads">
     <div className="threadHeading">Rooms{role==="owner"&&<button type="button" aria-label={creating?"Cancel new room":"New room"} onClick={()=>{fail('');create(!creating)}}>{creating?'Cancel':<><Plus size={14}/>New</>}</button>}</div>
     {creating&&<form onSubmit={add}><input name="roomName" aria-label="Room name" placeholder="Room name" required autoFocus maxLength={40}/><button disabled={pending}>Create room</button></form>}
     {error&&<p role="alert">{error}</p>}
     <div className="threadList">{links.rooms.map(l=>item({room:l.id},l))}</div>
     {role!=="viewer"&&<><div className="threadHeading">Direct messages</div>
     <div className="threadList">{links.contacts.map(l=>item({peer:l.name},l))}</div>
     {links.contacts.length===0&&<p>Other active members and the owner appear here.</p>}</>}
   </div>
   <Conversation key={key} target={target} title={target.peer??links.rooms.find(l=>l.id===target.room)?.name??'Room'}
    request={request} user={user} viewer={role==='viewer'} draft={drafts.current.get(key)}
    remember={d=>drafts.current.set(key,d)} home={()=>select(general)}
    receive={p=>{seen.current.set(key,p.messages.at(-1)?.id??seen.current.get(key)??0);update({rooms:p.rooms,contacts:p.contacts})}}/>
 </div>
}

function Conversation({target,title,request,user,viewer,draft,remember,receive,home}:{
 target:Target,title:string,request:Query,user:string,viewer:boolean,draft?:Draft,
 remember:(d:Draft)=>void,receive:(p:Page)=>void,home:()=>void
}){
 const [lines,set]=useState<Line[]>([]),[older,more]=useState(false),[ready,loaded]=useState(false);
 const [text,edit]=useState(draft?.text??''),[sending,wait]=useState(false),[loading,back]=useState(false);
 const [failure,fail]=useState(''),[warning,warn]=useState(''),[below,jump]=useState(false);
 const log=useRef<HTMLDivElement>(null),box=useRef<HTMLTextAreaElement>(null),last=useRef(0);
 const token=useRef(draft?.nonce??nonce()),active=useRef(true);
 const base='chat?'+(target.room?'room='+target.room:'peer='+encodeURIComponent(target.peer!));
 const scroll=useRef<'bottom'|'hold'|number>('bottom');
 const refresh=useRef(()=>{});
 function bottom(){const el=log.current;if(el)el.scrollTop=el.scrollHeight;jump(false)}
 useLayoutEffect(()=>{
   const el=log.current;if(!el)return;
   if(scroll.current==='bottom')bottom();
   if(typeof scroll.current==='number')el.scrollTop=el.scrollHeight-scroll.current;
   scroll.current='hold';
 },[lines]);
 useEffect(()=>{
   let timer=0,started=false,reading=false,again=false;
   const abort=new AbortController();
   async function poll(){
     if(!active.current)return;
     if(reading){again=true;return}
     reading=true;clearTimeout(timer);
     try{
       const res=await request(base+(started?'&after='+last.current:''),{signal:abort.signal});
       const page:Page=await res.json();
       if(!active.current)return;
       fail('');loaded(true);receive(page);
       if(!started)more(page.more);
       if(page.messages.length){
         const el=log.current;
         if(!started||!el||el.scrollHeight-el.scrollTop-el.clientHeight<60||page.messages.at(-1)?.sender===user)scroll.current='bottom';
         else jump(true);
         last.current=page.messages.at(-1)!.id;
         set(prev=>prev.concat(page.messages));
         if(started&&page.more)again=true;
       }
       started=true;
     }catch(e){if(active.current)fail(problem(e))}
     finally{
       reading=false;
       if(active.current){timer=window.setTimeout(poll,again?10:2000);again=false}
     }
   }
   refresh.current=poll;window.addEventListener("online",poll);poll();
   return ()=>{window.removeEventListener("online",poll);active.current=false;abort.abort();clearTimeout(timer)};
 },[]);
 async function history(){
   if(loading||!lines.length)return;
   back(true);warn('');
   try{
     const p:Page=await (await request(base+'&before='+lines[0].id)).json();
     if(!active.current)return;
     const el=log.current!;
     scroll.current=el.scrollHeight-el.scrollTop;
     set(prev=>p.messages.concat(prev));more(p.more);
   }catch(e){warn(problem(e))}finally{back(false)}
 }
 function change(value:string){
   edit(value);token.current=nonce();remember({text:value,nonce:token.current});warn('');
 }
 async function send(){
   if(!text.trim()||sending||viewer||!ready||failure)return;
   wait(true);warn('');
   try{
     await request('chat',post({...target,body:text,nonce:token.current}));
     if(active.current){change('');refresh.current()}
   }catch(e){warn(problem(e)+' Check the conversation before retrying.')}
   finally{wait(false);requestAnimationFrame(()=>box.current?.focus())}
 }
 return <div className="conversation">
   <h3>{target.room?'# ':'@ '}{title}</h3>
   <p className="scope">{target.room?'Everyone with a hub account can read this room.':'Only the two participants see this thread in the app. The hub stores readable messages.'} No end-to-end encryption.</p>
   {failure&&<p role="alert">{failure} Retrying automatically. <button type="button" onClick={()=>refresh.current()}>Retry now</button> <button type="button" onClick={home}>General</button></p>}
   <div className="transcript" ref={log} role="log" aria-label="Conversation" onScroll={e=>{const el=e.currentTarget;if(el.scrollHeight-el.scrollTop-el.clientHeight<40)jump(false)}}>
     {older&&<button type="button" disabled={loading} onClick={history}>Load earlier messages</button>}
     {!lines.length&&<p>{ready?'No messages yet.':'Loading conversation…'}</p>}
     {lines.map(m=><div key={m.id} className={m.sender===user?'bubble mine':'bubble'}>
       <div><strong>{m.sender===user?'You':m.sender}</strong><time>{new Date(m.sent*1000).toLocaleString(undefined,{month:'short',day:'numeric',hour:'2-digit',minute:'2-digit'})}</time></div>
       <p>{m.body}</p>
     </div>)}
   </div>
   {below&&<button type="button" onClick={bottom}><ChevronDown size={14}/>Latest messages</button>}
   {warning&&<p role="alert">{warning}</p>}
   {viewer?<p>Viewers can read rooms. Ask the owner for Member access to post.</p>:
   <form onSubmit={e=>{e.preventDefault();send()}}>
     <textarea ref={box} aria-label="Message" value={text} disabled={sending} placeholder="Write a message" rows={2} maxLength={1000} onChange={e=>change(e.target.value)}
       onKeyDown={e=>{if(e.key==='Enter'&&!e.shiftKey&&!e.nativeEvent.isComposing){e.preventDefault();send()}}}/>
     <button className="primary" disabled={!ready||!!failure||sending||!text.trim()}><Send size={16}/>Send</button>
   </form>}
 </div>
}
