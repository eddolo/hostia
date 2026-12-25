// No persistent access to the user's sites. Each click grants one document.
let current;
chrome.debugger.onDetach.addListener(source=>{
 if(current?.id===source.tabId&&current.attached){current.attached=false;stop(current)}
});
chrome.tabs.onActivated.addListener(info=>{
 if(current?.windowId===info.windowId&&info.tabId!==current.id)stop(current)
});
async function input(session,command){
 // Map a bounded TV command to a mouse event; the TV never supplies a
 // DevTools method, page address, target identifier or executable content.
 const target={tabId:session.id};
 const tab=await chrome.tabs.get(session.id);
 if(!tab.active||tab.windowId!==session.windowId||current!==session)throw Error();
 const [doc]=await chrome.scripting.executeScript({
  target:{tabId:session.id,documentIds:[session.documentId]},func:()=>document.visibilityState==="visible"?[innerWidth,innerHeight]:null
 });
 if(!doc?.result||current!==session||!session.attached)throw Error();
 const [w,h]=doc.result;
 const [action,a,b]=command.split(":");
 if(action==="move"||action==="click"){
  session.x=+a;session.y=+b;
 }
 if(!Number.isInteger(session.x)||!Number.isInteger(session.y)||session.x<0||session.x>1279||session.y<0||session.y>719)throw Error();
 const x=Math.round(session.x*(w-1)/1279),y=Math.round(session.y*(h-1)/719);
 const mouse=async(type,opts={})=>{
  if(current!==session||!session.attached)throw Error();
  await chrome.debugger.sendCommand(target,"Input.dispatchMouseEvent",{type,x,y,...opts});
 };
 await mouse("mouseMoved");
 if(action==="click"){
  await mouse("mousePressed",{button:"left",buttons:1,clickCount:1});
  await mouse("mouseReleased",{button:"left",buttons:0,clickCount:1});
 }else if(action==="up"||action==="down"){
  await mouse("mouseWheel",{deltaX:0,deltaY:action==="up"?-490:490})
 }
}

