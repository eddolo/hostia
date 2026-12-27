// Run from the repo root with Node after npm ci. No live hub or browser needed.
const assert=require('node:assert/strict');
const React=require('react');
const {renderToStaticMarkup}=require('react-dom/server');
const js=require('esbuild').buildSync({
 entryPoints:['web/HubCheck.tsx'],bundle:true,platform:'node',format:'cjs',
 loader:{'.css':'empty'},write:false,packages:'external'
}).outputFiles[0].text;
const mod={exports:{}};
new Function('require','module','exports',js)(require,mod,mod.exports);
const {connection,Results}=mod.exports;
const metrics={exports:{}};
const bundle=require('esbuild').buildSync({
 entryPoints:['web/Resources.tsx'],bundle:true,platform:'node',format:'cjs',
 loader:{'.css':'empty'},write:false,packages:'external'
}).outputFiles[0].text;
new Function('require','module','exports',bundle)(require,metrics,metrics.exports);
const {rates,formatBytes}=metrics.exports;
const start={uptime_ms:1250,cpu_us:25000,video_bytes:3010,music_bytes:150};
const end={uptime_ms:4250,cpu_us:4525000,video_bytes:9010,music_bytes:3222};
assert.deepEqual(rates(start,end),{cpu:150,rate:3024});
assert.deepEqual(rates(end,start),{});
assert.deepEqual(rates(start,{...end,uptime_ms:20250}),{});
assert.deepEqual(rates(undefined,end),{});
assert.equal(rates(start,{...end,cpu_us:null}).cpu,undefined);
assert.equal(formatBytes(null),'Unavailable');
assert.equal(formatBytes(2048),'2.0 KiB');
assert.equal(formatBytes(0),'0 B');
const network={bind:'192.168.1.4',guest:null,forwarding:null,pairing:true};
const base={locked:false,users:[{enabled:true}],adapters:[network.bind],used:0,quota:128,network};
const test=(patch,label,action)=>{
 const [value,,page]=connection({...base,...patch});
 assert.equal(value,label);assert.equal(page,action);
};
test({},'Home network','Network');
test({locked:true},'Locked','Security');
test({network:null},'Local only','Connect');
test({network:null,adapters:[]},'Local only','Network');
test({users:[{enabled:false}]},'No guest accounts','People');
test({adapters:[]},'Address changed','Network');
test({adapters:[],network:{...network,guest:'192.0.2.1'}},'Direct access','Internet');
test({network:{...network,guest:'192.0.2.1',forwarding:{failed:true}}},'Check router','Internet');
const show=data=>renderToStaticMarkup(React.createElement(Results,{data,busy:false,go:()=>{}}));
assert.equal(show({}).match(/Unavailable/g).length,4);
const data={library:{...base,used:128*1048576},security:{remote_sessions:2,local_guests:1},backups:{entries:[],running:false,error:null,daily:false}};
const html=show(data);
for(const word of ['Full','None yet','2 remote','1 on this host','<strong>3</strong>'])assert.ok(html.includes(word),word);
assert.match(show({...data,backups:{...data.backups,error:'private error'}}),/Check backup/);
assert.doesNotMatch(show({...data,backups:{...data.backups,error:'private error'}}),/private error/);
console.log('Sharing recommendations, locked access, unavailable checks, quota, sessions and backup warnings passed');
