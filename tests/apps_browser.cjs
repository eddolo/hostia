// Run with Node 22 and Edge on a test PC. Supply the extracted portable folder.
const {spawn}=require('node:child_process');
const {once}=require('node:events');
const fs=require('node:fs'), path=require('node:path'), os=require('node:os');
const assert=require('node:assert/strict');
const folder=path.resolve(process.argv[2]);
const {chromium}=require(path.join(folder,'TV-Browser/node_modules/playwright-core'));
const port=Number(process.argv[3]||47831);
const base='http://127.0.0.1:'+port;
const password='disposable-test-account';
const profile=fs.mkdtempSync(path.join(os.tmpdir(),'hostia-apps-'));
const env=Object.fromEntries(Object.entries(process.env).filter(([name])=>!/^HOSTIA_/i.test(name)));
env.LOCALAPPDATA=profile;
let hub,browser;
async function start(){
  hub=spawn(path.join(folder,'hostia-hub.exe'),[],{env,windowsHide:true});
  const [line]=await Promise.race([once(hub.stdout,'data'), once(hub,'exit').then(()=>{throw Error('Test port unavailable')})]);
  assert(String(line).includes(base));
}
async function stop(){
  if(!hub||hub.exitCode!==null||hub.signalCode!==null)return;
  const done=once(hub,'exit');
  hub.kill();
  await done;
}
const button=(page,name)=>page.getByRole('button',{name,exact:true});
async function signIn(page,setup=false){
  if(setup){
    await page.getByPlaceholder('Home server').fill('Demo hub');
    await button(page,'Continue').click();
    await page.locator('[name=confirm]').fill(password);
  }
  await page.locator('[name=user]').fill('owner');
  await page.locator('[name=password]').fill(password);
  await page.locator('[name=stay]').check();
  await button(page,setup?'Create hub':'Sign in').click();
  await button(page,'Sign out').waitFor();
}
const click=(p,name)=>button(p,name).click();
const wait=(p,name)=>p.locator('main').getByText(name,{exact:true}).first().waitFor();
const file=(name,mimeType,buffer)=>({name,mimeType,buffer});
async function open(p,name){
 await click(p,'Home');
 await p.locator('.launchGrid').getByRole('button',{name,exact:true}).click();
}
async function download(p,name){
 const [d]=await Promise.all([p.waitForEvent('download'),click(p,name)]);
 const bytes=fs.readFileSync(await d.path());await d.delete();return bytes
}
const accounts=[],errors=[];
async function session(name,width){
 const p=await browser.newPage({viewport:{width,height:820}});
 p.setDefaultTimeout(7500);
 p.on('pageerror',e=>errors.push(e.message));
 accounts.push(p);
 if(name==='owner')await require('./drive_sync.cjs').install(p);
 await p.goto(base);
 if(name==='owner')await signIn(p,true);
 else{
  await p.locator('[name=user]').fill(name);
  await p.locator('[name=password]').fill(password);
  await click(p,'Sign in');
  await button(p,'Sign out').waitFor();
  assert.equal(await button(p,'Control Centre').count(),0);
 }
 return p
}
async function narrow(p){
 await p.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r))));
 assert(await p.evaluate(()=>document.body.scrollWidth<=innerWidth),'Content overflows phone screen');
}
(async()=>{
 assert.equal(process.platform,'win32');
 await start();browser=await chromium.launch(process.env.TEST_CHROMIUM?{executablePath:process.env.TEST_CHROMIUM,headless:true}:{channel:'msedge'});
 const owner=await session('owner',1120);
 await click(owner,'Control Centre');await click(owner,'People');
 for(const [user,role] of [['ada','member'],['sam','viewer']]){
  await owner.locator('.new [name=user]').fill(user);
  await owner.locator('.new [name=password]').fill(password);
  await owner.locator('.new [name=role]').selectOption(role);
  await click(owner,'Add user');await owner.getByLabel('Role for '+user).waitFor();
 }
 const member=await session('ada',390),viewer=await session('sam',360);
 console.log('Created owner, member and viewer in separate profiles');
 await open(member,'Photos');
 await member.getByLabel('Album name').fill('Coast');
 await click(member,'Create album');
 const png=Buffer.from(await member.evaluate(()=>{
  const c=document.createElement('canvas');c.width=36;c.height=22;
  const ctx=c.getContext('2d');ctx.fillStyle='#008967';ctx.fillRect(0,0,36,22);return c.toDataURL().split(',')[1]
 }),'base64');
 await member.locator('input[aria-label="Add photos"]:enabled').setInputFiles(file('tide.png','image/png',png));
 await member.locator('.gallery img').click();
 await member.locator('.preview img').waitFor();
 assert.equal(await member.locator('.preview img').evaluate(async i=>{await i.decode();return i.naturalWidth}),36);
 await narrow(member);await click(member,'Close photo');
 await open(owner,'Drive');await wait(owner,'No folders yet.');
 await require('./drive_sync.cjs')(owner,click,file);
 await require('./photo_gallery.cjs')(owner,click,open,narrow);
 await open(viewer,'Photos');await wait(viewer,'No albums yet.');
 await open(member,'Drive');await member.locator('.dir').filter({hasText:'Coast'}).click();
 await click(member,'Send file');
 await member.getByLabel('Recipient username').fill('sam');
 await member.getByLabel('Access lasts').selectOption('900');
 await narrow(member);
 await click(member,'Send to account');
 await member.locator('summary').filter({hasText:'File transfers'}).click();
 await button(member,'Cancel transfer').waitFor();
 await click(viewer,'Home');await click(viewer,'1 file transfer waiting');
 await wait(viewer,'No folders yet.');
 assert.deepEqual(await download(viewer,'Download transfer'),png);
 await narrow(viewer);
 await click(member,'Cancel transfer');await wait(member,'Transfer ended.');
 await click(viewer,'Refresh Drive');
 await button(viewer,'Download transfer').waitFor({state:'detached'});
 await open(viewer,'Photos');await wait(viewer,'No albums yet.');
 console.log('Phone recipient downloaded exact bytes without folder access. Sender cancellation passed.');
 await member.getByLabel('Private subfolder').fill('Private tide notes');await click(member,'Create subfolder');
 await click(member,'Up to Coast');
 await member.locator('main summary').filter({hasText:'Sharing and storage'}).click();
 await member.locator('[name=username]').fill('sam');await click(member,'Save access');
 await button(member,'Revoke').waitFor();await narrow(member);
 await click(viewer,'Refresh Photos');await viewer.locator('.album').filter({hasText:'Coast'}).click();
 await viewer.locator('.gallery img').waitFor();await narrow(viewer);
 await click(viewer,'Open in Drive');await button(viewer,'Download').waitFor();
 await click(viewer,'All folders');
 await viewer.getByLabel('Search Drive').fill('Private tide notes');
 await wait(viewer,'No matching folders or files.');
 await viewer.getByLabel('Search Drive').fill('TIDE.PNG');
 await viewer.locator('.dir').filter({hasText:'tide.png'}).click();
 await button(viewer,'Download').waitFor();await narrow(viewer);
 assert.equal(await button(viewer,'Send file').count(),0);
 await click(viewer,'Open in Photos');
 await viewer.locator('.gallery img').waitFor();await narrow(viewer);
 assert.equal(await viewer.getByLabel('Add photos').count(),0);
 await open(viewer,'Drive');await viewer.locator('.dir').filter({hasText:'Coast'}).click();
 await button(viewer,'Download').waitFor();
 assert.equal(await viewer.locator('main').getByText('Private tide notes').count(),0);
 assert.equal(await viewer.getByLabel('Upload to Drive').count(),0);
 assert.deepEqual(await download(viewer,'Download'),png);
 await click(member,'Revoke');await wait(member,'Access removed.');
 await click(viewer,'Refresh Drive');await wait(viewer,'No folders yet.');
 await click(member,'Move to bin');await click(member,'Recycle bin');await click(member,'Restore');
 await click(member,'Back to files');assert.deepEqual(await download(member,'Download'),png);
 // Share only a child folder. Its private parent must remain unreachable.
 await member.locator('.dir').filter({hasText:'Private tide notes'}).click();
 await member.locator('main summary').filter({hasText:'Sharing and storage'}).click();
 await member.locator('[name=username]').fill('sam');await click(member,'Save access');
 await button(member,'Revoke').waitFor();
 const content=Buffer.alloc(2*1024*1024+333,65);content.fill(66,1024*1024);content.fill(67,2*1024*1024);
 const sample=bytes=>file('journal.bin','application/octet-stream',bytes);
 const part='**/api/drive/*/1';
 await member.route(part,route=>route.abort('connectionreset'),{times:1});
 await member.locator('input[aria-label="Upload to Drive"]:enabled').setInputFiles(sample(content));
 const resume=member.locator('input[aria-label="Resume"]:enabled');
 await resume.waitFor({state:'attached'});await button(member,'Retry upload').waitFor();
 await click(viewer,'Refresh Drive');await viewer.locator('.dir').filter({hasText:'Private tide notes'}).click();
 await wait(viewer,'No files here yet.');
 assert.equal(await button(viewer,'Up to Coast').count(),0);
 const other=Buffer.from(content);other[123]=68;
 await resume.setInputFiles(sample(other));
 await member.locator('main').getByText('Saved parts do not match.',{exact:false}).waitFor();
 await click(member,'Retry upload');await wait(member,'Uploaded journal.bin');
 await click(viewer,'Refresh Drive');
 assert.deepEqual(await download(viewer,'Download'),content);
 await click(member,'Revoke');await wait(member,'Access removed.');
 await click(viewer,'Refresh Drive');await wait(viewer,'No folders yet.');
 console.log('Isolated child share, partial upload privacy, mismatched resume rejection and exact bytes passed');
 console.log('Private album, decoded photo, read grant, nested privacy, revoke, bin and restore passed');
 await member.route('**/api/chat?*',route=>route.abort('connectionreset'),{times:1});
 await open(member,'Chat');await click(member,'Retry now');await member.getByLabel('Message',{exact:true}).fill('Meet by the sea');
 await click(member,'Send');await wait(member,'Meet by the sea');
 await open(viewer,'Chat');await wait(viewer,'Meet by the sea');await narrow(viewer);
 assert.equal(await viewer.locator('textarea').count(),0);
 await open(owner,'Chat');
 const ada=owner.locator('.threadList button').filter({hasText:'ada'});
 await ada.waitFor();
 const activity=ada.locator('[aria-label="New activity"]');
 assert.equal(await activity.count(),0);
 await member.locator('.threadList button').filter({hasText:'owner'}).click();
 await member.getByLabel('Message',{exact:true}).fill('Meet after the rehearsal');await click(member,'Send');await wait(member,'Meet after the rehearsal');
 await activity.waitFor({state:'attached',timeout:15000});
 await ada.click();
 await activity.waitFor({state:'detached'});
 await wait(owner,'Meet after the rehearsal');assert.equal(await viewer.getByRole('log').getByText('Meet after the rehearsal',{exact:true}).count(),0);
 console.log('Room, viewer read only and direct message passed');
 await open(owner,'Sites');await owner.getByLabel('Site name').fill('Garden');
 await owner.getByLabel('HTML document').setInputFiles(file('garden.html','text/html',Buffer.from('<h1>Our garden</h1>')));
 await click(owner,'Save draft');await button(owner,'Publish draft').waitFor();
 await open(viewer,'Sites');await wait(viewer,'No sites published yet.');
 assert.equal(await button(viewer,'Open site').count(),0);
 await click(owner,'Publish draft');await click(owner,'Confirm publish draft');await button(owner,'Unpublish').waitFor();
 await click(viewer,'Refresh sites');await click(viewer,'Open site');
 await viewer.frameLocator('iframe').getByText('Our garden').waitFor();await narrow(viewer);
 await click(viewer,'Close site');await click(owner,'Unpublish');await click(owner,'Confirm unpublish');
 await button(owner,'Republish').waitFor();await click(viewer,'Refresh sites');
 await wait(viewer,'No sites published yet.');
 console.log('Draft, publish, rendered page and unpublish passed');
 await open(member,'Files');const payload=Buffer.from('Shared test bytes');
 await member.locator('input[aria-label="Upload file"]:enabled').setInputFiles(file('details.txt','text/plain',payload));
 await button(member,'Download details.txt').waitFor();
 await member.locator('input[aria-label="Upload file"]:enabled').setInputFiles(file('details.txt','text/plain',payload));
 await member.getByText('A shared file already has this name.',{exact:false}).waitFor();
 await open(viewer,'Files');
 assert.deepEqual(await download(viewer,'Download details.txt'),payload);
 await narrow(viewer);assert.equal(await viewer.getByLabel('Upload file').count(),0);
 assert.equal(await button(viewer,'Delete details.txt').count(),0);
 await open(owner,'Files');await click(owner,'Delete details.txt');await click(owner,'Delete permanently');
 await wait(owner,'No files shared yet');
 await open(viewer,'Files');await wait(viewer,'No files shared yet');
 await click(owner,'Control Centre');await click(owner,'People');
 await viewer.bringToFront();
 await owner.locator('.row').filter({hasText:'sam'}).getByRole('button',{name:'Disable'}).click();
 await button(viewer,'Sign in').waitFor({timeout:12500});
 assert.deepEqual(errors,[]);
 console.log('Files upload, download, removal and disabled viewer sign-out passed');
})().catch(async e=>{
 console.error(e.stack,errors);
 for(const p of accounts)if(!p.isClosed())console.error((await p.locator('body').innerText()).slice(-320));
 process.exitCode=1
}).finally(async()=>{
 await browser?.close();await stop();fs.rmSync(profile,{recursive:true,force:true,maxRetries:3})
});
