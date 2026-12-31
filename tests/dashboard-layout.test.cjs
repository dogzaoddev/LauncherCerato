const {test} = require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const vm=require('node:vm');
const path=require('node:path');
const assets=path.join(__dirname,'..','app','src','main','assets');
const js=fs.readFileSync(path.join(assets,'app.js'),'utf8');
const css=fs.readFileSync(path.join(assets,'style.css'),'utf8');
const html=fs.readFileSync(path.join(assets,'index.html'),'utf8');
test('Map is mounted to full-screen dashboard and restored for classic/Cinema',()=>{
 const shortcuts={}; const map={};
 const dash={firstChild:{},insertBefore(m){m.parentElement=this;}};
 const stack={querySelector:()=>shortcuts,insertBefore(m,n){assert.equal(n,shortcuts);m.parentElement=this;}};
 map.parentElement=stack;
 const context=vm.createContext({document:{querySelector:sel=>sel==='.local-map'?map:stack},$:()=>dash});
 const begin=js.indexOf('function positionDashboardMap('),end=js.indexOf('\nfunction update(s)',begin);
 assert.ok(begin>=0 && end>begin);vm.runInContext(js.slice(begin,end),context);
 context.positionDashboardMap('navigation');assert.equal(map.parentElement,dash);
 context.positionDashboardMap('horizonte');assert.equal(map.parentElement,dash);
 context.positionDashboardMap('cinema');assert.equal(map.parentElement,stack);
 context.positionDashboardMap('classic');assert.equal(map.parentElement,stack);
 assert.match(css,/\.horizonte \.local-map,\.navigation-dash \.local-map\{\s*position:absolute;top:0;right:0;bottom:0;left:0;\s*width:100%;height:100%/);
});
test('Cinema geometry notifications are deduplicated',()=>{
 const calls=[]; const context=vm.createContext({action:(...args)=>calls.push(args)});
 const begin=js.indexOf('let lastCinemaRect = null;'),end=js.indexOf('function cinemaLayout()',begin);
 assert.ok(begin>=0 && end>begin);vm.runInContext(js.slice(begin,end),context);
 context.reportCinemaRect('x');context.reportCinemaRect('x');context.reportCinemaRect('');context.reportCinemaRect('');
 assert.deepEqual(calls,[['cinemaRect','x'],['cinemaRect','']]);
 const ids=['cinemaPane','cinemaViewport','cinemaPlay','cinemaHint','cinemaParkStatus'];
 for(const id of ids)assert.equal([...html.matchAll(new RegExp('id="'+id+'"','g'))].length,1);
});
test('Navigation dashboard hides overlay buttons and retains settings',()=>{
 assert.match(css,/\.navigation-dash \.navigation-toggle,\.navigation-dash \.navigation-controls\{display:none!important;\}/);
 assert.match(html,/class="navigation-settings" data-page="settings"/);
});

test('Navigation uses original six dashboard menu actions and Horizon cards are compact black',()=>{
 const footer=html.match(/<footer>([\s\S]*?)<\/footer>/)[1];
 for(const action of ['data-page="dash"','data-act="navigate"','data-open="spotify"','data-act="apps"','data-act="brightness"','data-page="settings"']) assert.ok(footer.includes(action),action);
 assert.match(css,/\.navigation-dash \.shortcuts\{display:none!important;\}/);
 assert.match(css,/\.navigation-dash footer\{display:flex;position:absolute;/);
 assert.match(css,/\.horizonte \.vehicle,\.horizonte \.metrics\{height:10\.5vh;\}/);
 assert.match(css,/\.horizonte \.metrics \.panel:not\(\.radar-warning\)\{background:#09090df5;/);
});
test('Cinema always enables playlist choice and preserves the separate GPS gate',()=>{
 assert.match(js,/\$\("cinemaPlay"\)\.disabled = false/);
 assert.match(js,/Não é necessário GPS para selecionar/);
 const native=fs.readFileSync(path.join(assets,'..','java','br','com','cerato','launcher','MainActivity.java'),'utf8');
 const choose=native.slice(native.indexOf('private void chooseCinema()'),native.indexOf('private void confirmCinema()'));
 assert.ok(!choose.includes('if (!cinemaStationary())'));
 assert.match(native,/if \(!cinemaStationary\(\)\) \{ toast\(/);
 assert.match(js,/Assistir estacionado/);
 assert.match(native,/cinemaConfirmed = true;\s*cinemaError = "";\s*checkCinema\(\);/);
});

test('Cinema exposes official YouTube and user-picked local video without a playback bypass',()=>{
 const native=fs.readFileSync(path.join(assets,'..','java','br','com','cerato','launcher','MainActivity.java'),'utf8');
 assert.match(html,/☰ Fonte/);
 assert.match(native,/YouTube — vídeo ou playlist/);
 assert.match(native,/Arquivo local — multimídia ou pendrive/);
 assert.match(native,/Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT/);
 assert.match(native,/Intent.EXTRA_LOCAL_ONLY, true/);
 assert.match(native,/CinemaSafety.isLocalContentUri\(uri.toString\(\)\)/);
 assert.match(native,/cinemaLocal\.release\(\)|local\.release\(\)/);
 assert.match(native,/cinemaVisible && active && cinemaConfirmed && cinemaStationary\(\)/);
 assert.ok(!native.includes('setAllowUniversalAccessFromFileURLs(true)'));
});
