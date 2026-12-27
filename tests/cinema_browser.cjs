// Requires FFmpeg, Edge and npm ci in tools/browser. Pass the hub executable
// and, optionally, a loopback port compiled into an isolated test build.
const {spawn,execFileSync}=require('node:child_process');
const {once}=require('node:events');
const fs=require('node:fs'), path=require('node:path'), os=require('node:os');
const assert=require('node:assert/strict');
const {chromium}=require('../tools/browser/node_modules/playwright-core');
const exe=fs.realpathSync(process.argv[2]),port=Number(process.argv[3]||47831);
const url='http://127.0.0.1:'+port;
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'hostia-cinema-'));
const library=path.join(dir,'movies'),music=path.join(library,'Music','Test');
const env=Object.fromEntries(Object.entries(process.env).filter(([k])=>!k.toUpperCase().startsWith('HOSTIA_')));
Object.assign(env,{LOCALAPPDATA:dir,XDG_DATA_HOME:dir,HOME:dir,HOSTIA_MEDIA_DIR:library});
const ff=(...args)=>execFileSync('ffmpeg',['-v','error','-nostdin','-n',...args],{cwd:library,windowsHide:true});
const first='Coast.S01E01.Start', second='Coast.S01E02.End';
let browser,hub,page;
const errors=[];
async function run(){
 fs.mkdirSync(music,{recursive:true});
 ff('-f','lavfi','-i','testsrc2=size=180x320:rate=12:duration=36','-c:v','libx264','-preset','ultrafast',first+'.mp4');
 fs.copyFileSync(path.join(library,first+'.mp4'),path.join(library,second+'.mp4'));
 ff('-f','lavfi','-i','testsrc2=size=320x180:rate=12:duration=14','-c:v','mpeg4','Legacy.avi');
 if(process.argv.includes('--captions-only')){
  for(const n of [1280,390])ff('-f','lavfi','-i','testsrc2=size=320x180:rate=8:duration=45','-c:v','libvpx','-deadline','realtime','Coast '+n+' (1996).webm');
 }
 const original=fs.readFileSync(path.join(library,'Legacy.avi'));
 ff('-f','lavfi','-i','anullsrc=r=16000:cl=mono','-t','24','Music/Test/Alpha.wav');
 for(const name of ['Bravo','Charlie'])fs.copyFileSync(path.join(music,'Alpha.wav'),path.join(music,name+'.wav'));
 for(const artist of ['Marble','Cloud']){
  const dest=path.join(library,'Music',artist);
  fs.mkdirSync(dest);
  ff('-f','lavfi','-i','anullsrc=r=16000:cl=mono','-t','1','-metadata','artist='+artist,'-metadata','album=Horizon','-metadata','genre=Ambient',path.join(dest,'Tone.flac'));
 }
 if(process.argv.includes('--music-only')){
  for(let n=1;n<=42;n++){
   const folder=path.join(library,'Music','Series '+n);
   fs.mkdirSync(folder);
   fs.copyFileSync(path.join(music,'Alpha.wav'),path.join(folder,'Silent.wav'));
  }
 }
 fs.writeFileSync(path.join(library,first+'.en.srt'),'1\n00:00:00,000 --> 00:00:31,000\nCoast test cue\n');
 fs.writeFileSync(path.join(library,second+'.vtt'),'WEBVTT\n\n00:00:00.000 --> 00:00:31.000\nSecond test cue\n');
 hub=spawn(exe,[],{env,cwd:path.dirname(exe),windowsHide:true,stdio:['ignore','pipe','inherit']});
 const ready=await Promise.race([once(hub.stdout,'data'),once(hub,'exit').then(()=>{throw Error('Test hub did not start')})]);
 assert(String(ready[0]).includes('Hostia running at '+url+' '));
 browser=await chromium.launch(process.env.TEST_CHROMIUM?{executablePath:process.env.TEST_CHROMIUM,headless:true}:{channel:process.env.BROWSER_CHANNEL||'msedge'});
 const creds={user:'owner',password:'temporary-cinema-only',name:'Disposable'};
 const client=await browser.newContext();
 const api=async(route,body,token)=>{
  const res=await client.request.fetch(url+'/api/'+route,{method:body?'POST':'GET',data:body,
   headers:{Origin:url,...(token?{Authorization:'Bearer '+token}:{})}});
  assert(res.ok(),route+' '+res.status());return (await res.body()).length?res.json():null;
 };
 const {token}=await api('setup',creds);
 await api('accounts',{user:'visitor',password:creds.password,enabled:true,role:'viewer'},token);
 await api('cinema/folder',{action:'share',guest:'visitor',revision:0},token);
 await api('cinema/compatibility',{enabled:true},token);
 for(const width of [1280,390]){
  const p=page=await client.newPage();
  await p.setViewportSize({width,height:840});
  p.setDefaultTimeout(9000);
  p.on('pageerror',e=>errors.push(e.message));
  const btn=(name,root=p)=>root.getByRole('button',{name,exact:true}).first();
  const enter=async()=>{
   await p.goto(url);
   await p.locator('input[name=user]').fill('owner');
   await p.locator('input[name=password]').fill(creds.password);
   await btn('Sign in').click();
   await p.getByRole('button',{name:/^Cinema/}).first().click();
   await p.locator('.cineTile').first().waitFor();
  };
  const screen=p.locator('.screening');
  const video=screen.locator('video');
  const playing=async(name)=>{
   await p.waitForFunction(title=>{
    const v=document.querySelector('.screening video');
    return v?.getAttribute('aria-label')===title && v.videoWidth>0 && v.currentTime>0 && !v.paused;
   },name.replaceAll('.',' '),{timeout:24000});
  };
  const play=async(file,action='Play')=>{
   await btn('Details for '+file).click();
   await btn(action,p.locator('.closeSheet').locator('..')).click();
   await playing(file.slice(0,file.lastIndexOf('.')));
  };
  const back=async()=>{
   await btn('Details',screen).click();
   await btn('Close details').click();
  };
  await enter();
  if(process.argv.includes('--captions-only')){
   await play('Coast '+width+' (1996).webm');
   const captions=p.getByLabel('Subtitles',{exact:true});
   assert.equal(await captions.locator('option').count(),1);
   const name='Coast '+width+' (ENG Subs)-en.srt';
   const src=await video.evaluate(v=>v.currentSrc);
   fs.writeFileSync(path.join(library,name),'1\n00:00:00,000 --> 00:00:43,000\nTest caption\n');
   await p.waitForTimeout(3200);
   await btn('Refresh subtitles').click();
   await captions.selectOption({label:name});
   await p.waitForFunction(()=>Array.from(document.querySelector('.screening video').textTracks).some(t=>t.mode==='showing'&&t.activeCues?.[0]?.text==='Test caption'));
   assert(await video.evaluate((v,s)=>v.currentSrc===s&&!v.paused&&v.currentTime>2,src));
   await captions.selectOption({label:'Off'});
   await p.waitForFunction(()=>Array.from(document.querySelector('.screening video').textTracks).every(t=>t.mode!=='showing'));
   console.log(width,'Late caption refresh, active cue, continuous playback and Off passed');
   await p.close();page=null;continue;
  }
  if(!process.argv.includes('--music-only')){
  if(width===1280){
   await require('./cast_static.cjs')(p,btn);
   if(process.argv.includes('--cast-only')){assert.deepEqual(errors,[]);return}
   await p.goto('about:blank');
   await enter();
  }
  await play(first+'.mp4');
  assert.equal(await video.evaluate(v=>v.videoWidth/v.videoHeight),180/320);
  if(width===1280){
   await btn('Use current frame',screen).click();
   await btn('Save cover',screen).click();
   await screen.getByText('Cover saved.').waitFor();
  }
  const subs=screen.getByLabel('Subtitles',{exact:true});
  await subs.selectOption({label:first+'.en.srt'});
  await p.waitForFunction(()=>document.querySelector('.screening video').textTracks[0]?.activeCues?.[0]?.text==='Coast test cue');
  await subs.selectOption('');
  assert.equal(await video.evaluate(v=>v.textTracks[0].mode),'disabled');
  await btn('+10 s',screen).click();
  await p.waitForFunction(()=>document.querySelector('.screening video').currentTime>=10);
  await back();
  await btn('Exit Cinema').click();
  await p.getByRole('button',{name:/^Cinema/}).first().click();
  const cover=btn('Details for '+first+'.mp4').locator('img');
  await cover.waitFor();
  await cover.evaluate(i=>i.decode());
  assert.equal(await cover.evaluate(i=>i.naturalWidth),800);
  await btn('More',p.locator('.theater')).click();
  if(width===1280)await btn('Autoplay off').click();
  await btn('Autoplay on').waitFor();
  await btn('Done').click();
  await play(first+'.mp4','Resume');
  assert(await video.evaluate(v=>v.currentTime>=10));
  if(width===1280){
   await video.evaluate(v=>{v.currentTime=v.duration-.4});
   await btn('Cancel autoplay').click();
   await video.evaluate(v=>{v.currentTime=v.duration-.4;return v.play()});
  }else await btn('Next episode',screen).click();
  await playing(second);
  await subs.selectOption({label:second+'.vtt'});
  await p.waitForFunction(()=>document.querySelector('.screening video').textTracks[0]?.activeCues?.[0]?.text==='Second test cue');
  if(width===1280){
   const guest=await browser.newPage({viewport:{width:390,height:840}});
   guest.setDefaultTimeout(9000);
   guest.on('pageerror',e=>errors.push(e.message));
   await guest.goto(url);
   await guest.locator('input[name=user]').fill('visitor');
   await guest.locator('input[name=password]').fill(creds.password);
   await btn('Sign in',guest).click();
   await guest.getByRole('button',{name:/^Cinema/}).first().click();
   await btn('Details for '+second+'.mp4',guest).click();
   await btn('Play',guest.locator('.closeSheet').locator('..')).click();
   const room=p.locator('.together'), remote=guest.locator('.together');
   await btn('Start watch party',room).click();
   await btn('End party',room).waitFor();
   const code=(await room.locator('strong').nth(1).innerText()).replace(' ','');
   assert.match(code,/^\d{10}$/);
   async function join(){
    await remote.getByLabel('Party code').fill(code);
    await btn('Join party',remote).click();
    await room.locator('.guestPill').nth(1).waitFor();
   }
   await join();
   // Hold the host's next poll. The guest sees Pause before the host's
   // buttons refresh, so a seek must not resubmit the old playing flag.
   let resumePoll,holding;
   const held=new Promise(resolve=>{holding=resolve});
   const gate=new Promise(resolve=>{resumePoll=resolve});
   await p.route('**/api/party',async route=>{
    if(route.request().postDataJSON().action==='poll'){holding();await gate}
    await route.continue();
   });
   try{
    await Promise.race([held,p.waitForTimeout(3000).then(()=>{throw Error('No host poll')})]);
    await btn('Pause',room).click();
    await guest.waitForFunction(()=>document.querySelector('.screening video').paused,null,{timeout:4000});
    await btn('+10s',room).click();
    await guest.waitForFunction(()=>document.querySelector('.screening video').currentTime>=10,null,{timeout:4000});
    assert(await guest.locator('.screening video').evaluate(v=>v.paused),'Seek resumed paused guest');
   }finally{
    resumePoll();
    await p.unrouteAll({behavior:'wait'});
   }
   await p.waitForFunction(()=>{const v=document.querySelector('.screening video');return v.paused&&v.currentTime>=10});
   const position=await video.evaluate(v=>v.currentTime);
   assert(Math.abs(await guest.locator('.screening video').evaluate(v=>v.currentTime)-position)<1);
   await remote.getByLabel('Party message').fill('Ready again');
   await btn('Send',remote).click();
   await room.getByText('Ready again',{exact:false}).first().waitFor();
   await btn('Leave',remote).click();
   await room.locator('.guestPill').nth(1).waitFor({state:'hidden'});
   await join();
   await btn('Let guests control playback',room).click();
   await btn('Play',remote).click();
   await p.waitForFunction(()=>!document.querySelector('.screening video').paused);
   await btn('End party',room).click();
   await btn('Join party',remote).waitFor();
   await guest.close();
   console.log('Autoplay countdown and cancellation, party join, pause, chat, rejoin, guest control and end passed');
  }
  await back();
  console.log(width,'MP4, portrait, SRT, seek, resume, next episode and VTT passed');
  await play('Legacy.avi');
  assert.equal(await video.evaluate(v=>v.videoWidth/v.videoHeight),320/180);
  const cache=path.join(dir,process.platform==='win32'?'Hostia':'hostia','cinema-cache');
  assert(fs.readdirSync(cache).some(f=>f.endsWith('.mp4')));
  assert.deepEqual(fs.readFileSync(path.join(library,'Legacy.avi')),original);
  await back();
  console.log(width,'AVI playback and original file passed');
  }
  await btn('Music',p.locator('.theater')).click();
  if(process.argv.includes('--music-only')){
   await btn('Exit Cinema').click();
   await btn('Apps').click();
   const finder=p.getByLabel('Find an app');
   await finder.fill('missing-app');
   await p.getByText(/No matching apps/).waitFor();
   await finder.press('Escape');
   assert(await btn('Apps').evaluate(b=>b===document.activeElement));
   await btn('Apps').click();
   await finder.fill('music');
   await finder.press('Enter');
   await p.locator('.recordBin').waitFor();
   await p.context().setOffline(true);
   await p.getByText('Hub unavailable',{exact:true}).waitFor();
   await p.context().setOffline(false);
   await p.locator('.recordBin').waitFor();
   console.log(width,'Music shortcut, search, keyboard dismissal and reconnection passed');
  }
  const category=label=>btn(label,p.locator('.recordBin')).click();
  await category('Albums');
  const albums=p.locator('.musicTiles button').filter({hasText:'Horizon'});
  await albums.first().waitFor();
  assert.equal(await albums.count(),2);
  await albums.filter({hasText:'Cloud'}).click();
  assert.equal(await p.locator('.songRow').count(),1);
  assert.match(await p.locator('.songRow').innerText(),/Cloud/);
  await category('Genres');
  await p.locator('.musicTiles button').filter({hasText:'Ambient'}).click();
  assert.equal(await p.locator('.songRow').count(),2);
  await p.getByLabel('Search music',{exact:true}).fill('Marble');
  assert.equal(await p.locator('.songRow').count(),1);
  assert(await p.evaluate(()=>document.body.scrollWidth<=innerWidth+1));
  await btn('Folders',p.locator('.recordBin')).click();
  if(process.argv.includes('--music-only')){
   const deep=p.locator('.musicTiles button').filter({hasText:'Series 39'});
   await deep.click();
   await btn('Back to Folders').click();
   await p.waitForFunction(()=>document.activeElement?.textContent.includes('Series 39'));
   const box=await deep.boundingBox();
   assert(box.y>0 && box.y+box.height<840,'Returning to the selected folder left it off screen');
  }
  const find=p.getByLabel('Search folders');
  await find.fill('absent');await p.getByText('No matching folders').waitFor();
  await find.fill('Tes');
  const tile=p.locator('.musicTiles button').filter({hasText:'Test'});
  await tile.click();
  await btn('Back to Folders').click();
  assert.equal(await find.inputValue(),'Tes');
  await p.waitForFunction(()=>document.activeElement?.matches('.musicTiles button[aria-pressed=true]'));
  await tile.click();
  await btn('Play collection').click();
  const song=title=>p.waitForFunction(t=>{
   const a=document.querySelector('.jukebox audio');
   return document.querySelector('.songInfo strong')?.textContent===t && !a.paused && a.currentTime>0;
  },title);
  await song('Alpha');
  await category('Artists');
  await p.locator('.musicTiles button').filter({hasText:'Cloud'}).waitFor();
  await song('Alpha');
  await category('All tracks');
  await btn('Pause song').click();
  const seek=p.getByRole('slider',{name:'Seek'});
  const bounds=await seek.boundingBox();
  await seek.click({position:{x:bounds.width/2,y:bounds.height/2}});
  await p.waitForFunction(()=>Math.abs(document.querySelector('.jukebox audio').currentTime-12)<1);
  await btn('Play song').click();
  await btn('Play next Charlie').click();
  await btn('Next song').click();await song('Charlie');
  await btn('Previous song').click();await song('Alpha');
  await btn('Repeat song').click();
  assert(await p.locator('.jukebox audio').evaluate(a=>a.loop));
  await btn('Stop music').click();
  await p.waitForFunction(()=>!document.querySelector('.jukebox audio').getAttribute('src'));
  await btn('Playlist options Alpha').click();
  await p.getByLabel('Playlist name').fill('Test mix');
  await btn('Create playlist').click();
  await p.locator('.listEdit').waitFor({state:'detached'});
  await btn('Playlist options Bravo').click();
  await btn('Test mix').click();
  await p.locator('.listEdit').waitFor({state:'detached'});
  await category('Playlists');
  await p.locator('.musicTiles button').filter({hasText:'Test mix'}).click();
  assert.equal(await p.locator('.songRow').count(),2);
  await btn('Playlist options Bravo').click();
  await btn('Move up').click();
  await p.locator('.songRow').first().filter({hasText:'Bravo'}).waitFor();
  await btn('Play collection').click();await song('Bravo');
  await btn('Next song').click();await song('Alpha');
  await btn('Playlist options Bravo').click();
  await btn('Remove from playlist').click();
  await p.locator('.songRow').nth(1).waitFor({state:'detached'});
  await btn('Rename').click();
  await p.getByLabel('Playlist name').fill('Edited mix');
  await btn('Save name').click();
  await p.locator('.recordHead h2').filter({hasText:'Edited mix'}).waitFor();
  p.once('dialog',d=>d.accept());
  await btn('Delete playlist').click();
  await btn('New playlist').waitFor();
  await song('Alpha');await btn('Stop music').click();
  console.log(width,'Music playback, queue, playlists and controls passed');
  await p.close();page=null;
  const progress=await api('cinema/progress',null,token);
  if(!process.argv.includes('--music-only'))assert(progress.some(item=>item.seconds>=10));
  await api('cinema/clear',{},token);
 }
 assert.deepEqual(errors,[]);
}
run().catch(async e=>{
 console.error(e.stack,errors);
 if(page&&!page.isClosed())console.error((await page.locator('body').innerText()).slice(-600));
 process.exitCode=1;
}).finally(async()=>{
 await browser?.close();
 if(hub&&hub.exitCode===null&&hub.pid){const ended=once(hub,'exit');hub.kill();await ended}
 fs.rmSync(dir,{recursive:true,force:true,maxRetries:3});
});
