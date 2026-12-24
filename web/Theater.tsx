import React,{useEffect,useRef,useState} from "react";
import {ChevronLeft,ChevronRight,Maximize,Minimize} from "lucide-react";
import "./theater.css";

export function Theater({children,back,playing}:{children:React.ReactNode,back:()=>void,playing:boolean}){
 const dialog=useRef<HTMLDialogElement>(null);
 const last=useRef<{id:string,top:number}>({id:"",top:0});
 useEffect(()=>{
   const d=dialog.current!;
   d.showModal();
   const previous=document.body.style.overflow,priorFull=document.fullscreenElement;
   document.body.style.overflow="hidden";
   return ()=>{if(!priorFull&&document.fullscreenElement===document.documentElement)document.exitFullscreen().catch(()=>{});d.close();document.body.style.overflow=previous}
 },[]);
 useEffect(()=>{
   const d=dialog.current!;
   if(playing){d.scrollTop=0;return}
   const target=Array.from(d.querySelectorAll<HTMLElement>("[data-return]")).find(el=>el.dataset.return===last.current.id);
   d.scrollTop=last.current.top;
   if(target)target.focus({preventScroll:true});else d.focus({preventScroll:true});
   target?.scrollIntoView({block:"nearest",inline:"nearest"})
 },[playing]);
 function navigate(e:React.KeyboardEvent<HTMLDialogElement>){
   const el=e.target as HTMLElement;
   if(el.matches("textarea,input,select,[contenteditable]"))return;
   if(["Backspace","GoBack","BrowserBack"].includes(e.key)){e.preventDefault();back();return}
   if(el instanceof HTMLVideoElement){
     if(e.key==="Enter"){e.preventDefault();if(el.paused)el.play().catch(()=>{});else el.pause()}
     if(!["ArrowUp","ArrowDown"].includes(e.key))return
   }
   if(!["ArrowUp","ArrowDown","ArrowLeft","ArrowRight"].includes(e.key))return;
   if(el===dialog.current){e.preventDefault();(el.querySelector<HTMLElement>(".playFeature")||el.querySelector<HTMLElement>("button"))?.focus();return}
   const horizontal=e.key==="ArrowLeft"||e.key==="ArrowRight";
   const sign=e.key==="ArrowRight"||e.key==="ArrowDown"?1:-1;
   const origin=el.getBoundingClientRect();
   const x=origin.x+origin.width/2,y=origin.y+origin.height/2;
   let best=Infinity,target:HTMLElement|undefined;
   const scope=el.closest("dialog")||dialog.current!;
   for(const choice of scope.querySelectorAll<HTMLElement>("button:enabled,video,summary")){
     if(choice.closest("dialog")!==scope||choice.closest(".quickCard")||choice===el||(!horizontal&&choice.matches('.bookmark')))continue;
     const box=choice.getBoundingClientRect();
     if(!box.width||!box.height)continue;
     const dx=box.x+box.width/2-x,dy=box.y+box.height/2-y;
     const distance=(horizontal?dx:dy)*sign,offset=Math.abs(horizontal?dy:dx);
     if(distance<=3||horizontal&&offset>Math.max(25,origin.height*.36))continue;
     const rank=distance+offset*2;
     if(rank<best){best=rank;target=choice}
   }
   if(target){e.preventDefault();target.focus({preventScroll:true});target.scrollIntoView({block:"nearest",inline:"nearest"})}
 }
 return <dialog className="cinema theater" aria-label="Hostia Cinema" ref={dialog} onKeyDown={navigate} onScroll={e=>e.currentTarget.classList.toggle("scrolled",e.currentTarget.scrollTop>8)}
  onCancel={e=>{e.preventDefault();back()}} onClickCapture={e=>{
    const b=(e.target as HTMLElement).closest<HTMLElement>("[data-return]");
    if(b)last.current={id:b.dataset.return!,top:dialog.current!.scrollTop}
  }}>{children}</dialog>
}

