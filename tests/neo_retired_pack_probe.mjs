// The app retires a package while the page is open: it leaves the list, and the map is given
// the remaining one only, also on a day without points.
// Run: CHROME_PATH=... node tests/neo_retired_pack_probe.mjs
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const url = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');
let failed = 0;
const check = (name, ok, more) => { if (!ok) failed++; console.log((ok ? 'PASS  ' : 'FAIL  ') + name + (ok ? '' : ' ' + JSON.stringify(more))); };

const mock = `window.__data = [];
const t0 = new Date('2026-12-30T10:00:00').getTime();
const pack = (id, name) => ({ id, name, level: 'state', parent: '', size: 40 * 1048576, bbox: [47, 9, 51, 14] });
window.__packs = [pack('old', 'Old area'), pack('new', 'New area')];
window.__path = [[49.4, 11.1, t0], [49.41, 11.11, t0 + 6e5]];
window.Android = new Proxy({
  today: () => JSON.stringify({ date: '2026-12-30', running: true, bg: true, points: __path.length, segments: [], chain: [],
    path: __path, stations: [], totals: {}, stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null }),
  days: () => '[]', packs: () => JSON.stringify(__packs), packTiles: () => '1', favoritesJson: () => '[]',
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  monthSummary: () => '{"days":[],"km":0,"active":0}', mapData: s => { __data.push(JSON.parse(s)); }
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
for (const withoutPoints of [false, true]) {
  const page = await browser.newPage({ viewport: { width: 393, height: 852 } });
  page.on('pageerror', e => check('no script error', false, e.message));
  await page.addInitScript(mock);
  await page.goto(url);
  await page.waitForTimeout(700);
  const list = () => page.evaluate(() => [...document.querySelectorAll('#packList .nm')].map(e => e.firstChild.textContent).join());
  const sources = () => page.evaluate(() => (__data.length ? __data[__data.length - 1].sources : []).join());
  check('both in the list and on the map', await list() === 'Old area,New area' && await sources() === 'old,new', [await list(), await sources()]);
  await page.evaluate(empty => { __packs.shift(); if (empty) __path = []; __refresh(); }, withoutPoints);
  await page.waitForTimeout(300);
  check('retired one gone from the list', await list() === 'New area', await list());
  check('map draws the remaining one' + (withoutPoints ? ', day without points' : ''), await sources() === 'new', await sources());
  await page.close();
}
await browser.close();
process.exit(failed ? 1 : 0);
