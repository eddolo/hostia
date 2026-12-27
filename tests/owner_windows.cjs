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
const profile=fs.mkdtempSync(path.join(os.tmpdir(),'hostia-signin-'));
const env=Object.fromEntries(Object.entries(process.env).filter(([name])=>!/^HOSTIA_/i.test(name)));
env.LOCALAPPDATA=profile;
let hub,browser;
async function start(directory=folder){
  hub=spawn(path.join(directory,'hostia-hub.exe'),[],{env,windowsHide:true});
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
(async()=>{
  assert.equal(process.platform,'win32');
  // An optional earlier portable build exercises migration of a real saved profile.
  await start(process.argv[4]?path.resolve(process.argv[4]):folder);
  browser=await chromium.launch(process.env.TEST_CHROMIUM?{executablePath:process.env.TEST_CHROMIUM,headless:true}:{channel:'msedge'});
  const page=await browser.newPage();
  page.setDefaultTimeout(8500);
  // Exercise Mac-specific wording using the same packaged web client. The
  // underlying host remains Windows. Native Mac checks run separately.
  await page.route('**/api/status',async route=>{
    const response=await route.fetch();
    await route.fulfill({response,json:{...await response.json(),platform:'macos'}});
  });
  await page.goto(base);
  if(process.argv[4])assert.equal((await page.request.get(base+'/api/status').then(r=>r.json())).version,'1.1.0');
  await page.getByText('The Mac preview stores data without encryption.',{exact:false}).waitFor();
  await signIn(page,true);
  await button(page,'Control Centre').click();
  await button(page,'Backups').click();
  await page.locator('.backup').getByText('cannot unlock encrypted hubs.',{exact:false}).waitFor();
  assert.doesNotMatch(await page.locator('.backup').innerText(),/--protect|Protect Hostia|Restore backup.cmd/);
  await page.unroute('**/api/status');
  console.log('Mac preview setup and backup warnings passed in simulated platform view');
  await stop();
  await start();
  await page.reload();
  await button(page,'Sign out').waitFor();
  console.log('Saved owner returned after process restart');
  await require('./updates.cjs')(page);
  let dropped=false;
  await page.route('**/api/local-login',async route=>{
    if(!dropped){dropped=true;await route.abort('connectionreset')}
    else await route.continue();
  });
  await page.reload();
  await button(page,'Sign out').waitFor();
  assert(dropped);
  console.log('Recovered after a dropped saved sign-in request');
  await page.unroute('**/api/local-login');
  let failures=0;
  await page.route('**/api/local-login',async route=>{
    failures++;
    await route.abort('connectionreset');
  });
  await page.reload();
  await button(page,'Sign in').waitFor({timeout:16000});
  assert.equal(failures,4);
  await page.unroute('**/api/local-login');
  await page.reload();
  await button(page,'Sign out').waitFor();
  console.log('Retries bounded, reload recovered saved sign-in');
  const second=await browser.newPage();
  second.setDefaultTimeout(8500);
  await second.goto(base);
  await signIn(second);
  await button(page,'Control Centre').click();
  await button(page,'Settings').click();
  const other=page.locator('.savedOwner').filter({hasText:'Signed in'});
  const current=page.locator('.savedOwner').filter({hasText:'This profile'});
  await button(other,'Rename').click();
  await other.getByLabel('Profile name').fill('Study browser');
  await button(other,'Save name').click();
  await other.getByText('Study browser',{exact:true}).waitFor();
  await button(other,'Set expiry').click();
  await other.getByRole('combobox').selectOption('24');
  await button(other,'Save limit').click();
  await other.getByText(/Expires · (?!No time limit)/).waitFor();
  await page.setViewportSize({width:365,height:820});
  assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1));
  await page.setViewportSize({width:1100,height:820});
  await stop();await start();
  await second.reload();await button(second,'Sign out').waitFor();
  await page.reload();await button(page,'Control Centre').click();await button(page,'Settings').click();
  await other.getByText('Study browser',{exact:true}).waitFor();
  await other.getByText(/Expires · (?!No time limit)/).waitFor();
  assert.equal(await button(current,'Forget profile').count(),0);
  await button(other,'Forget profile').click();
  await button(other,'Confirm removal').click();
  await button(second,'Sign in').waitFor();
  await current.waitFor();
  assert.equal(await page.locator('.savedOwner').count(),1);
  await second.reload();await button(second,'Sign in').waitFor();
  await signIn(second);
  console.log('One named owner profile retained its limit after restart and was revoked independently');
  page.once('dialog',d=>d.accept());
  await button(page,'Forget all saved owner sign-ins').click();
  await page.getByText('Saved sign-ins cleared.',{exact:false}).first().waitFor();
  await button(second,'Sign in').waitFor();
  await button(page,'Sign out').waitFor();
  await stop();
  await start();
  for(const tab of [page,second]){
    await tab.reload();
    await button(tab,'Sign in').waitFor();
  }
  console.log('Forget all removed both profiles across restart');
  await signIn(page);
  await button(page,'Sign out').click();
  await button(page,'Sign in').waitFor();
  await page.reload();
  await button(page,'Sign in').waitFor();
  console.log('Explicit sign out survived reload');
  await signIn(page);
  await button(page,'Control Centre').click();
  await button(page,'Settings').click();
  await page.locator('.hubTimers select').first().selectOption('idle');
  await button(page,'Save settings').click();
  await page.locator('.hubTimers').getByText('Settings saved.',{exact:false}).waitFor();
  await stop();
  await start();
  await page.reload();
  await button(page,'Sign in').waitFor();
  console.log('Timed sign-out cleared saved owner access');
  await page.route('**/api/status',async route=>{
    const response=await route.fetch();
    await route.fulfill({response,json:{...await response.json(),version:'0.99.0-test'}});
  });
  await page.reload();
  await page.locator('.waiting').filter({hasText:'hub 0.99.0-test differ'}).waitFor();
  assert(!(await page.locator('.waiting').innerText()).includes('Hostia 0.46'));
  console.log('Version mismatch identifies running hub');
})().catch(e=>{console.error(e);process.exitCode=1}).finally(async()=>{
  await browser?.close();
  await stop();
  if(path.dirname(profile)===path.resolve(os.tmpdir())&&path.basename(profile).startsWith('hostia-signin-'))
    fs.rmSync(profile,{recursive:true,force:true,maxRetries:2});
});
