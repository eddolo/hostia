// The dashboard and each browser profile have separate origin-scoped stores.
// Only the public key leaves the profile. The session bearer stays in memory.
type Device={id:string,key:CryptoKey};
export const canRemember=()=>window.isSecureContext&&!!window.crypto?.subtle&&!!window.indexedDB;
function device(value?:Device|null){
 return new Promise<Device|undefined>((resolve,reject)=>{
  const open=indexedDB.open("hostia-local-owner",1);
  open.onupgradeneeded=()=>open.result.createObjectStore("keys");
  open.onerror=open.onblocked=()=>reject(Error("Device storage unavailable"));
  open.onsuccess=()=>{
   const db=open.result;
   try{
    const tx=db.transaction("keys",value===undefined?"readonly":"readwrite");
    const keys=tx.objectStore("keys");
    const op=value===undefined?keys.get("owner"):value?keys.put(value,"owner"):keys.delete("owner");
    tx.oncomplete=()=>resolve(value===undefined?op.result:undefined);
    tx.onerror=tx.onabort=()=>reject(Error("Could not access sign-in key"));
   }catch(error){reject(error)}finally{db.close()}
  }
 })
}
const hex=(buffer:ArrayBuffer)=>Array.from(new Uint8Array(buffer),b=>b.toString(16).padStart(2,"0")).join("");
export async function prepare(){
 const pair=await crypto.subtle.generateKey({name:"ECDSA",namedCurve:"P-256"},false,["sign","verify"]);
 const remember=hex(await crypto.subtle.exportKey("raw",pair.publicKey));
 return {remember,save:(id:string)=>device({id,key:pair.privateKey})}
}
export async function forgetLocal(){
 await device(null);
}
export async function restore(url:string,signal:AbortSignal){
 const saved=await device();
 if(!saved)return "";
 const {id,key}=saved;
 async function post(body:object){
   const response=await fetch(url+"/api/local-login",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(body),signal,cache:"no-store"});
   if(response.status===403)return null;
   if(!response.ok)throw Error("Hub unavailable");
   return response.json()
 }
 const challenge=await post({id});
 if(!challenge||!(/^[0-9a-f]{64}$/.test(challenge.nonce)))return "";
 const nonce=challenge.nonce;
 const payload=new TextEncoder().encode(["Hostia owner v1",location.origin,id,nonce].join("\n"));
 const signature=hex(await crypto.subtle.sign({name:"ECDSA",hash:"SHA-256"},key,payload));
 const result=await post({id,nonce,signature});
 return result?.token||""
}
