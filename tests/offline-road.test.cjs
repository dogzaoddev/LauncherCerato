'use strict';
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const candidates = [
  process.argv[2],
  path.resolve(process.cwd(), 'app/src/main/assets/offline-map.js'),
  path.join(__dirname, 'offline-map.js'),
].filter(Boolean);
const sourcePath = candidates.find(p => fs.existsSync(p));
if (!sourcePath) throw new Error('offline-map.js not found: ' + candidates.join(', '));
const src = fs.readFileSync(sourcePath, 'utf8');
const context = vm.createContext({console});
function extract(pattern) {
  const match = src.match(pattern);
  if (!match) throw new Error('Expected offline-map helper missing: ' + pattern);
  return match[0];
}
vm.runInContext(
  'let features;' +
  extract(/  function toFeature\([\s\S]*?\n  }/) +
  extract(/  function distance\([\s\S]*?(?=\n  function radarDistance)/) +
  extract(/  function atOffset\([\s\S]*?(?=\n  function updatePosition)/) +
  'function mix(a,b,t){return a+(b-a)*t;}',
  context
);
vm.runInContext(`
const points = coords => coords.map(([x,y]) => ({x,y}));
const a = toFeature(points([[0,0],[10,0],[10,10]]), 1, "A");
const b = toFeature(points([[10,10],[20,10]]), 1, "B");
const c = toFeature(points([[0,100],[100,100]]), 1, "C");
features = [a,b,c];
const f = matchingRoad({x:5,y:1},10,null);
const t = matchingRoad({x:11,y:5},10,null);
const p = roadPath(f,t);
if (!p || positionOnPath(p,.5).y !== 0 || positionOnPath(p,.5).x !== 10) {
  throw Error("Animation cut across a bend instead of following the street");
}
const q = roadPath(t,{...atOffset(b,5),angle:0});
if (!q || positionOnPath(q,.5).x !== 10 || positionOnPath(q,.5).y !== 10) {
  throw Error("Animation missed the shared endpoint of connected streets");
}
if (roadPath(t,atOffset(c,10))) {
  throw Error("Disconnected streets must not be animated as one road");
}
if (matchingRoad({x:500,y:500},28,null).way) {
  throw Error("Out-of-radius GPS coordinates must not be assigned to distant streets");
}
console.log("4 offline road geometry tests passed");
`, context);
