import React,{useEffect,useState} from "react";

type Link={id:string,code:string};
type Preview={user:string,until:number};
function readLink(hash:string):Link|undefined{
 const parts=/^#pair=([0-9a-f]{20})&id=([0-9a-f]{32})$/i.exec(hash);
 if(parts)return {code:parts[1].toLowerCase(),id:parts[2].toLowerCase()};
 if(hash.startsWith("#pair=")&&!/^#pair=[0-9a-f]{20}$/i.test(hash))return {code:"",id:""};
}

export function useInvitation(remote:boolean){
 const [link,setLink]=useState(()=>remote?readLink(location.hash):undefined);
 const [preview,setPreview]=useState<Preview>();
 const [problem,setProblem]=useState("");
 const [now,tick]=useState(Date.now);
 function clear(){
   setLink(undefined);setPreview(undefined);setProblem("");
 }
 useEffect(()=>{
   if(!remote)return;
   function changed(){
     if(!/^#(pair|instant)=/.test(location.hash))return;
     // A new invitation can target the already open login page.
     location.reload();
   }
   window.addEventListener("hashchange",changed);
   return ()=>window.removeEventListener("hashchange",changed);
 },[remote]);
 useEffect(()=>{
   if(!link)return;
   if(!link.id){setProblem("Incomplete invitation. Ask the owner to copy the full link.");return}
   let closed=false,timeout=0;
   const clock=setInterval(()=>tick(Date.now()),1000);
   const controller=new AbortController();
   async function refresh(){
     if(!link||closed)return;
     const started=Date.now();
     try{
       const response=await fetch("/api/invitation",{method:"POST",headers:{"Content-Type":"application/json"},
         body:JSON.stringify({id:link.id}),signal:AbortSignal.any([controller.signal,AbortSignal.timeout(8000)])});
       if(closed)return;
       if(response.status===410){
         setPreview(undefined);setProblem("This invitation is no longer active. Ask for a new one, or sign in manually if already paired.");return;
       }
       if(!response.ok)throw Error();
       const data=await response.json();
       if(closed)return;
       setPreview({user:data.user,until:started+data.seconds*1000});
       tick(Date.now());setProblem("");
     }catch{
       if(closed)return;
       setProblem("Couldn’t check this invitation. Check the address and connection. Retrying…");
     }
     timeout=window.setTimeout(refresh,8000);
   }
   refresh();
   return ()=>{closed=true;controller.abort();clearTimeout(timeout);clearInterval(clock)};
 },[link]);
 const seconds=preview?Math.max(0,Math.ceil((preview.until-now)/1000)):0;
 const message=problem||(!preview?"Checking invitation…":!seconds?"Invitation expired. Ask for a new one.":"");
 return {link,preview,seconds,message,clear};
}

export function Invitation({invite,manual}:{invite:ReturnType<typeof useInvitation>,manual:()=>void}){
 const {message,seconds,preview}=invite;
 return <div className="inviteBox">
   {message?<p role="status">{message}</p>:<>
    <h3>Invited as <bdi>{preview?.user}</bdi></h3>
    <p>One use · {Math.floor(seconds/60)}:{String(seconds%60).padStart(2,"0")} left</p>
    <p>Compare the full SHA-256 fingerprint in your browser’s certificate viewer with the owner before entering your password. Stop if you can’t verify it.</p>
   </>}
   <button type="button" onClick={manual}>Sign in manually</button>
 </div>
}
