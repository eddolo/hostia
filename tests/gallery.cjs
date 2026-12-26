// Run after npm ci in tools/browser. Optionally pass a deployed site URL ending in /.
const {chromium}=require('../tools/browser/node_modules/playwright-core');
const assert=require('node:assert/strict');
const local=require('node:url').pathToFileURL(require('node:path').resolve(__dirname,'../docs')).href+'/';
(async()=>{
const b=await chromium.launch({channel:process.env.BROWSER_CHANNEL || 'msedge'});
try{
const p=await b.newPage();p.setDefaultTimeout(10000);
for(const name of ['tv/index.html','index.html']){
 await p.goto((process.argv[2]||local)+name);
 const tour=p.locator('.showcase.ready'),viewer=p.locator('dialog.viewer'),pic=viewer.locator('img');
 const close=viewer.getByRole('button',{name:'Close'}),next=viewer.getByRole('button',{name:'Next screenshot'});
 for(const [width,height] of [[1510,846],[390,844],[320,570],[844,390]]){
  await p.setViewportSize({width,height});
  if(name.startsWith('tv')){
   const hero=p.locator('.television a.zoom');
   await hero.click();await close.waitFor();
   assert.equal(await viewer.locator('button:visible').count(),1);
   await p.keyboard.press('ArrowRight');await p.keyboard.press('ArrowLeft');
   assert.equal(await viewer.locator('strong').textContent(),await hero.getAttribute('data-caption'));
   assert.equal(await pic.getAttribute('src'),await hero.evaluate(a=>a.href));
   await close.click();assert(await hero.evaluate(a=>a===document.activeElement));
  }
  await tour.locator('figure:visible a.zoom').click();
  const links=await tour.locator('a.zoom').evaluateAll(nodes=>nodes.map(n=>n.href));
  const pos=async()=>Promise.all([viewer,next,close].map(el=>el.boundingBox()));
  const start=await pos();
  for(let i=0;i<links.length;i++){
    await pic.evaluate(im=>im.decode());
    assert.equal(await pic.getAttribute('src'),links[i]);
    assert.deepEqual(await pos(),start);
    assert(await viewer.evaluate(d=>d.scrollWidth<=d.clientWidth && d.scrollHeight<=d.clientHeight));
    if(i%2===0)await next.click();else await p.keyboard.press('ArrowRight');
  }
  assert.equal(await pic.getAttribute('src'),links[0]);await p.keyboard.press('Escape');
  console.log(name,width,links.length,'stable');
 }
}
}finally{await b.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
