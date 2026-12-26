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
 for(const headers of observed){
  for(const name of ["authorization","cookie","referer"])assert(!headers[name]);
 }
 page.off("request",inspect);await page.unroute(feed);
 await click("Home");
 console.log("Opt-in updates, offline, invalid, older, same, newer, file size, checksum and 375px passed");
};