export function Fullscreen(){
 const [full,set]=useState(!!document.fullscreenElement);
 const [failed,fail]=useState(false);
 useEffect(()=>{const listener=()=>set(!!document.fullscreenElement);document.addEventListener("fullscreenchange",listener);return ()=>document.removeEventListener("fullscreenchange",listener)},[]);
 if(!document.fullscreenEnabled||failed)return null;
 return <button aria-label={full?"Exit full screen":"Full screen"} title={full?"Exit full screen":"Full screen"} onClick={()=>{
   (full?document.exitFullscreen():document.documentElement.requestFullscreen()).catch(()=>fail(true))
 }}>{full?<Minimize size={17}/>:<Maximize size={17}/>}</button>
}

export function Shelf({title,children}:{title:string,children:React.ReactNode}){
 const strip=useRef<HTMLDivElement>(null);
 const [overflow,set]=useState(false);
 const [position,point]=useState(0);
 const count=React.Children.count(children);
 function mark(e:React.SyntheticEvent<HTMLDivElement>){
   const card=(e.target as Element).closest(".cineCard");
   if(card)point(Array.from(e.currentTarget.children).indexOf(card))
 }
 useEffect(()=>{
   const d=strip.current!;
   const measure=()=>set(d.scrollWidth>d.clientWidth+2);
   const observer=new ResizeObserver(measure);observer.observe(d);measure();
   return ()=>observer.disconnect()
 },[children]);
 function slide(sign:number){const d=strip.current!;d.scrollBy({left:sign*d.clientWidth*.84,behavior:"smooth"})}
 return <div className="shelf">
  <div className="cineBar"><h4>{title}</h4><div className="cineBar">
    {count>0&&<span className="shelfCount">{Math.min(position+1,count)}  /  {count}</span>}
    {overflow&&<>
    <button aria-label={"Previous in "+title} onClick={()=>slide(-1)}><ChevronLeft size={16}/></button>
    <button aria-label={"More in "+title} onClick={()=>slide(1)}><ChevronRight size={16}/></button>
  </>}</div></div>
  <div className="filmstrip" ref={strip} onFocus={mark} onPointerOver={mark}>{children}</div>
 </div>
}

export function Horizon(){
 return <svg className="horizon" viewBox="0 0 1200 400" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
  <defs>
   <linearGradient id="dusk" x2="0" y2="1"><stop stopColor="#172445"/><stop offset=".52" stopColor="#b67072"/><stop offset=".76" stopColor="#ffb278"/><stop offset="1" stopColor="#667697"/></linearGradient>
   <linearGradient id="bay" x2="0" y2="1"><stop stopColor="#efaa90"/><stop offset="1" stopColor="#1b344f"/></linearGradient>
  </defs>
  <path fill="url(#dusk)" d="M0 0H1200V400H0Z"/>
  <circle cx="865" cy="183" r="93" fill="#ffe5a9"/>
  <path fill="#82516a" d="M300 240L580 138 732 218 761 212 834 241 970 185 1000 196 1150 117 1200 155V285H300Z"/>
  <path fill="#483d60" d="M280 250L510 148 748 237 810 241 878 263 1040 211 1200 140V290H280Z"/>
  <path fill="url(#bay)" d="M0 267H1200V400H0Z"/>
  {Array.from({length:26},(_,i)=><path key={i} stroke="#ffdfac" strokeWidth={1+i%3} opacity={.8-i/39} d={"M"+(847-i*1.3+Math.cos(i*5)*20)+" "+(269+i*4)+"h"+(35+i*3)}/>)}
  <path fill="#202a46" d="M0 155L375 58 715 266 816 284 420 313H0ZM1200 171L1040 251 953 280 1130 293 1200 280Z"/>
  <path fill="#101e30" d="M1200 249L1060 315 946 347 897 400H1200ZM0 50L390 148 670 302 801 346 930 400H0Z"/>
  <path fill="#071624" d="M0 125L620 331 790 400H0ZM1200 245L1157 311 1130 286 1084 350 935 400H1200Z"/>
  <path stroke="#302035" strokeWidth="3" fill="none" d="M732 131q13 -3 21 7q3 -10 16 -11m-4 29q10 -4 16 3q5 -7 12 -6m-92 -48q10 -4 16 4q4 -8 13 -8"/>
 </svg>
}
