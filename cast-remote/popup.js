const el=id=>document.getElementById(id);
async function action(mode){
 const state=await chrome.runtime.sendMessage({mode});
 el("info").textContent=state;
 const live=state.startsWith("Connected");
 el("pointer").hidden=el("media").hidden=live;
 el("stop").hidden=!live;
}
for(const id of ["pointer","media","stop"])el(id).onclick=async()=>{
 for(const b of document.querySelectorAll("button"))b.disabled=true;
 try{await action(id)}finally{for(const b of document.querySelectorAll("button"))b.disabled=false}
};
action("status");
