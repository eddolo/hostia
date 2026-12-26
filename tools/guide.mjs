import {readFileSync,writeFileSync,mkdirSync,readdirSync} from 'node:fs';
import {createHash} from 'node:crypto';
import {build} from 'esbuild';
const read=p=>readFileSync(p,'utf8').replaceAll('\r\n','\n');
const version=read('Cargo.toml').match(/^version\s*=\s*"(.+)"$/m)[1];
const body=read('guide/content.html');
const css=read('guide/guide.css');
const targets=['desktop/Cargo.toml','desktop/tauri.conf.json','web/app.tsx','README.md','guide/content.html'];
for(const f of targets)if(!read(f).includes(version))throw Error('Update the release version in '+f);
const commands=readdirSync('.').filter(f=>f.endsWith('.cmd'));
for(const cmd of commands)if(!body.includes(cmd))throw Error('Document the launcher in the offline guide: '+cmd);
if(/<(?:link|script|iframe|img|object|video|audio)\b/i.test(body)||/@import|url\s*\(/i.test(css))
 throw Error('Keep guide markup and styles self-contained');
const digest=paths=>createHash('sha256').update(paths.sort().map(p=>p+'\0'+read(p)).join('\0')).digest('hex');
const files=dir=>readdirSync(dir,{recursive:true,withFileTypes:true}).filter(d=>d.isFile()).map(d=>(d.parentPath+'/'+d.name).replaceAll('\\','/'));
const state={version,app:digest([...files('web'),...files('src'),...files('desktop/src'),'desktop/tauri.conf.json','Cargo.toml','desktop/Cargo.toml','package.json','package-lock.json','Dockerfile','compose.yaml',...files('mac').filter(f=>!f.endsWith('.png')),...files('android'),...files('tv'),...files('cast-remote'),'tools/Hostia.cs','tools/browser/browser.cjs','tools/browser/package-lock.json','tools/cross.sh','hostia.service','hostia-isolation.conf','hostia-isolated.sh',...commands]),guide:digest(['guide/content.html']),support:digest(['guide/guide.css','guide/search.ts','guide/offline.ts'])};
const review='guide/review.json';
if(process.argv.includes('--review')){
 const previous=(()=>{try{return JSON.parse(read(review))}catch(e){if(e.code!=='ENOENT')throw e}})();
 if(previous&&previous.app!==state.app&&previous.guide===state.guide)throw Error('Update guide/content.html to cover the changed app before reviewing.');
 writeFileSync(review,JSON.stringify(state,null,2)+'\n');
}
if(JSON.stringify(JSON.parse(read(review)))!==JSON.stringify(state))throw Error('Guide review needed. Update guide/content.html and run npm run guide:review after checking both versions.');
const script=(await build({entryPoints:['guide/offline.ts'],bundle:true,write:false,minify:true})).outputFiles[0].text;
mkdirSync('dist',{recursive:true});
writeFileSync('dist/Hostia-Guide.html','<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Hostia '+version+' · Help and troubleshooting</title><style>body{margin:0}'+css+'</style></head><body>'+body+'<script>'+script+'</script></body></html>');
console.log('Checked guide for '+version);
