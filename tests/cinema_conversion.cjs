// Run with node tests/cinema_conversion.cjs after npm ci here and in tools/browser.
// In-memory browser fixture. No hub, real files, credentials or outbound requests.
const assert=require("node:assert/strict");
const path=require("node:path");
const {buildSync}=require("esbuild");
const {chromium}=require("../tools/browser/node_modules/playwright-core");
const root=path.resolve(__dirname,"..");
const fixture='https://cinema.invalid/';
const bundle=buildSync({absWorkingDir:root,bundle:true,write:false,outdir:"dist",loader:{".html":"text"},
  stdin:{loader:"tsx",resolveDir:root,contents:`
    import React from "react";
    import {createRoot} from "react-dom/client";
    import {Cinema} from "./web/Cinema";
    import "./web/app.css";
    localStorage.setItem("cinema.stills","off");
    const requests=window.requests=[];
    const pending=window.pending=[];
    const request=async(path,init={})=>{
      if(path.startsWith("cinema/compatible")){
        requests.push({path,method:init.method,body:JSON.parse(init.body)});
        return new Promise((resolve,reject)=>pending.push((result,code)=>{
          if(code>=400)reject(new Error("Conversion no longer available."));
          else resolve(code===204?new Response(null,{status:204}):Response.json(result));
        }));
      }
      if(path.startsWith("cinema/stop/")){
        requests.push({path,method:init.method});
        return new Response(null,{status:204});
      }
      if(path.startsWith("cinema/media"))return Response.json({online:true,configured:true,items:[
        {name:"Legacy.avi",size:10000000,compatible:true,id:7,folder:"Movies"}]});
      return Response.json(path==="cinema/autoplay"?false:[]);
    };
    createRoot(document.getElementById("root")).render(<Cinema request={request} queue={{current:Promise.resolve()}}
      history={new Map()} url={location.origin} viewer={true} rememberPage={()=>{}}/>);
  `}});
const asset=ext=>bundle.outputFiles.find(file=>file.path.endsWith(ext)).text;
const movie={id:7,source:"disk"},token="a".repeat(64),key="b".repeat(64);
const initial={path:"cinema/compatible",method:"POST",body:{...movie,start:true}};
const poll={...initial,body:movie};
const cancel={path:"cinema/compatible/cancel",method:"POST",body:{...movie,cancelToken:token}};
const release={path:"cinema/stop/"+key,method:"POST"};
async function test(browser,width){
 const errors=[];
 const page=await browser.newPage({viewport:{width,height:780},serviceWorkers:"block"});
 const button=name=>page.getByRole("button",{name,exact:true});
 const screen=page.locator(".screening");
 const stop=button("Stop conversion");
 const back=()=>button("Back to details").click();
 const calls=()=>page.evaluate(()=>window.requests);
 async function open(){
   await page.locator(".titleSheet").getByRole("button",{name:"Play",exact:true}).click();
   await page.waitForFunction(()=>window.pending.length===1);
   assert.deepEqual((await calls()).at(-1),initial);
 }
 const reply=(value,code=200)=>page.evaluate(([value,code])=>window.pending.shift()(value,code),[value,code]);
 try{
   page.setDefaultTimeout(8000);
   page.on("pageerror",error=>errors.push(error.message));
   await page.route("**/*",route=>{
     if(route.request().url()===fixture)return route.fulfill({contentType:"text/html",body:"<!doctype html><div id=root></div>"});
     errors.push("Unexpected fetch");return route.abort();
   });
   await page.goto(fixture);
   await page.addStyleTag({content:asset(".css")});
   await page.addScriptTag({content:asset(".js")});
   await button("Details for Legacy.avi").first().click();
   for(const result of [{waiting:true,cancelToken:token},{percent:37},{percent:37,cancelToken:"invalid"}]){
     await open();await reply(result);
     await screen.getByText(result.waiting?/Waiting for another conversion/:/37%/).waitFor();
     assert.equal(await stop.count(),0);
     await back();
   }
   assert.deepEqual(await calls(),[initial,initial,initial]);
   await open();await reply({percent:18,cancelToken:token});await stop.waitFor();
   assert(await stop.evaluate(b=>b.getBoundingClientRect().right<=innerWidth&&b.getBoundingClientRect().left>=0));
   assert(!await screen.locator("video").isVisible());
   await page.waitForFunction(()=>window.pending.length===1);
   assert.deepEqual((await calls()).at(-1),poll);
   await stop.evaluate(b=>{b.click();b.click()});
   await screen.getByText("Stopping conversion…").waitFor();
   assert.deepEqual((await calls()).slice(4),[poll,cancel]);
   // A playback key may arrive from a poll that was already in flight.
   await reply({key});await reply(null,204);
   await screen.getByText(/Conversion stopped/).waitFor();
   assert.deepEqual((await calls()).at(-1),release);
   assert.equal(await screen.locator("video").getAttribute("src"),null);
   await back();await open();await reply({cancelToken:token});
   await stop.click();await reply(null,409);
   await screen.getByText(/Couldn’t confirm/).waitFor();
   await back();await open();await reply({cancelToken:token});
   await stop.click();await back(); // No waiting for a POST or a stale key.
   await reply(null,204);
   await open();await reply(null,410);
   await screen.getByText("Conversion no longer available.").waitFor();
   await page.waitForTimeout(2700);
   assert.deepEqual((await calls()).slice(6),[release,initial,cancel,initial,cancel,initial]);
   assert.deepEqual(errors,[]);
   console.log(width,"conversion permissions, Back, duplicate stop, stale poll, restart and conflict passed");
 }finally{await page.close()}
}
async function main(){
 const browser=await chromium.launch({headless:true,args:["--disable-background-networking","--host-resolver-rules=MAP * ~NOTFOUND"],
   ...(process.env.TEST_CHROMIUM?{executablePath:process.env.TEST_CHROMIUM}:{channel:"msedge"})});
 try{for(const width of [1280,320])await test(browser,width)}
 finally{await browser.close()}
}
main().catch(error=>{console.error(error);process.exitCode=1});
