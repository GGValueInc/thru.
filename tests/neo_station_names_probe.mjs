// A stay named after a station: Home shows the name, but it is never stored. The edit field
// starts empty, Save without input and Link do not pass the name on.
//
//   node tests/neo_station_names_probe.mjs
//
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const url = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');

let failed = 0;
const check = (name, ok, detail = '') => {
  if (!ok) failed++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok || !detail ? '' : ' — ' + detail}`);
};

const mock = `window.__calls = [];
const t0 = new Date('2026-12-30T10:00:00Z').getTime();
const stop = (i, name, kind) => ({ stop: 1, name, kind, conf: name === 'Unknown place' ? 0 : 1, start: t0 + i * 36e5,
  end: t0 + i * 36e5 + 18e5, lat: 48.6 + i / 100, lon: 11.3, steps: 5, visits: 1 });
window.Android = new Proxy({
  today: () => JSON.stringify({ date: '2026-12-30', running: true, bg: true, points: 9, segments: [], path: [],
    chain: [stop(0, 'Market', 'station'), stop(1, 'Unknown place', ''), stop(2, 'Grandma', 'own')], totals: {}, stepsState: 'ok' }),
  days: () => '[]', packs: () => '[]', packTiles: () => '1', diag: () => '{}', favoritesJson: () => '[]',
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  monthSummary: () => '{"days":[],"km":0,"active":0}', suggest: () => '[]',
  setStayName: (...a) => { __calls.push(['name', a[4]]); return 'ok'; },
  linkStops: () => { __calls.push(['link']); return 'ok'; },
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
const page = await browser.newPage({ viewport: { width: 393, height: 852 } });
page.on('pageerror', e => check('no JS error', false, e.message));
await page.addInitScript(mock);
await page.goto(url);
await page.waitForTimeout(600);
const calls = async () => { const c = JSON.stringify(await page.evaluate(() => window.__calls.splice(0))); return c; };
const node = i => page.locator('#chain .node').nth(i);

const names = await page.locator('#chain .nmTxt').allTextContents();
check('station name in the movement list', JSON.stringify(names) === '["Market","Unknown place","Grandma"]', JSON.stringify(names));
check('not marked as unconfirmed', await node(0).locator('.unconf').count() === 0 && await node(1).locator('.unconf').count() === 1);

await node(0).locator('.editBtn').click();
check('edit field starts empty', await node(0).locator('.namein').inputValue() === '');
await node(0).locator('.savename').click();
await page.waitForTimeout(500);
let c = await calls();
check('save without input stores nothing', c === '[]', c);
await node(0).locator('.editBtn').click();
await node(0).locator('.namein').fill('Bus stop');
await node(0).locator('.savename').click();
await page.waitForTimeout(500);
c = await calls();
check('an own name is stored', c === '[["name","Bus stop"]]', c);

for (const [a, b, want, what] of [[0, 1, '[["link"]]', 'station and unnamed stay: linked, no name stored'],
  [1, 0, '[["link"]]', 'the other way round'],
  [0, 2, '[["name","Grandma"],["link"]]', 'station and own name: the own name counts']]) {
  await node(a).locator('.linkBtn').click();
  await page.waitForTimeout(120);
  await node(b).locator('.linkBtn').click();
  await page.waitForTimeout(500);
  c = await calls();
  check(what, c === want, c);
}
await browser.close();
process.exit(failed ? 1 : 0);
