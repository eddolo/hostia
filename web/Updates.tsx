import React,{useState} from "react";
import {invoke,isTauri} from "@tauri-apps/api/core";
import {ArrowDownToLine,PackageCheck} from "lucide-react";
import "./updates.css";

const feed="https://eddolo.github.io/hostia/updates.json";
const labels={
 windows:"Windows x64 portable",setup:"Windows x64 installed",linux:"Linux x64",arm:"Linux ARM64",docker:"Docker AMD64",compose:"Docker Compose",
 android:"Android server",apple:"Mac preview · Apple silicon",intel:"Mac preview · Intel"
};
type Target=keyof typeof labels;
type Package={bytes:number,sha256:string};
type Release={schema:number,hub:string,mac:string,files:Record<Target,Package>};
const valid=(v:string)=>typeof v==="string"&&/^(0|[1-9]\d{0,4})(\.(0|[1-9]\d{0,4})){2}$/.test(v);
export function compare(a:string,b:string){
 const right=b.split(".").map(Number);
 return a.split(".").map((x,i)=>Number(x)-right[i]).find(n=>n!==0)||0;
}
function filename(key:Target,v:string){
 const prefix="Hostia-"+v;
 return {setup:prefix+"-Setup.exe",windows:prefix+"-Windows.zip",linux:prefix+"-Linux-x86_64.tar.gz",arm:prefix+"-Linux-arm64.tar.gz",
  docker:prefix+"-Docker-amd64.tar.gz",compose:"compose-"+v+".yaml",android:prefix+".apk",
  apple:"Hostia-macOS-arm64.zip",intel:"Hostia-macOS-x86_64.zip"}[key]
}
const advice={
 setup:"Stop Hostia from the H beside the clock, close the dashboard and run Setup over the existing installation. Your data stays in place.",
 windows:"Extract the ZIP to a new folder. Stop the old hub, then run your usual launcher from the new folder. Keep the previous folder until you have checked your data.",
 linux:"Stop the hub or service. Extract the package separately and keep the same data location and service account. Follow the Linux guide for service installations.",
 android:"Export a backup from the Android app first. Stop the hub and install the APK over the existing app without uninstalling.",
 mac:"This preview cannot unlock encrypted hubs. Stop the hub from the menu bar and replace Hostia.app in Applications. See Help for Mac preview restrictions.",
 docker:"Check both the image and Compose file. Preserve the named data volume. Follow the Docker guide before replacing the running container."
};
export async function fetchRelease(){
 const response=await fetch(feed,{credentials:"omit",cache:"no-store",referrerPolicy:"no-referrer",redirect:"error",signal:AbortSignal.timeout(12000)});
 if(!response.ok||!response.body)throw Error();
 const reader=response.body.getReader(),decoder=new TextDecoder();
 let text="",size=0;
 for(;;){
  const chunk=await reader.read();
  if(chunk.done)break;
  size+=chunk.value.byteLength;
  if(size>16384){await reader.cancel();throw Error()}
  text+=decoder.decode(chunk.value,{stream:true})
 }
 const data:Release=JSON.parse(text+decoder.decode());
 if(data.schema!==1||!valid(data.hub)||!valid(data.mac))throw Error();
 for(const key of Object.keys(labels) as Target[]){
  const f=data.files[key];
  if(key==="setup"&&f===undefined)continue; // 1.0 feed
  if(!Number.isSafeInteger(f.bytes)||f.bytes<1||f.bytes>134217728||typeof f.sha256!=="string"||!/^[a-f0-9]{64}$/.test(f.sha256))throw Error()
 }
 return data
}

