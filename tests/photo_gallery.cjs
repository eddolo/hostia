const assert=require('node:assert/strict');
module.exports=async function gallery(page,click,open,narrow){
 await open(page,'Photos');
 await page.getByLabel('Album name').fill('Studio');
 await click(page,'Create album');
 await page.getByRole('button',{name:'Back up a folder'}).waitFor();
 await page.evaluate(async()=>{
  const root=window.syncRoot=await (await navigator.storage.getDirectory()).getDirectoryHandle("camera",{create:true});
  const child=await root.getDirectoryHandle('weekend',{create:true});
  const hidden=await root.getDirectoryHandle('.hidden',{create:true});
  window.samplePhoto=async(dir,n,name)=>{
   const c=document.createElement('canvas');c.width=80;c.height=40;
   const ctx=c.getContext('2d');ctx.fillStyle='rgb('+n+',55,62)';ctx.fillRect(0,0,80,40);
   const file=await dir.getFileHandle(name||('frame '+n+'.png'),{create:true});
   const sink=await file.createWritable();
   await sink.write(await new Promise(resolve=>c.toBlob(resolve)));await sink.close()
  };
  await window.samplePhoto(root,1);
  for(let i=2;i<32;i++)await window.samplePhoto(child,i);
  await window.samplePhoto(child,1,'duplicate.png');
  await window.samplePhoto(hidden,88);
  const excluded=await root.getDirectoryHandle('do not import',{create:true});
  await window.samplePhoto(excluded,89);
  await excluded.getFileHandle('.nomedia',{create:true});
  window.photoReads=[];
  const read=File.prototype.arrayBuffer;
  File.prototype.arrayBuffer=function(){
    if(this.name.endsWith('.png'))window.photoReads.push(this.name);
    return read.call(this)
  }
 });
 const start=async()=>{
   page.once('dialog',d=>d.accept());
   await click(page,'Back up a folder')
 };
 const checked=pattern=>page.locator('.photos [role=status]').filter({hasText:pattern}).waitFor({timeout:20000});
 await start();await checked(/1 added · 0 duplicates/);
 const tiles=page.locator('.gallery button');
 assert.equal(await tiles.count(),1);
 await click(page,'Stop backup');
 await page.getByLabel('Include subfolders').check();
 await start();await checked(/30 added · 2 duplicates/);
 assert.equal(await tiles.count(),31);
 await page.evaluate(async()=>{window.photoReads=[];await window.samplePhoto(window.syncRoot,32);await window.checkSync()});
 assert.deepEqual(await page.evaluate(()=>window.photoReads),['frame 32.png']);
 await checked(/1 added · 32 duplicates/);
 assert.equal(await tiles.count(),32);
 await click(page,'Scan now');
 await checked(/0 added · 33 duplicates/);
 assert.equal(await page.evaluate(()=>window.photoReads.length),34);
 // Drop the first chunk for one new photo. Its unfinished record must not block the next one.
 await page.route('**/api/drive/*/*',route=>route.request().method()==='POST'?route.abort():route.continue());
 await page.evaluate(async()=>{await window.samplePhoto(window.syncRoot,33);await window.checkSync()});
 await page.unroute('**/api/drive/*/*');
 await page.locator('.photos [role=alert]').filter({hasText:'unfinished uploads'}).waitFor();
 await page.evaluate(async()=>window.samplePhoto(window.syncRoot,34));
 await start();
 await checked(/1 added · 33 duplicates/);
 await page.locator('.photos [role=alert]').filter({hasText:'1 unfinished'}).waitFor();
 assert.equal(await tiles.count(),33);
 await click(page,'Stop backup');
 await page.setViewportSize({width:390,height:820});
 await page.getByLabel('Sort photos').selectOption('name');
 await tiles.nth(24).click();
 const photo=page.locator('dialog.preview img');
 await page.locator('dialog.preview img[alt="frame 25.png"]').waitFor();
 await page.keyboard.press('ArrowRight');
 await page.locator('dialog.preview img[alt="frame 26.png"]').waitFor();
 await click(page,'Previous photo');
 await page.locator('dialog.preview img[alt="frame 25.png"]').waitFor();
 await narrow(page);
 await page.locator('.fullPhoto').evaluate(el=>{
   const point=x=>new Touch({identifier:1,target:el,clientX:x,clientY:120});
   el.dispatchEvent(new TouchEvent('touchstart',{bubbles:true,touches:[point(280)]}));
   el.dispatchEvent(new TouchEvent('touchend',{bubbles:true,changedTouches:[point(90)]}))
 });
 await page.locator('dialog.preview img[alt="frame 26.png"]').waitFor();
 await page.keyboard.press('Escape');
 await page.waitForFunction(()=>document.activeElement?.getAttribute('aria-label')==='frame 25.png');
 await page.getByLabel('Find photos').fill('frame 31');
 assert.equal(await tiles.count(),1);
 await tiles.first().click();
 await photo.waitFor();
 assert.equal(await photo.getAttribute('alt'),'frame 31.png');
 await click(page,'Close photo');
 await page.setViewportSize({width:1120,height:820});
 console.log('Photo backup, hidden and .nomedia exclusion, cached scans, full recheck, partial uploads and narrow gallery navigation passed')
};
