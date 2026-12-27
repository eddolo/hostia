// Called by owner_windows.cjs after a restart of a disposable packaged hub.
const assert=require("node:assert/strict");
const crypto=require("node:crypto");
const feed="https://eddolo.github.io/hostia/updates.json";
const versions=require("../docs/updates.json");
module.exports=async function checkUpdates(page){
 const click=name=>page.getByRole("button",{name,exact:true}).click();
 const panel=page.locator(".hubUpdates");
 const check=()=>click("Check for updates");
 const message=text=>panel.getByText(text,{exact:false}).first().waitFor();
 const initial=page.viewportSize();
 const observed=[];
 const inspect=r=>{if(r.url()===feed)observed.push(r.headers())};
 page.on("request",inspect);
 await click("Control Centre");await click("Settings");
 await message("Windows x64");
 assert.equal(observed.length,0);
 const current=(await panel.locator('.updateTop span').innerText()).split(" · v")[1];
 if(process.env.HOSTIA_TEST_PUBLIC_FEED==="1"){
  await check();
  await panel.locator('[role=status]').waitFor();
  assert((await panel.innerText()).includes(versions.hub));
  console.log("Public release listing reached in Edge");
 }
 let data=null;
 await page.route(feed,route=>data?route.fulfill({json:data,headers:{"Access-Control-Allow-Origin":"*"}}):route.abort());
 await check();await message("Could not verify");
 data={...versions,hub:"1.2.3/path"};
 await check();await message("Could not verify");
 assert.equal(await panel.locator('a').count(),0);
 data={...versions,hub:'0.0.1'};
 await check();await message("newer than the published");
 assert.equal(await panel.locator('a').count(),0);
 data={...versions,hub:current};
 await check();await message("Up to date");
 const buffer=Buffer.from("Disposable archive bytes");
 const sha256=crypto.createHash("sha256").update(buffer).digest("hex");
 data={...versions,hub:"99.0.0",files:{...versions.files,windows:{sha256,bytes:buffer.length}}};
 await check();await message("Update available");
 const link=panel.locator("a");
 assert.equal(await link.getAttribute("href"),"https://github.com/eddolo/hostia/releases/download/v99.0.0/Hostia-99.0.0-Windows.zip");
 const file=buffer=>panel.locator('input[type=file]').setInputFiles({buffer,name:'test.zip',mimeType:'application/zip'});
 await file(buffer.subarray(1));await message("Size mismatch");
 await file(Buffer.alloc(buffer.length));await message("Checksum mismatch");
 await file(buffer);await message("SHA-256 matches");
 await page.setViewportSize({width:375,height:780});
 await panel.locator("summary").click();
 assert.equal(await panel.locator("code").textContent(),sha256);
 assert(await page.evaluate(()=>document.body.scrollWidth<=innerWidth));
 await page.setViewportSize(initial);
 assert.equal(observed.length,process.env.HOSTIA_TEST_PUBLIC_FEED==="1"?6:5);
 const count=observed.length;
 const onLogin=page.getByRole('checkbox',{name:'Check for updates at owner sign-in',exact:true});
 const landing=page.getByRole('combobox',{name:'After owner sign-in',exact:true});
 assert.equal(await onLogin.isChecked(),false);
 await landing.selectOption('Control Centre');
 await onLogin.check();
 assert.equal(observed.length,count);
 const banner=page.getByRole('button',{name:'Update available · v99.0.0 · Review in Settings'});
 for(let i=0;i<2;i++){
  await page.reload();
  await page.locator('.liveHub').waitFor();
  await banner.waitFor();
  assert.equal(observed.length,count+1);
 }
 await banner.click();
 await onLogin.uncheck();
 await banner.waitFor({state:'hidden'});
 await landing.selectOption('Home');
 await page.reload();
 await page.locator('.launchGrid').waitFor();
 assert.equal(observed.length,count+1);
 console.log("Local startup screen, default-off update reminder, one check across two sign-ins and opt-out passed");
 for(const headers of observed){
  for(const name of ["authorization","cookie","referer"])assert(!headers[name]);
 }
 // Only the platform and CPU are substituted. Use the actual hub login,
 // dashboard version, CSP, release names and sizes from the checked-in feed.
 data={...versions,hub:"99.0.0",mac:"98.0.0",files:{...versions.files,setup:{sha256,bytes:buffer.length}}};
 for(const [platform,arch,suffix] of [
   ["windows","x86_64","v99.0.0/Hostia-99.0.0-Setup.exe"],
   ["linux","x86_64","v99.0.0/Hostia-99.0.0-Linux-x86_64.tar.gz"],
   ["linux","aarch64","v99.0.0/Hostia-99.0.0-Linux-arm64.tar.gz"],
   ["android","aarch64","v99.0.0/Hostia-99.0.0.apk"],
   ["macos","x86_64","v98.0.0-mac-preview/Hostia-macOS-x86_64.zip"],
   ["macos","aarch64","v98.0.0-mac-preview/Hostia-macOS-arm64.zip"]
 ]){
  const before=observed.length;
  await page.route("**/api/status",async route=>{
    const response=await route.fetch();
    await route.fulfill({response,json:{...await response.json(),platform,arch,installed:platform==="windows"}});
  });
  await page.reload();
  await click("Control Centre");await click("Settings");
  assert.equal(await page.getByRole("heading",{name:"Windows sign-in"}).count(),platform==="windows"?1:0);
  if(platform==="windows")await page.getByText(/Pause or resume an existing shortcut/).waitFor();
  assert.equal(observed.length,before);
  await check();await message("Update available");
  if(platform==="windows")await message("Windows Setup is unsigned");
  assert.equal(await link.getAttribute("href"),"https://github.com/eddolo/hostia/releases/download/"+suffix);
  if(platform==="linux"&&arch==="x86_64"){
    await page.getByLabel("I use Docker").check();
    await panel.getByText("Download compose-99.0.0.yaml").waitFor();
    assert((await link.first().getAttribute("href")).endsWith("Hostia-99.0.0-Docker-amd64.tar.gz"));
  }
  await page.unroute("**/api/status");
 }
 console.log("Simulated package selection on Linux x64 and ARM64, Docker, Android and both Mac platforms passed");
 page.off("request",inspect);await page.unroute(feed);
 await click("Home");
 console.log("Opt-in updates, offline, invalid, older, same, newer, file size, checksum and 375px passed");
};