function Download({target,v,asset}:{target:Target,v:string,asset:Package}){
 const [status,set]=useState(""),[busy,wait]=useState(false),[failed,fail]=useState(false);
 const name=filename(target,v),mac=target==="apple"||target==="intel";
 const href="https://github.com/eddolo/hostia/releases/download/v"+v+(mac?"-mac-preview":"")+"/"+name;
 async function verify(file:File){
  wait(true);fail(false);set("Checking this file…");
  try{
   if(file.size!==asset.bytes)throw Error("Size mismatch. Do not install this file.");
   const bytes=await crypto.subtle.digest("SHA-256",await file.arrayBuffer());
   const actual=Array.from(new Uint8Array(bytes),b=>b.toString(16).padStart(2,"0")).join("");
   if(actual!==asset.sha256)throw Error("Checksum mismatch. Do not install this file.");
   set("SHA-256 matches the published "+labels[target]+" file.")
  }catch(e){
   fail(true);set(e instanceof Error&&e.message.includes("mismatch")?e.message:"Could not check this file. Verify its checksum before installing.")
  }finally{wait(false)}
 }
 return <div className="updateFile">
  <p>GitHub · eddolo/hostia · {asset.bytes.toLocaleString()} bytes</p>
  {target==="setup"&&<p>Windows Setup is unsigned. Windows may warn about an unknown publisher. Verify the file below before running it.</p>}
  {isTauri()?<button type="button" disabled={busy} onClick={()=>{
   set("");fail(false);invoke("download_windows",{version:v,setup:target==="setup"}).catch(()=>{fail(true);set("Could not open the browser. Visit eddolo.github.io/hostia/ to download.")})
  }}><ArrowDownToLine size={16}/>Download {name}</button>:
  <a href={href} target="_blank" rel="noopener noreferrer"><ArrowDownToLine size={16}/>Download {name}</a>}
  <details><summary>Expected SHA-256</summary><code>{asset.sha256}</code></details>
  <label>Verify downloaded file<input type="file" disabled={busy} onChange={e=>{
   const file=e.currentTarget.files?.[0];e.currentTarget.value="";if(file)void verify(file)
  }}/></label>
  {status&&<p role={failed?"alert":"status"}>{status}</p>}
 </div>
}

export function Updates({version,platform,arch,installed}:{installed?:boolean,version:string,platform:string,arch:string}){
 const [release,show]=useState<Release>(),[busy,wait]=useState(false),[error,fail]=useState(false);
 const [docker,container]=useState(false);
 const target=platform==="windows"&&arch==="x86_64"?(installed?"setup":"windows"):platform==="android"?"android":
  platform==="macos"?(arch==="aarch64"?"apple":arch==="x86_64"?"intel":null):
  platform==="linux"?(arch==="aarch64"?"arm":arch==="x86_64"?(docker?"docker":"linux"):null):null;
 if(!target||!valid(version)||location.protocol!=="http:")return null;
 const latest=platform==="macos"?release?.mac:release?.hub;
 const diff=latest?compare(latest,version):0;
 async function check(){
  wait(true);fail(false);show(undefined);
  try{show(await fetchRelease())}catch{fail(true)}finally{wait(false)}
 }
 return <div className="hubUpdates">
  <div className="updateTop"><h2><PackageCheck size={21}/>Hub updates</h2><span>{labels[target]} · v{version}</span></div>
  <p>Check GitHub Pages for the published version. Your hub keeps running during checks. Download and install when ready.</p>
  {platform==="linux"&&arch==="x86_64"&&<label><input type="checkbox" checked={docker} onChange={e=>container(e.target.checked)}/>I use Docker</label>}
  <button type="button" disabled={busy} onClick={check}>{busy?"Checking…":"Check for updates"}</button>
  {error&&<p role="alert">Could not verify the release listing. Check your internet connection and try again.</p>}
  {release&&latest&&<>
   <p role="status">{diff>0?"Update available · v"+latest:diff===0?"Up to date · v"+latest:"This build is newer than the published version (v"+latest+")."}</p>
   {diff>=0&&!release.files[target]&&<p>Setup is unavailable for this release. Keep your installation and check again later.</p>}
   {diff>=0&&release.files[target]&&<>
    <p>Back up your hub first. Check the download here before installing. The file stays on this device.</p>
    <Download key={target} target={target} asset={release.files[target]} v={latest}/>
    {target==="docker"&&<Download target="compose" asset={release.files.compose} v={latest}/>}
    <p>{installAdvice(target)}</p>
   </>}
  </>}
 </div>
}
function installAdvice(target:Target){
 return target==="apple"||target==="intel"?advice.mac:target==="arm"||target==="linux"?advice.linux:
  target==="docker"||target==="compose"?advice.docker:advice[target]
}