function badge(tabId,text,title){
 chrome.action.setBadgeText({tabId,text}).catch(()=>{});
 chrome.action.setTitle({tabId,title}).catch(()=>{});
}
function stop(session,error=false){
 if(current!==session)return;
 current=null;
 if(session.attached){session.attached=false;void chrome.debugger.detach({tabId:session.id}).catch(()=>{})}
 session.abort.abort();
 if(session.pointer&&session.documentId)void chrome.scripting.executeScript({
  target:{tabId:session.id,documentIds:[session.documentId]},func:()=>{globalThis.hostiaCursor?.remove();delete globalThis.hostiaCursor;delete globalThis.hostiaPoint}
 }).catch(()=>{});
 badge(session.id,error?"!":"",error?"Start a fresh Cast with TV controls enabled, then click here.":"Allow Hostia TV controls on this page");
}
chrome.tabs.onRemoved.addListener(id=>{if(current?.id===id)stop(current)});
chrome.tabs.onUpdated.addListener((id,change)=>{
 if(current?.id===id&&change.status==="loading")stop(current)
});
async function poll(session,reply){
 let join=true;
 while(current===session){
  const response=await fetch("http://127.0.0.1:47831/api/cast/companion",{
   signal:session.abort.signal,cache:"no-store",credentials:"omit",redirect:"error",
   headers:{"X-Hostia-Companion":session.key,"X-Hostia-Join":join?"1":"0","X-Hostia-Pointer":session.pointer?"1":"0"}
  });
  if(!response.ok)throw Error();
  const actions=await response.json();
  if(current!==session)return;
  if(join){
   badge(session.id,"ON",session.pointer?"Page pointer connected":"TV controls enabled on this page");
   reply(connected(session));
  }
  join=false;
  for(const command of actions){
   const native=session.pointer&&(/^(move|click):[0-9]+:[0-9]+$/.test(command)||command==="up"||command==="down");
   if(native)await input(session,command);
   if(current!==session)return;
   if(native&&(command==="up"||command==="down"))continue;
   const routed=native?command.replace(/^click:/,"move:"):command;
   await chrome.scripting.executeScript({
    target:{tabId:session.id,documentIds:[session.documentId]},args:[[routed],session.pointer],func:async (commands,pointer)=>{
     if(document.visibilityState!=="visible")return;
     // Resolve the hit in the same document chain that the user can see.
     // Browser security keeps other origins outside the page grant.
     function hit(x,y){
      const chain=[];
      let doc=document;
      for(let depth=0;depth<10;depth++){
       let target=doc.elementFromPoint(x,y);
       if(!target)break;
       for(let i=0;i<8&&target.shadowRoot;i++){
        const child=target.shadowRoot.elementFromPoint(x,y);
        if(!child||child===target)break;
        target=child
       }
       chain.unshift({target,x,y});
       if(target.localName!=="iframe"||!target.contentDocument)break;
       const rect=target.getBoundingClientRect();
       x=(x-rect.left)*target.offsetWidth/rect.width-target.clientLeft;
       y=(y-rect.top)*target.offsetHeight/rect.height-target.clientTop;
       doc=target.contentDocument;
      }
      return chain
     }
     function scrollAt(direction){
      const point=globalThis.hostiaPoint||[innerWidth/2,innerHeight/2];
      const seen=new Set();
      function scroll(el){
       if(!el||seen.has(el))return false;
       seen.add(el);
       if(el.scrollHeight<=el.clientHeight+1||!el.clientHeight)return false;
       const view=el.ownerDocument.defaultView;
       if(el!==el.ownerDocument.scrollingElement&&!/auto|scroll|overlay/.test(view.getComputedStyle(el).overflowY))return false;
       const before=el.scrollTop;
       el.scrollBy({top:direction*Math.min(480,Math.max(60,el.clientHeight*.72)),behavior:"instant"});
       return Math.abs(el.scrollTop-before)>.1
      }
      for(const [x,y] of [point,[innerWidth/2,innerHeight/2],[innerWidth*.33,innerHeight*.6],[innerWidth*.7,innerHeight*.6]]){
       for(const {target} of hit(x,y)){
        for(let el=target;el;el=el.parentElement||el.getRootNode()?.host)if(scroll(el))return;
        if(scroll(target.ownerDocument.scrollingElement))return
       }
      }
     }
     function findVideo(){
      const choices=[];
      function scan(root,depth){
       if(!root||depth>6)return;
       for(const video of root.querySelectorAll("video")){
        const b=video.getBoundingClientRect(),view=video.ownerDocument.defaultView;
        const area=Math.max(0,Math.min(b.right,view.innerWidth)-Math.max(0,b.left))*Math.max(0,Math.min(b.bottom,view.innerHeight)-Math.max(0,b.top));
        if(area>0&&view.getComputedStyle(video).visibility==="visible")choices.push({video,area})
       }
       for(const frame of root.querySelectorAll("iframe")){
        const b=frame.getBoundingClientRect();
        if(b.width&&b.height&&b.bottom>0&&b.right>0&&b.top<frame.ownerDocument.defaultView.innerHeight&&b.left<frame.ownerDocument.defaultView.innerWidth)scan(frame.contentDocument,depth+1)
       }
       for(const el of root.querySelectorAll("*"))if(el.shadowRoot)scan(el.shadowRoot,depth+1)
      }
      scan(document,0);
      const [x,y]=globalThis.hostiaPoint||[innerWidth/2,innerHeight/2];
      const pointed=hit(x,y)[0];
      return choices.sort((a,b)=>score(b)-score(a))[0]?.video;
      function score({video,area}){
       const r=video.getBoundingClientRect();
       const under=pointed&&video.ownerDocument===pointed.target.ownerDocument&&pointed.x>=r.left&&pointed.x<r.right&&pointed.y>=r.top&&pointed.y<r.bottom;
       return area*(under?4:1)*(video.paused?1:2)
      }
     }
     const toggle=video=>{if(video.paused)void video.play().catch(()=>{});else video.pause()};
     for(const command of commands){
      if(pointer&&command==="hide"){globalThis.hostiaCursor?.remove();continue}
      if(pointer&&command.startsWith("search:")){
       const input=document.activeElement;
       if(input instanceof HTMLInputElement&&input.matches('input[type="search"],input[role="searchbox"],form[role="search"] input[type="text"]')&&!input.disabled&&!input.readOnly){
        input.value=command.slice(7,127);input.dispatchEvent(new Event("input",{bubbles:true}))
       }
       continue
      }
      if(pointer&&/^(move|click):[0-9]+:[0-9]+$/.test(command)){
       const [op,a,b]=command.split(":");
       const x=Math.round(Number(a)*(innerWidth-1)/1279),y=Math.round(Number(b)*(innerHeight-1)/719);
       const host=document.fullscreenElement||document.documentElement;
       let dot=globalThis.hostiaCursor;
       if(!dot){
        dot=globalThis.hostiaCursor=document.createElement("div");
        dot.setAttribute("aria-hidden","true");
       }
       dot.style.cssText="all:initial!important;position:fixed!important;pointer-events:none!important;z-index:2147483647!important;width:20px!important;height:20px!important;border:3px solid #8cffe1!important;border-radius:50%!important;box-shadow:0 0 0 2px #051521,0 2px 10px #000!important;background:radial-gradient(#fff 2px,#081923 3px,transparent 4px)!important;transform:translate(-50%,-50%)!important;left:"+x+"px!important;top:"+y+"px!important";
       if(dot.parentNode!==host)host.append(dot);
       clearTimeout(globalThis.hostiaHideTimer);
       globalThis.hostiaHideTimer=setTimeout(()=>dot.remove(),6000);
       globalThis.hostiaPoint=[x,y];
       const point=hit(x,y)[0];
       if(!point)continue;
       const {target}=point;
       if(!target||target.closest("iframe,object,embed,[contenteditable],input[type=password],input[type=file],a[download]"))continue;
       const view=target.ownerDocument.defaultView;
       const opts={clientX:point.x,clientY:point.y,bubbles:true,composed:true,cancelable:true,view,pointerType:"mouse",pointerId:1,isPrimary:true};
       const fire=(name,buttons=0)=>target.dispatchEvent(new (name.startsWith("pointer")?view.PointerEvent:view.MouseEvent)(name,{...opts,buttons}));
       fire("pointermove");fire("mousemove");
       if(op==="click"){
        const link=target.closest("a[href]");
        if(link&&!/^https?:$/.test(link.protocol))continue;
        if(target.matches("input[type=search],input[role=searchbox],form[role=search] input[type=text]"))target.focus();
        const isVideo=target.localName==="video",paused=target.paused;
        fire("pointerdown",1);fire("mousedown",1);fire("pointerup");fire("mouseup");
        const accepted=fire("click");
        if(isVideo&&accepted&&target.paused===paused)toggle(target)
       }
       continue
      }
      if(command==="up"||command==="down"){
       scrollAt(command==="up"?-1:1);continue
      }
      const video=findVideo();
      if(!video)continue;
      if(command==="play")toggle(video);
      if(command==="mute")video.muted=!video.muted;
      if((command==="previous10"||command==="next10")&&Number.isFinite(video.duration))
       video.currentTime=Math.max(0,Math.min(video.duration,video.currentTime+(command==="next10"?10:-10)));
     }
    }
   });
  }
  await new Promise(resolve=>setTimeout(resolve,120))
 }
}
function connected(s){
 return s.pointer?"Connected · Arrows move, OK clicks. Hold OK for options. Close this panel to use the remote.":"Connected · OK plays or pauses. Close this panel to use the remote."
}
const prompt="Only use a trusted page and TV. Browser pointer uses Chrome debugging for mouse input. The TV can click as you, including signed-in actions. Switching tabs or loading a new page ends control.";
chrome.runtime.onMessage.addListener((message,sender,reply)=>{
 if(sender.url!==chrome.runtime.getURL("popup.html"))return;
 const {mode}=message;
 if(mode==="stop"&&current)stop(current);
 if(current){reply(connected(current));return}
 if(mode!=="pointer"&&mode!=="media"){reply(prompt);return}
 const connect=async()=>{
  const [tab]=await chrome.tabs.query({active:true,currentWindow:true});
  if(!tab||!/^https?:/.test(tab.url||"")||new URL(tab.url).origin==="http://127.0.0.1:47831"){
   reply("Select a normal video page, outside Hostia and browser settings.");return
  }
  if(current){reply(connected(current));return}
  const session=current={windowId:tab.windowId,x:640,y:360,id:tab.id,pointer:mode==="pointer",abort:new AbortController(),key:Array.from(crypto.getRandomValues(new Uint8Array(32)),n=>n.toString(16).padStart(2,"0")).join("")};
  try{
   const [doc]=await chrome.scripting.executeScript({target:{tabId:tab.id},func:()=>true});
   if(!doc.documentId||current!==session)throw Error();
   session.documentId=doc.documentId;
   if(session.pointer){
    await chrome.debugger.attach({tabId:tab.id},"1.3");
    if(current!==session){await chrome.debugger.detach({tabId:tab.id});return}
    session.attached=true;
    await chrome.scripting.executeScript({target:{tabId:tab.id,documentIds:[session.documentId]},func:()=>true});
   }
   await poll(session,reply)
  }catch{
   stop(session,true);
   reply("Could not connect. Turn controls off and on in Hostia, then select a mode here within 90 seconds.")
  }
 };
 void connect().catch(()=>reply("Open Cast Remote on the video page."));
 return true
});
