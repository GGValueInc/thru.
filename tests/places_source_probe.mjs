// "Places I care about" lists only form entries; names on day rows stay at the stay.
// Real app.html, mocked bridge, real OwnPlaces.java and StayNames.java (tests/java/PlaceHarness.java).
//
//   node tests/places_source_probe.mjs      (JDK via JAVA_HOME or PATH)
//
import { chromium } from 'playwright-core';
import { execFileSync } from 'child_process';
import { fileURLToPath } from 'url';
import fs from 'fs';
import os from 'os';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.join(here, '..');
const url = 'file://' + path.join(root, 'android', 'assets', 'app.html');
const jdk = t => process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', t) : t;
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'source-'));
execFileSync(jdk('javac'), ['--release', '8', '-d', tmp, '-sourcepath',
  [path.join(root, 'android', 'src'), path.join(here, 'java', 'jvm-stubs')].join(path.delimiter),
  path.join(here, 'java', 'PlaceHarness.java')], { stdio: ['ignore', 'ignore', 'inherit'] });

const state = path.join(tmp, 'state.tsv');
const b64 = s => Buffer.from(s, 'utf8').toString('base64');
const java = (...args) => JSON.parse(execFileSync(jdk('java'),
  ['-cp', tmp, 'PlaceHarness', state, ...args.map(String)], { encoding: 'utf8' }));
const places = () => java('all');
const stops = [[48.6, 11.3, 9], [48.61, 11.31, 11], [48.62, 11.32, 13]];

const mock = `
window.alert = () => {};
const call = (...a) => {
  const x = new XMLHttpRequest();
  x.open('GET', 'http://bridge.test/?a=' + encodeURIComponent(JSON.stringify(a)), false);
  x.send();
  return x.responseText;
};
const day = () => JSON.stringify({ date: '2026-12-17', running: true, bg: true, points: 100, segments: [],
  chain: ${JSON.stringify(stops)}.map(([lat, lon, h]) => {
    const start = new Date(2026, 11, 17, h).getTime();
    const name = JSON.parse(call('at', lat, lon, start, start + 1800000)) || 'Unknown place';
    return { stop: 1, name, conf: name === 'Unknown place' ? 0 : 1, kind: name === 'Unknown place' ? '' : 'own',
      start, end: start + 1800000, lat, lon, steps: 10, visits: 1 };
  }),
  path: [], totals: {}, stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null });
window.Android = new Proxy({
  day, today: day, days: () => '[]', packs: () => '[]', packTiles: () => '0',
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  running: () => true, getProfile: () => 'normal', suggest: () => '[]', monthSummary: () => '{}',
  diag: () => '{}', calMonth: () => '{}', stepsState: () => 'ok', pointCount: () => 100,
  lastPoint: () => '{}', note: () => {},
  favoritesJson: () => call('list'),
  setStayName: (start, end, lat, lon, name) => call('name', start, end, lat, lon, { b64: name }),
  addFavorite: (name, lat, lon, radius) => call('add', { b64: name }, lat, lon, radius),
  delFavorite: id => call('del', id),
}, { get: (t, k) => (k in t ? t[k] : () => '') });`;

let failed = 0;
const check = (name, ok, detail = '') => {
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
  if (!ok) failed++;
};

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
const errors = [];
async function open() {
  const page = await browser.newPage({ viewport: { width: 393, height: 852 } });
  page.on('pageerror', e => errors.push(e.message));
  await page.route('http://bridge.test/**', route => {
    const a = JSON.parse(new URL(route.request().url()).searchParams.get('a'))
      .map(v => (v && typeof v === 'object' ? b64(v.b64) : v));
    route.fulfill({ status: 200, headers: { 'Access-Control-Allow-Origin': '*' }, body: JSON.stringify(java(...a)) });
  });
  await page.addInitScript(mock);
  await page.goto(url);
  await page.waitForSelector('#chain .node');
  await page.evaluate(() => {
    for (let i = 1; i < 10000; i++) clearInterval(i);
    const o = document.getElementById('onb');
    if (o) { o.classList.remove('on'); o.hidden = true; o.style.display = 'none'; }
  });
  return page;
}
const node = (page, i) => page.locator('#chain .node').nth(i);
const stayName = (page, i) => node(page, i).locator('.nmTxt').innerText();
const rows = page => page.locator('#favList .favRow');
const listText = page => page.locator('#favList').innerText();
const openSettings = page => page.click('#btnSettings');
const closeSettings = page => page.evaluate(() => { document.getElementById('settings').hidden = true; });
async function pencil(page, i, name) {
  await node(page, i).locator('.editBtn').click();
  await node(page, i).locator('.namein').fill(name);
  await node(page, i).locator('.savename').click();
  await page.waitForTimeout(800);
}
async function form(page, name, lat, lon, radius) {
  await page.fill('#favName', name);
  await page.fill('#favLat', lat);
  await page.fill('#favLon', lon);
  await page.fill('#favRadius', radius);
  await page.click('#btnFavAdd');
  await page.waitForTimeout(800);
}

console.log('--- (a) form entry');
let page = await open();
await openSettings(page);
await form(page, 'Work', '48.61', '11.31', '120');
check('(a) form entry is listed', await rows(page).count() === 1 && (await listText(page)).includes('Work'));
check('(a) and names the stay', await stayName(page, 1) === 'Work');
await closeSettings(page);

console.log('--- (b) pencil on an automatic place');
await pencil(page, 0, 'Oma');
await openSettings(page);
check('(b) pencil name is not listed', await rows(page).count() === 1 && !(await listText(page)).includes('Oma'));
check('(b) name stays at the stay', await stayName(page, 0) === 'Oma');

console.log('--- (c) automatic place without a name');
check('(c) shows on the day as before', await page.locator('#chain .node').count() === 3
  && await stayName(page, 2) === 'Unknown place');

console.log('--- (d) delete');
await form(page, 'Grandma', '48.6', '11.3', '150');
check('(d) the name of the single stay wins over a form entry', await stayName(page, 0) === 'Oma');
await rows(page).filter({ hasText: 'Grandma' }).locator('.fDel').click();
await page.waitForTimeout(800);
check('(d) ✕ removes only the form entry', await rows(page).count() === 1
  && places().map(p => p.name).join() === 'Work');
check('(d) the stay keeps its own name', await stayName(page, 0) === 'Oma');
await page.close();

console.log('--- (e) migration');
fs.writeFileSync(state, `L\t${b64('Bakery')}\t48.6\t11.3\n`
  + `F\t1\t${b64('Taken before')}\t48.61\t11.31\t80\n`);
page = await open();
await openSettings(page);
check('(e) takeover and old 80 m rows are auto', places().length === 2 && places().every(p => p.source === 'auto'),
  JSON.stringify(places().map(p => [p.name, p.source])));
check('(e) none of them is listed', await rows(page).count() === 0 && (await listText(page)).includes('No places yet'));
check('(e) both name their stays', await stayName(page, 0) === 'Bakery' && await stayName(page, 1) === 'Taken before');
await page.close();
// An entry removed from the list earlier: only the old table still knows the name.
fs.writeFileSync(state, `L\t${b64('Bakery')}\t48.6\t11.3\nT\t48.6\t11.3\n`);
page = await open();
check('(e) old table names a spot without entry', await stayName(page, 0) === 'Bakery' && places().length === 0);
await page.close();

check('no JS errors', !errors.length, errors.join(' | '));
await browser.close();
fs.rmSync(tmp, { recursive: true, force: true });
console.log(failed ? `${failed} failed` : 'all passed');
process.exit(failed ? 1 : 0);
