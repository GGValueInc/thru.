// Work done by the page and the day build: redraws on unchanged refreshes, map paints
// per burst of input, and database objects per day build (counted in the source).
//
//   node tests/perf_probe.mjs
//   APP=<app.html> SRC=<java package dir> REPORT_ONLY=1 node tests/perf_probe.mjs   (other copy)
//
import { chromium } from 'playwright-core';
import { readFileSync } from 'fs';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const app = path.resolve(process.env.APP || path.join(here, '..', 'android', 'assets', 'app.html'));
const src = path.resolve(process.env.SRC || path.join(here, '..', 'android', 'src', 'de', 'ggvalueinc', 'thru'));

let failed = 0;
const check = (name, ok, value) => {
  if (!ok) failed++;
  console.log(`${process.env.REPORT_ONLY ? 'INFO' : ok ? 'PASS' : 'FAIL'}  ${name}: ${value}`);
};

// Artificial day: 200 rows, 4000 path points, 40000 roads, 5 packages.
const T0 = new Date(); T0.setHours(0, 0, 0, 0);
const chain = Array.from({ length: 200 }, (_, i) => ({
  stop: i % 2 ? 0 : 1, name: 'Place ' + i, conf: 1, kind: 'shop', mode: 'walk', dist: 120,
  start: T0.getTime() + i * 400000, end: T0.getTime() + i * 400000 + 300000,
  lat: 48.6 + i * 1e-4, lon: 12.3 + i * 1e-4, steps: 5, visits: 1,
}));
const day = { date: '2026-12-25', running: true, bg: true, points: 4000, segments: [], chain,
  path: Array.from({ length: 4000 }, (_, i) => [48.6 + i * 5e-6, 12.3 + i * 5e-6]),
  totals: {}, stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null };

