import React,{useEffect,useRef} from "react";
import {CircleHelp,X} from "lucide-react";
import content from "../guide/content.html";
import {enhance} from "../guide/search";
import "../guide/guide.css";
import "./help.css";

export function Help(){
 const modal=useRef<HTMLDialogElement>(null);
 const body=useRef<HTMLDivElement>(null);
 function open(){
   if(!modal.current?.open)modal.current?.showModal();
   body.current?.querySelector("input")?.focus();
 }
 useEffect(()=>{
   const panel=body.current!;
   // Trusted, static guide bundled with this build, never supplied by the server.
   panel.innerHTML=content;
   enhance(panel);
   function key(e:KeyboardEvent){
     if(e.key==="Escape"&&modal.current?.open){e.preventDefault();modal.current.close();return}
     if(e.key==="F1"){e.preventDefault();open()}
   }
   function checks(){
     open();
     const input=panel.querySelector("input")!;
     input.value="Troubleshoot hub checks";
     input.dispatchEvent(new Event("input"));
     const topic=panel.querySelector<HTMLDetailsElement>("#hub-check");
     if(topic){
       topic.open=true;
       topic.querySelector("summary")?.focus();
       topic.scrollIntoView({block:"start"});
     }
   }
   window.addEventListener("keydown",key);
   window.addEventListener("hostia-hub-check-help",checks);
   return ()=>{
     window.removeEventListener("keydown",key);
     window.removeEventListener("hostia-hub-check-help",checks);
   };
 },[]);
 return <>
 <button className="helpTrigger" type="button" title="Help (F1)" onClick={open}><CircleHelp size={17}/>Help</button>
 <dialog className="guideDialog" aria-label="Hostia help" ref={modal}>
 <div className="guideBar"><span>Hostia guide</span><button type="button" aria-label="Close guide" onClick={()=>modal.current?.close()}><X size={16}/>Close</button></div>
 <div className="guideScroll" ref={body}/>
 </dialog></>
}
