// Exercise the real browser filesystem in a disposable origin. Only the OS picker and timer are substituted.
const assert=require('node:assert/strict');
module.exports=async function driveSync(page,click,file){
 const dir=page.locator('.folderSync');
 const put=async(name,text)=>page.evaluate(async([name,text])=>{
  const f=await window.syncRoot.getFileHandle(name,{create:true});
  const stream=await f.createWritable();await stream.write(text);await stream.close()
 },[name,text]);
 const read=name=>page.evaluate(async name=>(await (await window.syncRoot.getFileHandle(name)).getFile()).text(),name);
 await page.locator('[name=folderName]').fill('Drafts');
 await click(page,'Create folder');
 await dir.locator('summary').waitFor();
 const upload=async(name,body)=>{
  await page.locator('input[aria-label="Upload to Drive"]:enabled').setInputFiles(file(name,'text/plain',Buffer.from(body)));
  await page.getByText('Uploaded '+name,{exact:true}).waitFor();
 };
 await upload('received.txt','from the hub');
 await upload('report.txt','original');
 await page.evaluate(async()=>{
  window.syncRoot=await (await navigator.storage.getDirectory()).getDirectoryHandle('device',{create:true});
 });
 await put('report.txt','modified');
 await put('outgoing.txt','x'.repeat(1048581));
 await put('.private.txt','never send');
 await dir.locator('summary').click();
 await click(page,'Choose folder and review');
 await dir.getByText('2 to copy · 1 conflicts · 1 skipped').waitFor();
 assert.equal(await page.locator('.drive .row').count(),2);
 await click(page,'Sync once');
 await dir.getByText('0 to copy · 1 conflicts · 1 skipped').waitFor();
 assert.equal(await read('received.txt'),'from the hub');
 assert.equal(await read('report.txt'),'modified');
 const row=name=>page.locator('.drive .row').filter({hasText:name});
 assert.equal(await row('private.txt').count(),0);
 const bytes=async name=>{
  const [d]=await Promise.all([page.waitForEvent('download'),row(name).getByRole('button',{name:'Download',exact:true}).click()]);
  const data=require('node:fs').readFileSync(await d.path());await d.delete();return data
 };
 assert.deepEqual(await bytes('outgoing.txt'),Buffer.alloc(1048581,120));
 assert.equal((await bytes('report.txt')).toString(),'original');
 await click(page,'Save separate copies');
 await row('report (device ').waitFor();
 assert.equal((await bytes('report (device ')).toString(),'modified');
 const copy=await page.evaluate(async()=>{for await(const name of window.syncRoot.keys())if(name.startsWith('report (hub '))return name});
 assert.equal(await read(copy),'original');
 await click(page,'Review again');
 await click(page,'Sync every minute');
 await dir.getByText(/Checking every minute/).waitFor();
 await put('late.txt','after startup');
 await page.evaluate(async()=>{await window.syncRoot.removeEntry('received.txt');window.checkSync()});
 await row('late.txt').waitFor();
 await dir.getByText(/Checking every minute/).waitFor();
 assert.equal(await page.evaluate(async()=>{for await(const name of window.syncRoot.keys())if(name==='received.txt')return true;return false}),false);
 await click(page,'Stop sync');
 await put('broken.txt','b'.repeat(1048578));
 await click(page,'Choose folder and review');
 await dir.getByText('To Drive · broken.txt').waitFor();
 await page.route('**/api/drive/*/1',r=>r.abort('connectionreset'),{times:1});
 await click(page,'Sync once');
 await dir.getByRole('alert').waitFor();
 await row('broken.txt').getByLabel('Resume').waitFor({state:'attached'});
 await row('broken.txt').getByLabel('Resume').setInputFiles(file('broken.txt','text/plain',Buffer.alloc(1048578,98)));
 await page.getByText('Uploaded broken.txt',{exact:true}).waitFor();
 assert.deepEqual(await bytes('broken.txt'),Buffer.alloc(1048578,98));
 await click(page,'All folders');
 console.log('Two-way folder sync, byte equality, conflict copies, skipped files, next scan, local deletion and interrupted sync resume passed');
};
module.exports.install=async page=>{
 await page.addInitScript(()=>{
  window.showDirectoryPicker=async()=>window.syncRoot;
  const timer=window.setTimeout;
  window.setTimeout=function(fn,ms,...args){
   if(ms===60000&&window.syncRoot){
    window.checkSync=fn;
   }
   return timer.call(window,fn,ms,...args)
  }
 })
};
