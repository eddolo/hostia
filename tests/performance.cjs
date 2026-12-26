// Compare isolated builds on Windows. Supply the compiled port and two executable paths.
const {spawn,execFileSync}=require('node:child_process'),{once}=require('node:events');
const fs=require('node:fs'),path=require('node:path'),os=require('node:os'),assert=require('node:assert/strict');
const [port,...bins]=process.argv.slice(2);
const url='http://127.0.0.1:'+Number(port);
const {chromium}=require(path.resolve(path.dirname(bins[1]),'TV-Browser/node_modules/playwright-core'));
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'hostia-measure-')),library=path.join(dir,'movies');
const wait=ms=>new Promise(r=>setTimeout(r,ms));
let browser;
async function run(exe){
 const env=Object.fromEntries(Object.entries(process.env).filter(([name])=>!/^HOSTIA_/i.test(name)));
 env.LOCALAPPDATA=fs.mkdtempSync(path.join(dir,'profile-'));env.HOSTIA_MEDIA_DIR=library;
 const start=performance.now(),hub=spawn(path.resolve(exe),[],{env,windowsHide:true});
 let page;
 try{
 const [line]=await Promise.race([once(hub.stdout,'data'),once(hub,'exit').then(()=>{throw Error('Port unavailable')})]);
 const startup=performance.now()-start;
 assert(String(line).includes('Hostia running at '+url+' '));
 let token='';
 async function api(route,data){
  const r=await fetch(url+'/api/'+route,{method:data?'POST':'GET',headers:{Origin:url,Authorization:'Bearer '+token,'Content-Type':'application/json'},body:JSON.stringify(data)});
  assert(r.ok,route+' '+r.status);return r.status===202?null:r.json()
 }
 const version=(await api('status')).version;
 const creds={user:'owner',password:'sample test only 123',name:'Benchmark'};
 token=(await api('setup',creds)).token;
 async function catalog(){
  for(let i=0;i<200;i++){
   const d=await api('cinema/media');
   if(!d.scanning&&d.items.length===200)return;
   await wait(10)
  }
  throw Error('Expected 200 items')
 }
 await catalog();
 const begin=performance.now();await api('cinema/media',{});await catalog();
 const scan=performance.now()-begin;
 const idle=JSON.parse(execFileSync('python',['-c','import psutil,json,sys;p=psutil.Process(int(sys.argv[1]));print(json.dumps(dict(cpu=p.cpu_percent(5),rssMiB=p.memory_info().rss/1048576)))',String(hub.pid)],{windowsHide:true}).toString());
 page=await browser.newPage();page.setDefaultTimeout(9000);
 const btn=name=>page.getByRole('button',{name,exact:true}).first();
 await page.goto(url);await page.locator('[name=user]').fill(creds.user);await page.locator('[name=password]').fill(creds.password);
 await btn('Sign in').click();await page.getByRole('button',{name:/^Cinema/}).first().click();
 await page.locator('.cineTile').first().waitFor();await btn('Search').click();
 const box=page.getByLabel('Search videos');
 await box.waitFor();
 const times=[];
 for(const i of [191,192,193,194,195]){
  const t=performance.now();await box.fill('Fixture'+i);await btn('Details for Fixture'+i+'.webm').waitFor();times.push(performance.now()-t)
 }
 await btn('Details for Fixture195.webm').click();
 const play=page.locator('.closeSheet').locator('..').getByRole('button',{name:'Play',exact:true});
 await play.waitFor();
 await page.evaluate(()=>{document.addEventListener('click',()=>{window.startFrame=performance.now()},{once:true,capture:true})});
 await play.click();
 await page.waitForFunction(()=>{const v=document.querySelector('.screening video');return v?.videoWidth>0&&v.currentTime>0&&!v.paused});
 const frame=await page.evaluate(()=>performance.now()-window.startFrame);
 console.log(JSON.stringify({version,startup,scan,...idle,search:times.sort((a,b)=>a-b)[2],frame},(_,v)=>typeof v==='number'?Number(v.toFixed(2)):v));
 }finally{
  if(hub.exitCode===null){const done=once(hub,'exit');hub.kill();await done}
  await page?.close()
 }
}
(async()=>{
 try{
 fs.mkdirSync(library);
 execFileSync('ffmpeg',['-v','error','-f','lavfi','-i','testsrc2=size=320x180:rate=24:duration=4','-c:v','libvpx','-deadline','realtime','Fixture100.webm'],{cwd:library,windowsHide:true});
 for(let i=101;i<300;i++)fs.copyFileSync(path.join(library,'Fixture100.webm'),path.join(library,'Fixture'+i+'.webm'));
 browser=await chromium.launch({executablePath:process.env.TEST_CHROMIUM});
 for(let i=0;i<3;i++)for(const exe of i%2?[...bins].reverse():bins)await run(exe);
 }finally{await browser?.close();fs.rmSync(dir,{recursive:true,force:true})}
})().catch(e=>{console.error(e.message);process.exitCode=1})
