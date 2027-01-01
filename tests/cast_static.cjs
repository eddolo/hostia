// Exercise the packaged Cast panel with a still frame and throttled timers.
// No capture prompt, device, real samples or web requests outside the test hub.
const assert=require('node:assert/strict');
module.exports=async function testStillCast(p,btn){
 await p.route('**/api/cast/receivers',r=>r.fulfill({json:{devices:[{name:'Test TV',id:'test'}],browser:false}}));
 await p.evaluate(()=>{
  const timer=window.setTimeout;
  window.setTimeout=(fn,ms,...args)=>timer(fn,ms===90?30000:ms,...args);
  const nativeFetch=window.fetch;
  window.packets=[]; window.encodes=0;window.stops=0;
  window.fetch=async function(url,opt){
   if(!String(url).endsWith('/cast/send/test'))return nativeFetch.apply(this,arguments);
   if(opt.body){
    const bytes=await opt.body.arrayBuffer();
    const view=new DataView(bytes),length=view.getUint32(4);
    packets.push([view.getUint32(0),length,view.getUint16(8+length)]);
   }
   return new Response(null,{status:204});
  };
  const encode=HTMLCanvasElement.prototype.toBlob;
  HTMLCanvasElement.prototype.toBlob=function(...args){window.encodes++;
   if(window.encodes===2){window.releaseJPEG=()=>encode.apply(this,args);return}
   return encode.apply(this,args)};
  navigator.mediaDevices.getDisplayMedia=async()=>{
   const video={readyState:'live',muted:false,getSettings:()=>({displaySurface:'browser'}),stop:()=>window.stops++};
   return {getTracks:()=>[video],getVideoTracks:()=>[video],getAudioTracks:()=>[{}]};
  };
  window.MediaStreamTrackProcessor=class{
   constructor(){
    this.readable=new ReadableStream({start(c){
     const canvas=document.createElement('canvas');
     window.drawFrame=()=>c.enqueue(new VideoFrame(canvas,{timestamp:0}));window.drawFrame();
    }});
   }
  };
  window.AudioContext=class{
   state='running';
   createMediaStreamSource(){return {connect(){}}}
   createScriptProcessor(){return window.processor={connect(){},disconnect(){}}}
   async resume(){}
   async close(){}
  };
 });
 await p.route('**/api/status',async route=>{
  const response=await route.fetch();
  await route.fulfill({response,json:{...await response.json(),sharing:true}});
 });
 await p.waitForResponse(r=>r.url().endsWith('/api/status'));
 await btn('More',p.locator('.theater')).click();
 await p.getByRole('heading',{name:'Hostia Cast'}).waitFor();
 const previews=p.locator('.preferences button').last();
 const wasEnabled=await previews.getAttribute('aria-pressed')==='true';
 if(!wasEnabled)await previews.click();
 await p.mouse.move(0,0);
 assert.equal(await previews.evaluate(el=>getComputedStyle(el).backgroundColor),'rgba(0, 0, 0, 0)');
 if(!wasEnabled)await previews.click();
 await p.getByLabel('Include tab audio').check();
 await btn('Choose tab').click();
 await p.waitForFunction(()=>packets.length===1);
 const pulse=()=>p.evaluate(()=>{
  for(let i=0;i<3;i++)processor.onaudioprocess({inputBuffer:{getChannelData:()=>new Float32Array(512)}});
 });
 await pulse();
 await p.waitForFunction(()=>packets.length===2);
 await p.evaluate(()=>drawFrame());
 await p.waitForFunction(()=>!!window.releaseJPEG);
 await pulse();
 await p.waitForFunction(()=>packets.length===3);
 await p.evaluate(()=>releaseJPEG());
 await p.waitForFunction(()=>packets.length===4);
 await btn('Change tab').click();
 await p.waitForFunction(()=>packets.length===5);
 await pulse();
 await p.waitForFunction(()=>packets.length===6);
 await btn('Stop casting').click();
 const result=await p.evaluate(()=>({packets,encodes,stops}));
 assert.deepEqual(result.packets,[0,3072,3072,0,0,3072].map(size=>[0x48544131,size,0xffd8]));
 assert.equal(result.encodes,3);
 assert.equal(result.stops,2);
 await p.unroute('**/api/cast/receivers');
 console.log('Still Cast, three-block audio, timer throttling, JPEG reuse, switch and stop passed');
};
