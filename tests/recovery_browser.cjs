// Disposable Windows hub and headless Chromium. Pass the package folder and compiled port.
const {spawn}=require('node:child_process');
const {once}=require('node:events');
const fs=require('node:fs'),path=require('node:path'),os=require('node:os');
const assert=require('node:assert/strict');
const folder=path.resolve(process.argv[2]);
const {chromium}=require(path.join(folder,'TV-Browser/node_modules/playwright-core'));
const base='http://127.0.0.1:'+Number(process.argv[3]);
const profile=fs.mkdtempSync(path.join(os.tmpdir(),'hostia-kit-'));
const env=Object.fromEntries(Object.entries(process.env).filter(([name])=>!/^HOSTIA_/i.test(name)));
env.LOCALAPPDATA=profile;
const first='Test owner only 17',next='Test owner only 24';
let browser;
const hub=spawn(path.join(folder,'hostia-hub.exe'),[],{env,windowsHide:true});
(async()=>{
 try{
  const [line]=await Promise.race([once(hub.stdout,'data'),once(hub,'exit').then(()=>{throw Error('Port unavailable')})]);
  assert(String(line).includes(base));
  browser=await chromium.launch({executablePath:process.env.TEST_CHROMIUM||undefined,headless:true});
  const p=await browser.newPage({viewport:{width:1100,height:820}});
  p.setDefaultTimeout(9500);
  const btn=name=>p.getByRole('button',{name,exact:true});
  const fill=(name,value)=>p.locator('input[name='+name+']').fill(value);
  const fits=async()=>assert(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1),'Horizontal overflow');
  async function help(standalone=false){
   if(!standalone){await p.locator('.manual input').waitFor({state:'attached'});await p.keyboard.press('F1')}
   const guide=p.locator('.manual');
   const input=guide.locator('input[type=search]');
   await input.fill('recovery kit');
   const topic=guide.locator('details').filter({hasText:'Forgotten passwords and recovery kits'}).first();
   await topic.locator('p').first().waitFor();
   assert(await topic.evaluate(t=>t.open));
   await input.fill('unmatchedtestterm');
   assert(await topic.isHidden());
   await input.fill('');
   await topic.locator('summary').click();
   await topic.locator('p').first().waitFor();
   if(!standalone)await p.keyboard.press('Escape');
  }
  await p.context().setOffline(true);
  await p.goto(require('node:url').pathToFileURL(path.join(folder,'Hostia-Guide.html')).href);
  await help(true);
  await p.context().setOffline(false);
  await p.goto(base);
  await help();
  await p.getByPlaceholder('Home server').fill('Example');
  await btn('Continue').click();
  await fill('user','owner');await fill('password',first);await fill('confirm',first);
  await p.locator('[name=stay]').check();
  await btn('Create hub').click();
  await btn('Control Centre').click();
  await help();
  await btn('Troubleshoot hub checks').click();
  await p.locator('#hub-check[open] summary').first().waitFor();
  await p.keyboard.press('Escape');
  await btn('People').click();
  await fill('user','guest');await fill('password',first);await btn('Add user').click();
  const card=p.locator('.passwordCard');
  await card.locator('select').selectOption('guest');
  await btn('Reset password').click();
  await card.getByText("Active sessions for guest",{exact:false}).waitFor();
  for(const [name,value] of Object.entries({password:first,next,confirm:next}))await card.locator('input[name='+name+']').fill(value);
  await btn('Reset password').click();
  await card.getByText('Password changed for guest.',{exact:false}).waitFor();
  await btn('Security').click();
  await btn('Create recovery kit').click();await fill('password',first);await btn('Create recovery kit').click();
  const key=await p.getByLabel('Owner recovery key',{exact:true}).inputValue();
  assert.equal(key.replaceAll('-','').length,64);
  await p.setViewportSize({width:365,height:810});await fits();
  await btn('I saved the key').click();
  await btn('Sign out').click();
  await btn('Forgot owner password?').click();
  await fits();
  await fill('key',key);await fill('next',next);await fill('confirm',first);
  await btn('Reset owner password').click();
  await p.getByText('The new passwords don’t match.').waitFor();
  await fill('confirm',next);await btn('Reset owner password').click();
  await btn('Sign in').waitFor();await fits();
  await fill('user','owner');await fill('password',next);await btn('Sign in').click();
  await btn('Security').click();
  await p.getByText('Owner recovery kit · Not set up').waitFor();
  await btn('Change password').click();await fits();
  await fill('password',next);await fill('next',first);await fill('confirm',first);await btn('Change password').click();
  await btn('Sign in').waitFor();
  await p.context().setOffline(true);
  await help();
  console.log('Offline guide, pre-login, dashboard and disconnected help passed');
  console.log('Owner setup, kit, mismatch, recovery, sign-in and password change passed at 1100 and 365 px');
 } finally{
  await browser?.close();
  if(hub.exitCode===null){const ended=once(hub,'exit');hub.kill();await ended}
  fs.rmSync(profile,{recursive:true,force:true});
 }
})().catch(e=>{console.error(e.message);process.exitCode=1});
