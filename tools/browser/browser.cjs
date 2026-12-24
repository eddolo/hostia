'use strict';
// The hub owns stdin/stdout. Only fixed TV actions go in, JPEG frames come out.
const {chromium}=require('playwright-core');
const http=require('node:http'),net=require('node:net'),dns=require('node:dns').promises;
const fs=require('node:fs'),path=require('node:path'),readline=require('node:readline');
const blocked=new net.BlockList();
for(const entry of ['0/8','10/8','100.64/10','127/8','169.254/16','172.16/12','192.0.0/24','192.0.2/24','192.88.99/24','192.168/16','198.18/15','198.51.100/24','203.0.113/24','224/3']){
 const [base,bits]=entry.split('/');
 blocked.addSubnet((base+'.0.0.0').split('.').slice(0,4).join('.'),Number(bits));
}
function allowed(raw){
 try{
  const u=new URL(raw);
  return u.protocol==='https:'&&!u.port&&!u.username&&!u.password&&/^[a-z0-9.-]+\.[a-z]{2,}$/i.test(u.hostname)&&!u.hostname.endsWith('.local');
 }catch{return false}
}
// Resolve once and connect to that public IP, including for redirects and subresources.
const proxy=http.createServer((req,res)=>res.writeHead(403).end());
proxy.on('connect',async (req,socket,head)=>{
 socket.on('error',()=>socket.destroy());
 if(!/^[a-z0-9.-]+:443$/i.test(req.url)||!allowed('https://'+req.url))return socket.destroy();
 try{
  const [ip]=await dns.resolve4(req.url.slice(0,-4));
  if(!ip||blocked.check(ip)||socket.destroyed)return socket.destroy();
  const upstream=net.connect(443,ip,()=>{
   socket.write('HTTP/1.1 200 Connection Established\r\n\r\n');
   if(head.length)upstream.write(head);
   socket.pipe(upstream).pipe(socket);
  });
  upstream.setTimeout(90000,()=>upstream.destroy());
  socket.on('close',()=>upstream.destroy());upstream.on('close',()=>socket.destroy());
  upstream.on('error',()=>socket.destroy());
 }catch{socket.destroy()}
});
let browser,ctx,page,watchdog,closing=false;
const tabs=[],saved=[];
const home='<!doctype html><meta charset=utf-8><body style="background:#08171b;color:white;font:24px Arial;padding:110px"><strong style="color:#8df2cd;letter-spacing:5px">HOSTIA / BROWSER</strong><h1 style="font-size:64px">Browse from your sofa</h1><p>Press Menu to search or open a website.</p><p>Arrows move · OK clicks · Hold OK for options · Back goes back</p><p>Rewind and fast-forward scroll. This preview has no sound.</p><p style="color:#8df2cd">Private session · Avoid entering sensitive information</p></body>';
async function close(){
 if(closing)return;
 closing=true;
 setTimeout(()=>process.exit(0),1800);
 try{await browser?.close()}finally{process.exit(0)}
}
process.stdin.on('end',close);process.stdout.on('error',close);
function tick(){clearTimeout(watchdog);watchdog=setTimeout(close,14000)}
async function fresh(){
 if(tabs.length>=5)return;
 page=await ctx.newPage();tabs.push(page);
 page.on('dialog',d=>d.dismiss().catch(()=>{}));
 page.on('filechooser',()=>{});
 await page.setContent(home);
}
async function go(url){
 if(!allowed(url))return;
 const target=page;
 target.goto(url,{waitUntil:'commit',timeout:12000}).catch(async()=>{
  if(target.isClosed())return;
  try{await target.setContent(home.replace('Browse from your sofa','Could not open site').replace('Press Menu to search or open a website.','Check your connection and use a public HTTPS website.'))}catch{}
 });
}
async function act({action,x,y,text}){
 switch(action){
 case 'click':case 'context':return page.mouse.click(x,y,{button:action==='click'?'left':'right'});
 case 'up':case 'down':await page.mouse.move(x,y);return page.mouse.wheel(0,action==='up'?-490:490);
 case 'type':return page.keyboard.insertText(text);
 case 'enter':case 'erase':return page.keyboard.press(action==='enter'?'Enter':'Backspace');
 case 'back':case 'forward':case 'reload':page[action==='back'?'goBack':action==='forward'?'goForward':'reload']({waitUntil:'commit'}).catch(()=>{});break;
 case 'go':{
  const t=text.trim();if(!t)return;
  if(/^[a-z]+:/i.test(t))return go(t);
  return go(t.includes('.')&&!/\s/.test(t)?'https://'+t:'https://duckduckgo.com/?q='+encodeURIComponent(t))
 }
 case 'play':case 'fullscreen':return page.evaluate(op=>{
  const v=document.querySelector('video');if(!v)return;
  if(op==='play'){if(v.paused)v.play().catch(()=>{});else v.pause()}
  else if(document.fullscreenElement)document.exitFullscreen().catch(()=>{});else v.requestFullscreen().catch(()=>{});
 },action);
 case 'new':return fresh();
 case 'next':page=tabs[(tabs.indexOf(page)+1)%tabs.length];return page.bringToFront();
 case 'close':tabs.splice(tabs.indexOf(page),1);await page.close();page=tabs[0];return page?page.bringToFront():fresh();
 case 'bookmark':if(allowed(page.url())&&!saved.includes(page.url())&&saved.length<32)saved.push(page.url());break;
 case 'saved':if(saved.length){saved.push(saved.shift());return go(saved.at(-1))}break;
 }
}
async function run(){
 tick();
 await new Promise(ok=>proxy.listen(0,'127.0.0.1',ok));
 const exe=['ProgramFiles(x86)','ProgramFiles'].flatMap(n=>['Microsoft/Edge/Application/msedge.exe','Google/Chrome/Application/chrome.exe'].map(f=>path.join(process.env[n]||'',f))).find(f=>path.isAbsolute(f)&&fs.existsSync(f));
 if(!exe)throw Error('Browser unavailable');
 browser=await chromium.launch({executablePath:exe,chromiumSandbox:true,headless:true,timeout:11000,
  proxy:{server:'http://127.0.0.1:'+proxy.address().port,bypass:'<-loopback>'},
  args:['--disable-quic','--force-webrtc-ip-handling-policy=disable_non_proxied_udp','--disable-extensions','--mute-audio','--disable-background-networking']});
 ctx=await browser.newContext({viewport:{width:1280,height:720},acceptDownloads:false,serviceWorkers:'block',permissions:[]});
 await ctx.route('**/*',route=>allowed(route.request().url())?route.continue():route.abort());
 await ctx.routeWebSocket(/.*/,ws=>ws.close());
 ctx.on('page',p=>setImmediate(()=>{if(!tabs.includes(p))p.close().catch(()=>{})}));
 await fresh();
 const input=readline.createInterface({input:process.stdin,terminal:false})[Symbol.asyncIterator]();
 while(!closing){
  tick();
  const jpeg=await page.screenshot({type:'jpeg',quality:68,timeout:4500});
  const size=Buffer.alloc(4);size.writeUInt32BE(jpeg.length);
  process.stdout.write(Buffer.concat([size,jpeg]));
  const line=await input.next();if(line.done)break;
  for(const action of JSON.parse(line.value))await act(action).catch(()=>{});
  await new Promise(resolve=>setTimeout(resolve,100));
 }
}
if(require.main===module)run().finally(close);
module.exports={allowed,blocked};