const mock = `window.__day = ${JSON.stringify(day)};
window.__n = { today: 0, packs: 0, diag: 0, paint: 0 };
window.__packs = Array.from({ length: 5 }, (_, i) => ({ id: 'p' + i, name: 'Area ' + i, level: 'city', size: 1000 }));
window.MAPDATA = { name: 'Test', bbox: [48.0, 11.8, 49.2, 12.8], roads: Array.from({ length: 40000 }, (_, i) => {
  const la = 48.0 + (i % 200) * 0.006, lo = 11.8 + Math.floor(i / 200) * 0.005;
  return [i % 3, Array.from({ length: 8 }, (_, k) => [la + k * 2e-4, lo + k * 3e-4])];
}) };
const clear = CanvasRenderingContext2D.prototype.clearRect;
CanvasRenderingContext2D.prototype.clearRect = function (...a) {
  if (this.canvas.id === 'map') window.__n.paint++;
  return clear.apply(this, a);
};
window.Android = new Proxy({
  today: () => { __n.today++; return JSON.stringify(__day); },
  day: () => JSON.stringify(__day),
  days: () => '["2026-12-25"]',
  packs: () => { __n.packs++; return JSON.stringify(__packs); },
  diag: () => { __n.diag++; return JSON.stringify({ recording: true, fine: true, fixAge: 5 }); },
  running: () => true,
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  monthSummary: () => '{"days":[],"km":0,"active":0}',
  favoritesJson: () => '[]', packTiles: () => '0',
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
const page = await browser.newPage({ viewport: { width: 393, height: 852 } });
page.on('pageerror', e => check('no JS error', false, e.message));
await page.clock.install({ time: new Date(T0.getTime() + 12 * 3600000) });
await page.addInitScript(mock);
await page.goto('file://' + app);
await page.clock.runFor(9000);
await page.evaluate(() => { const o = document.getElementById('onb'); o.classList.remove('on'); o.hidden = true; o.style.display = 'none'; });

const watch = () => page.evaluate(() => {
  (window.__obs || []).forEach(o => o.disconnect());
  window.__obs = [];
  window.__m = { chain: 0, packList: 0, diagLines: 0 };
  for (const id of Object.keys(__m)) {
    const o = new MutationObserver(() => __m[id]++);
    o.observe(document.getElementById(id), { childList: true });
    __obs.push(o);
  }
  for (const k of Object.keys(__n)) __n[k] = 0;
});
const state = () => page.evaluate(() => ({ ...__m, ...__n }));

await watch();
await page.clock.runFor(40000);   // ten ticks of the 4 s timer
let s = await state();
check('ticks seen', s.today === 10, s.today);
check('chain redraws on 10 unchanged ticks', s.chain === 0, s.chain);
check('package list redraws on 10 unchanged ticks', s.packList === 0, s.packList);
check('diag calls with Settings closed', s.diag === 0, s.diag);
check('packs() calls', s.packs === 0, s.packs);
check('map paints on 10 unchanged ticks', s.paint === 0, s.paint);

await page.evaluate(() => { __day.points++; __day.chain[0].name = 'Renamed'; });
await page.clock.runFor(4000);
s = await state();
check('changed day is redrawn once', s.chain === 1, s.chain);
check('new name is on screen', (await page.locator('#chain .nmTxt').first().textContent()) === 'Renamed', 'row 1');

await page.evaluate(() => { document.getElementById('btnSettings').click(); });
await page.clock.runFor(100);
await watch();
await page.clock.runFor(12000);
s = await state();
check('diag stays live with Settings open (3 ticks)', s.diag >= 3, s.diag);
await page.evaluate(() => { document.getElementById('settings').hidden = true; for (const k of Object.keys(__m)) __m[k] = 0; __packs.push({ id: 'new', name: 'New', level: 'city', size: 1000 }); window.__onResume(); });
s = await state();
check('package added outside the app shows on resume', s.packList === 1, s.packList);

// A burst of 20 wheel events within one frame.
const burst = () => page.evaluate(() => {
  __n.paint = 0;
  const cv = document.getElementById('map');
  for (let i = 0; i < 20; i++) cv.dispatchEvent(new WheelEvent('wheel', { deltaY: i % 2 ? 100 : -100, clientX: 100, clientY: 100, cancelable: true }));
});
await burst();
await page.clock.runFor(50);
s = await state();
check('map paints for 20 wheel events', s.paint === 1, s.paint);
await browser.close();

// Time of one paint: without the fake clock, with a frame request that runs at once.
const b2 = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
const p2 = await b2.newPage({ viewport: { width: 393, height: 852 } });
await p2.addInitScript(mock + 'window.requestAnimationFrame = f => { f(performance.now()); return 0; };');
await p2.goto('file://' + app);
await p2.waitForTimeout(1000);
const ms = await p2.evaluate(() => {
  const cv = document.getElementById('map'), t = [];
  for (let i = 0; i < 31; i++) {
    const a = performance.now();
    cv.dispatchEvent(new WheelEvent('wheel', { deltaY: i % 2 ? 100 : -100, clientX: 100, clientY: 100, cancelable: true }));
    cv.getContext('2d').getImageData(0, 0, 1, 1);
    t.push(performance.now() - a);
  }
  return t.sort((x, y) => x - y)[15];
});
console.log(`INFO  one map paint, 40000 roads, median of 31: ${ms.toFixed(1)} ms`);
await b2.close();

// Database objects: source count, not a runtime measurement (Bridge needs Android to run).
const java = readFileSync(path.join(src, 'Bridge.java'), 'utf8');
const body = sig => {
  const at = java.indexOf(sig);
  if (at < 0) return '';
  let depth = 0;
  for (let i = java.indexOf('{', at); i < java.length; i++) {
    if (java[i] === '{') depth++;
    else if (java[i] === '}' && --depth === 0) return java.slice(at, i + 1);
  }
  return '';
};
const perCall = (body('private long stepsBetween(').match(/new Db\(/g) || []).length;
const sites = (body('String dayJsonUnsafe(').match(/stepsBetween\(/g) || []).length;
check('new Db() per stepsBetween call (source)', perCall === 0, perCall);
console.log(`INFO  stepsBetween call sites in dayJsonUnsafe: ${sites}`);

process.exit(failed && !process.env.REPORT_ONLY ? 1 : 0);
