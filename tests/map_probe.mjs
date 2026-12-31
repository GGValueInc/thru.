// The page's side of the native map: what it sends over the bridge and what it leaves
// transparent. The map itself (MapLibre, gestures) needs a device and is not covered.
//
//   node tests/map_probe.mjs        SHOT=<file.png> also writes a screenshot
//
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';
import { readFileSync } from 'fs';

const here = path.dirname(fileURLToPath(import.meta.url));
const app = path.join(here, '..', 'android', 'assets', 'app.html');

let failed = 0;
const check = (name, ok, value) => {
  if (!ok) failed++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${value === undefined ? '' : ': ' + value}`);
};

const T0 = new Date(); T0.setHours(0, 0, 0, 0);
const day = { date: '2026-12-25', running: true, bg: true, points: 2, segments: [], chain: [],
  path: [[49.45, 11.05, 1], [49.46, 11.06, 6]],
  stations: [[49.45, 11.05, 'Here'], [49.46, 11.06, 'There']], totals: {}, stepsState: 'ok',
  stepsUnassigned: 0, corrected: 0, error: null };
const packs = [{ id: 'franken', name: 'Franken', level: 'state', parent: 'Bayern', size: 1000,
  bbox: [48.85, 8.95, 50.6, 12.35] }];

const mock = `window.__day = ${JSON.stringify(day)};
window.__calls = [];
const rec = n => (...a) => { __calls.push([n, ...a]); };
window.Android = new Proxy({
  today: () => JSON.stringify(__day), day: () => JSON.stringify(__day),
  days: () => '["2026-12-25"]', packs: () => ${JSON.stringify(JSON.stringify(packs))},
  running: () => true,
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  monthSummary: () => '{"days":[],"km":0,"active":0}', favoritesJson: () => '[]',
  packTiles: () => '0', lastPoint: () => '{"lat":49.45,"lon":11.05}',
  setMapRect: rec('setMapRect'), mapData: rec('mapData'), mapZoom: rec('mapZoom'),
  mapCenter: rec('mapCenter'),
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
const page = await browser.newPage({ viewport: { width: 393, height: 852 } });
page.on('pageerror', e => check('no JS error', false, e.message));
await page.clock.install({ time: new Date(T0.getTime() + 12 * 3600000) });
await page.addInitScript(mock);
await page.goto('file://' + app);
await page.clock.runFor(9000);
await page.evaluate(() => { const o = document.getElementById('onb'); o.classList.remove('on'); o.hidden = true; o.style.display = 'none'; });
await page.clock.runFor(1000);

const calls = name => page.evaluate(n => __calls.filter(c => c[0] === n).map(c => c.slice(1)), name);
const clear = () => page.evaluate(() => { __calls.length = 0; });

const data = await calls('mapData');
const last = data.length ? JSON.parse(data[data.length - 1][0]) : {};
check('track is sent to the map', (last.path || []).length === 2, (last.path || []).length);
check('stations of the day are sent', JSON.stringify(last.stations) === JSON.stringify(day.stations), JSON.stringify(last.stations));
check('covering package is named as road source', (last.sources || []).join() === 'franken', last.sources);

let rect = (await calls('setMapRect')).pop();
check('map rectangle is reported', !!rect && rect[2] > rect[0] && rect[3] > rect[1]);
check('map takes touches when nothing covers it', !!rect && rect[4] === true);
check('both zoom buttons and locate stay with the page', !!rect && rect[5].split(';').length === 3, rect && rect[5]);

await clear();
await page.clock.runFor(12000);
check('unchanged ticks do not resend the data', (await calls('mapData')).length === 0);

await page.evaluate(() => { __day.path.push([49.47, 11.07, 4]); __day.points++; });
await page.clock.runFor(4000);
check('a new point is sent once', (await calls('mapData')).length === 1);

await clear();
await page.evaluate(() => { __day.path.push([49.60, 11.20, 4], [49.61, 11.21, 4]); __day.points += 2; });
await page.clock.runFor(4000);
const far = await calls('mapData');
check('points after a gap of more than 3 km are sent too',
  !!far.length && JSON.parse(far[far.length - 1][0]).path.length === 5);

await clear();
await page.evaluate(() => { __day.path[1][2] = 1; __day.stations = []; });   // hand-set the leg: transit -> walk
await page.clock.runFor(4000);
const recl = await calls('mapData');
check('a reclassification is sent to the map', recl.length === 1, recl.length);
check('reclassification carries the new mode',
  !!recl.length && JSON.parse(recl[recl.length - 1][0]).path[1][2] === 1,
  recl.length ? JSON.parse(recl[recl.length - 1][0]).path[1].join() : 'none');

check('its stations leave the map', recl.length === 1 && JSON.parse(recl[0][0]).stations.length === 0);
await clear();
await page.evaluate(() => { __day.path[1][2] = 6; __day.stations = [[49.45, 11.05, 'Here']]; });   // and back
await page.clock.runFor(4000);
const back = await calls('mapData');
check('and return with the mode', back.length === 1 && JSON.parse(back[0][0]).stations.length === 1);

// Both styles: the station layers lie above the track and below its ends.
for (const n of ['online', 'offline']) {
  const st = JSON.parse(readFileSync(path.join(here, '..', 'android', 'map-assets', 'map', `style-${n}.json`), 'utf8'));
  check(`station layers in style-${n}`, !!st.sources.stations
    && st.layers.map(l => l.id).slice(-4).join() === 'track,stations-rim,stations,ends');
}

await clear();
for (const id of ['btnZoomIn', 'btnZoomOut', 'btnLocate']) await page.evaluate(i => document.getElementById(i).click(), id);
check('zoom in', (await calls('mapZoom'))[0]?.[0] === 1.4);
check('zoom out', (await calls('mapZoom'))[1]?.[0] === 1 / 1.4);
check('locate', (await calls('mapCenter')).length === 1);

// Everything around the hole must stay opaque, the hole itself must not.
const box = await page.locator('#map').boundingBox();
const png = await page.screenshot({ omitBackground: true, path: process.env.SHOT || undefined });
const alpha = await page.evaluate(async ([src, b]) => {
  const img = new Image(); img.src = src; await img.decode();
  const c = document.createElement('canvas'); c.width = img.width; c.height = img.height;
  const g = c.getContext('2d'); g.drawImage(img, 0, 0);
  const a = (x, y) => g.getImageData(x, y, 1, 1).data[3];
  return { hole: a(b.x + b.width / 2, b.y + b.height / 2), left: a(b.x - 5, b.y + b.height / 2),
    below: a(b.x + b.width / 2, b.y + b.height + 5) };
}, ['data:image/png;base64,' + png.toString('base64'), box]);
check('hole is transparent', alpha.hole === 0, alpha.hole);
check('card around the hole is painted', alpha.left === 255 && alpha.below === 255, `${alpha.left}/${alpha.below}`);

await clear();
await page.evaluate(() => document.getElementById('btnSettings').click());
await page.clock.runFor(1000);
rect = (await calls('setMapRect')).pop();
check('settings over the map keep their touches', !!rect && rect[4] === false);

await browser.close();
process.exit(failed ? 1 : 0);
