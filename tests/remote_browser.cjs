// Edge executes the actual Cast Remote page function. Simulate extension grants
// and the companion endpoint so the test never connects to a running hub.
const fs=require('node:fs'),vm=require('node:vm'),assert=require('node:assert/strict');
const {chromium}=require('../tools/browser/node_modules/playwright-core');
const {execFileSync}=require('node:child_process');
async function run(page){
 const clip=execFileSync('ffmpeg',['-loglevel','error','-f','lavfi','-i','color=green:s=160x90:d=24:r=8','-c:v','libx264','-movflags','frag_keyframe+empty_moov','-f','mp4','pipe:1'],{windowsHide:true});
 await page.setContent(`<style>body{margin:0}iframe{border:0;width:800px;height:500px}</style>
 <iframe srcdoc="<style>body{margin:0}button{display:block;width:200px;height:80px}</style>
 <button onclick='this.textContent=1'>Test</button>
 <div style='height:120px;overflow:auto'><div style='height:900px'></div></div>
 <video width=320 height=180 muted src='data:video/mp4;base64,${clip.toString("base64")}'></video>"></iframe>
 <input type=search style="position:absolute;left:850px;top:30px;width:200px;height:60px"> `);
 const frame=page.frames()[1];
 await frame.waitForFunction(()=>document.querySelector('video').readyState>=2);
 let message,navigate,inject;
 const register=addListener=>({addListener});
 const noop=async()=>{};
 const chrome={
  action:{setBadgeText:noop,setTitle:noop},
  tabs:{query:async()=>[{id:3,url:'https://example.invalid/'}],onUpdated:register(fn=>navigate=fn),onRemoved:register(noop)},
  runtime:{getURL:s=>s,onMessage:register(fn=>message=fn)},
  scripting:{executeScript:async({target,func,args})=>{
   assert.equal(target.tabId,3);
   if(!target.documentIds)return [{documentId:'approved'}];
   assert.equal(target.documentIds[0],'approved');
   if(args)inject=func.toString();
   await page.evaluate('('+func.toString()+')(...'+JSON.stringify(args||[])+')');
  }}
 };
 const fetch=async()=>({ok:true,json:async()=>['move:50:40']});
 vm.runInNewContext(fs.readFileSync(require.resolve('../cast-remote/remote.js'),'utf8'),{chrome,crypto,URL,AbortController,fetch,setTimeout:()=>{}});
 const popup=mode=>new Promise(resolve=>message({mode},{url:'popup.html'},resolve));
 assert.match(await popup('pointer'),/^Connected/);
 await page.waitForFunction(()=>globalThis.hostiaCursor?.isConnected);
 const send=(commands,pointer=true)=>page.evaluate('('+inject+')('+JSON.stringify(commands)+','+pointer+')');
 await send(['click:50:40'],false);
 assert.equal(await frame.locator('button').innerText(),'Test');
 await send(['click:50:40','move:60:135','down']);
 assert.equal(await frame.locator('button').innerText(),'1');
 const offset=()=>frame.locator('div').first().evaluate(d=>d.scrollTop);
 assert(await offset()>0);
 await send(['up','click:905:55','search:summer']);
 assert.equal(await offset(),0);
 assert.equal(await page.locator('input').inputValue(),'summer');
 await send(['play'],false);
 await frame.waitForFunction(()=>!document.querySelector('video').paused);
 await send(['play','next10'],false);
 const state=()=>frame.locator('video').evaluate(v=>[v.paused,v.currentTime]);
 const [paused,time]=await state();
 assert(paused&&time>=10);
 await send(['previous10'],false);
 assert(Math.abs((await state())[1]-time+10)<0.1);
 navigate(3,{status:'loading'});
 await page.waitForFunction(()=>!globalThis.hostiaCursor);
 assert.doesNotMatch(await popup('status'),/^Connected/);
 console.log('Cast Remote page commands passed in Edge including same-origin frames, media-only mode and navigation cleanup');
}
(async()=>{
 const b=await chromium.launch({channel:'msedge'});
 try{await run(await b.newPage({viewport:{width:1280,height:720}}))}finally{await b.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
