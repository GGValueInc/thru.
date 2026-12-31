// Settings name every source of the station lists with its licence: one line per source,
// the link goes to the system browser, only https links, and no markup from the lists.
// The movement list shows transit with its line, without steps, and nothing on a walk.
//
//   node tests/neo_station_sources_probe.mjs     (SHOT=<file.png> saves the settings card)
//
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const url = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');
const TERMS = 'https://creativecommons.org/licenses/by/4.0/';
const GTFS = 'gtfs.de, data from DELFI e.V.', OSM = 'line shapes © OpenStreetMap contributors (ODbL)';
const LONG = 'Tram 4 / Tram 6 / Tram 8 / Bus 36 / Bus 45 / Bus 65 / Bus 94 / Bus N13';

let failed = 0;
const check = (name, ok, detail = '') => {
  if (!ok) failed++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
};

const mock = `window.__opened = []; window.__src = [];
const t0 = new Date('2026-12-30T12:00:00Z').getTime();
const leg = (i, mode, line) => ({ stop: 0, mode, start: t0 + i * 6e5, end: t0 + i * 6e5 + 3e5, dist: 1200, steps: 700,
  parts: [{ mode, auto: mode, start: t0 + i * 6e5, end: t0 + i * 6e5 + 3e5, dist: 1200, ...(line ? { line } : {}) }] });
window.Android = new Proxy({
  today: () => JSON.stringify({ date: '2026-12-30', running: true, bg: true, points: 9, segments: [], path: [],
    chain: [leg(0, 'transit', 'Bus 36 / 94'), leg(1, 'walk'), leg(2, 'transit', ${JSON.stringify(LONG)}), leg(3, 'drive')],
    totals: {}, stepsState: 'ok' }),
  days: () => '[]', packs: () => '[]', packTiles: () => '1', diag: () => '{}', favoritesJson: () => '[]',
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  monthSummary: () => '{"days":[],"km":0,"active":0}',
  stationSources: () => JSON.stringify(__src),
  setMode: (a, b, m) => { window.__set = m; return 'ok'; },
  openUrl: u => { __opened.push(u); },
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
const page = await browser.newPage({ viewport: { width: 393, height: 852 } });
page.on('pageerror', e => check('no JS error', false, e.message));
await page.addInitScript(mock);
await page.goto(url);
await page.waitForTimeout(600);
const rows = () => page.locator('#stationSrc a').allTextContents();
const open = src => page.evaluate(s => {
  const o = document.getElementById('onb'); o.classList.remove('on'); o.hidden = true; o.style.display = 'none';
  window.__src = s;
  document.getElementById('btnSettings').click();
}, src);

const legs = await page.locator('#chain .link').evaluateAll(l => l.map(x => {
  const v = x.querySelector('.via'), b = v && v.getBoundingClientRect();
  return { via: v ? v.textContent : '', fits: !v || (b.right <= innerWidth && v.scrollWidth <= v.clientWidth) };
}));
check('hints in the movement list', JSON.stringify(legs.map(l => l.via)) === JSON.stringify(['Bus 36 / 94', '', LONG, '']),
  JSON.stringify(legs));
check('long hint stays on the screen', legs.every(l => l.fits)
  && await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
const look = await page.locator('#chain .link').evaluateAll(l => l.map(x => {
  const s = x.querySelector('.what > .modesel'), c = document.createElement('canvas').getContext('2d');
  c.font = getComputedStyle(s).font;
  return [s.selectedOptions[0].textContent, getComputedStyle(x.querySelector('.rail i')).backgroundColor,
    / steps/.test(x.textContent), c.measureText('Transit').width <= s.clientWidth - 27].join();
}));
check('label, colour, no steps on rides', JSON.stringify(look) === JSON.stringify(['Transit,rgb(244, 143, 177),false,true',
  'Walk,rgb(91, 228, 155),true,true', 'Transit,rgb(244, 143, 177),false,true', 'Drive,rgb(176, 139, 255),false,true']), JSON.stringify(look));
await page.locator('#chain .link .what > .modesel').nth(3).selectOption('transit', { force: true });
check('correction to transit', await page.evaluate(() => window.__set) === 'transit');
if (process.env.SHOT) await page.screenshot({ path: process.env.SHOT.replace('.png', '_list.png') });

await open([]);
check('no line without station lists', (await rows()).length === 0);
await open([{ source: 'gtfs.de local', name: GTFS, licence: 'CC BY 4.0', url: TERMS, retrieved: '2026-12-31', note: OSM },
  { source: 'Other', name: 'Other', licence: 'CC0', url: 'https://example.org/other', retrieved: '', note: '' }]);
const two = await rows();
check('one line per source', two.join('|') === `Stations: ${GTFS}, CC BY 4.0, retrieved 2026-12-31, modified; ${OSM}|Stations: Other, CC0, modified`, two.join('|'));
check('large enough to tap', (await page.locator('#stationSrc a').first().boundingBox()).height >= 48);
if (process.env.SHOT) await page.locator('#packsCard').screenshot({ path: process.env.SHOT });
await page.locator('#stationSrc a').first().click();
check('licence opens in the browser', JSON.stringify(await page.evaluate(() => __opened)) === JSON.stringify([TERMS])
  && page.url().startsWith('file:'));

await open([{ source: 'x', name: '<img src=x onerror="window.__pwned=1">', licence: '"><b>', retrieved: '<b>', note: '<i>', url: 'javascript:window.__pwned=1' }]);
await page.locator('#stationSrc a').first().click();
check('no markup and no script link', await page.evaluate(() =>
  !window.__pwned && !document.querySelector('#stationSrc img, #stationSrc b, #stationSrc a[href]') && __opened.length === 1));

await browser.close();
process.exit(failed ? 1 : 0);
