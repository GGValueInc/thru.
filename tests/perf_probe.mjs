// Work done by the page and the day build: redraws and map updates on unchanged refreshes,
// and database objects per day build (counted in the source).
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

// Artificial day: 200 rows, 4000 path points, 5 packages.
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
window.__n = { today: 0, packs: 0, diag: 0, mapData: 0 };
window.__packs = Array.from({ length: 5 }, (_, i) => ({ id: 'p' + i, name: 'Area ' + i, level: 'city', size: 1000 }));
window.Android = new Proxy({
  today: () => { __n.today++; return JSON.stringify(__day); },
  day: () => JSON.stringify(__day),
  days: () => '["2026-12-25"]',
  packs: () => { __n.packs++; return JSON.stringify(__packs); },
  diag: () => { __n.diag++; return JSON.stringify({ recording: true, fine: true, fixAge: 5 }); },
  running: () => true,
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  monthSummary: () => '{"days":[],"km":0,"active":0}',
  favoritesJson: () => '[]', packTiles: () => '0', mapData: () => { __n.mapData++; },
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
check('map updates on 10 unchanged ticks', s.mapData === 0, s.mapData);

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

await browser.close();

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
