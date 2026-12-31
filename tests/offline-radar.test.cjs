const assert = require('node:assert/strict');
const {test} = require('node:test');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const root = path.join(__dirname, '..', 'app', 'src', 'main', 'assets');
const source = fs.readFileSync(path.join(root,'offline-map.js'),'utf8');
const lat = -29.518, lon = -50.778;
const metres = (n) => lat+n/111320;
const area = {id:'test',lat,lon,south:lat-.02,north:lat+.02,west:lon-.02,east:lon+.02};
const radar = {lat:metres(150),lon,limit:60,direction:0};
function node() {
  return {
    children: [], hidden: false, textContent: '',
    classList: {toggle(){},contains(){return false;}},
    append(child){this.children.push(child);}, after(){}, setAttribute(){},
    getContext(){return {};},
  };
}
async function fixture() {
  const elements = new Map();
  const get = id => {if (!elements.has(id)) elements.set(id,node()); return elements.get(id);};
  const document = {getElementById:get,querySelector:get,createElement:node,body:node(),addEventListener(){}};
  const window={requestAnimationFrame(){return 1;},addEventListener(){},matchMedia(){return {matches:false}}};
  const map={elements:[{tags:{highway:'primary',ref:'T'},geometry:[{lat:metres(-600),lon},{lat:metres(600),lon}]}]};
  const ctx=vm.createContext({document,window,performance:{now:()=>0},console,fetch:async url=>({ok:true,json:async()=>url.includes('fixed-rs')?[radar]:map})});
  vm.runInContext(source+'\nthis.update = updateLocalMap;',ctx);
  const base={mapRegion:area,offlineMap:'ready',gps:true,reducedMotion:true};
  ctx.update(base); await new Promise(resolve=>setImmediate(resolve)); await new Promise(resolve=>setImmediate(resolve));
  const position=(n,bearing=0,accuracy=5,fix=1000,speed=12)=>({lat:metres(n),lon,bearing,accuracy,fix,speed});
  return {update: (mapPosition,extra={})=>ctx.update({...base,mapPosition,...extra}),position};
}
test('Radar ahead alerts and clears after passing',async()=>{
  const {update,position}=await fixture();
  const before=update(position(0)); assert.equal(before.limit,60); assert.ok(Math.abs(before.distance-150)<1);
  assert.equal(update(position(180,0,5,2000)),null);
  assert.equal(update(position(200,0,5,3000)),null);
});
test('No alert for wrong direction, weak GPS or cached position',async()=>{
  const {update,position}=await fixture();
  assert.equal(update(position(0,180)),null);
  assert.equal(update(position(0,0,40,2000)),null);
  assert.equal(update(null,{cachedMapPosition:position(0,0,5,3000)}),null);
});
test('Bundled offline radar data contains the expected records',()=>{
  const records=JSON.parse(fs.readFileSync(path.join(root,'pardal','fixed-rs.json'),'utf8'));
  assert.ok(records.length>=724);assert.ok(records.every(r=>Number.isFinite(r.lat)&&Number.isFinite(r.lon)));
});
