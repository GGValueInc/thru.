// The pencil names or clears one stay; "Places I care about" names every stay in its radius.
// The real app.html talks to a mocked bridge whose place calls run the real OwnPlaces.java
// and StayNames.java (tests/java/PlaceHarness.java); only the SQLite storage is replaced.
//
//   node tests/place_name_unified_probe.mjs      (JDK via JAVA_HOME or PATH)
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
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'places-'));
execFileSync(jdk('javac'), ['--release', '8', '-d', tmp, '-sourcepath',
  [path.join(root, 'android', 'src'), path.join(here, 'java', 'jvm-stubs')].join(path.delimiter),
  path.join(here, 'java', 'PlaceHarness.java')], { stdio: ['ignore', 'ignore', 'inherit'] });

const state = path.join(tmp, 'state.tsv');
const b64 = s => Buffer.from(s, 'utf8').toString('base64');
const java = (...args) => JSON.parse(execFileSync(jdk('java'),
  ['-cp', tmp, 'PlaceHarness', state, ...args.map(String)], { encoding: 'utf8' }));
const places = () => java('all');

const T = h => new Date(`2026-12-17T${String(h).padStart(2, '0')}:00:00`).getTime();
const stops = [[48.6, 11.3, 9], [48.61, 11.31, 11], [48.62, 11.32, 13],
  [48.6, 11.3, 15]];                                // same spot as the first one

const mock = `
window.__alerts = []; window.alert = m => __alerts.push(m);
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

console.log('--- pencil');
let page = await open();
await pencil(page, 0, 'Oma');
check('name shows at the stay', await stayName(page, 0) === 'Oma');
await openSettings(page);
check('a pencil name is not listed', await rows(page).count() === 0
  && places().length === 0);
check('another stay at the same spot keeps its state', await stayName(page, 3) === 'Unknown place');
await closeSettings(page);
await pencil(page, 0, 'Grandma');
await pencil(page, 3, 'Bakery');
check('two stays at one spot carry two names', await stayName(page, 0) === 'Grandma' && await stayName(page, 3) === 'Bakery');
await pencil(page, 3, 'Butcher');
check('renaming one leaves the other', await stayName(page, 0) === 'Grandma' && await stayName(page, 3) === 'Butcher');
await node(page, 3).locator('.editBtn').click();
await node(page, 3).locator('.delname').click();
await page.waitForTimeout(800);
check('Delete name clears only this stay, without a reload', await stayName(page, 0) === 'Grandma'
  && await stayName(page, 3) === 'Unknown place');
await node(page, 3).locator('.editBtn').click();
check('a stay without own name offers no Delete', await node(page, 3).locator('.delname').count() === 0);
await node(page, 3).locator('.cancelname').click();

console.log('--- form');
await openSettings(page);
await form(page, 'Work', '48.6101', '11.31', '200');     // about 11 m from the second stay
let text = await rows(page).first().innerText();
check('form entry is listed with name, latitude, longitude, radius', await rows(page).count() === 1
  && ['Work', '48.61010', '11.31000', '200 m'].every(s => text.includes(s)), text.replace(/\n/g, ' | '));
check('form name shows at the stay', await stayName(page, 1) === 'Work');
await form(page, '', '48.62', '11.32', '120');
check('empty name is refused as before', places().length === 1 && await page.evaluate(() => __alerts.length === 1));
await closeSettings(page);
await pencil(page, 1, 'Office');
const work = places()[0];
check('pencil over a form entry leaves the entry alone', await stayName(page, 1) === 'Office'
  && places().length === 1 && work.name === 'Work' && work.radius === 200, JSON.stringify(work));
await pencil(page, 1, '');
check('empty name clears the stay, not the form entry', places()[0].name === 'Work'
  && await stayName(page, 1) === 'Unknown place');
await pencil(page, 2, '');
check('empty name at an unnamed stay stores nothing',
  fs.readFileSync(state, 'utf8').split('\n').filter(l => l.startsWith('S\t')).length === 3);

console.log('--- delete');
await openSettings(page);
await rows(page).first().locator('.fDel').click();
await page.waitForTimeout(800);
check('✕ removes only the form entry', places().length === 0
  && await stayName(page, 0) === 'Grandma' && await stayName(page, 1) === 'Unknown place');
await page.close();

console.log('--- migration');
const legacy = [                                    // newest first, like ORDER BY ts DESC
  ['Bakery', 48.6, 11.3],
  ['Bakry', 48.60027, 11.3],                        // 30 m away: older spelling of the same place
  ['Outdated', 48.61, 11.31],                       // covered by an existing entry
  ['Club', 48.62, 11.32],
];
fs.writeFileSync(state, legacy.map(([n, a, o]) => `L\t${b64(n)}\t${a}\t${o}\n`).join('')
  + `F\t7\t${b64('Current')}\t48.6101\t11.31\t200\n`);
const oldRows = () => fs.readFileSync(state, 'utf8').split('\n').filter(l => l.startsWith('L\t')).join('\n');
const before = oldRows();
page = await open();
check('old name shows at the stay', await stayName(page, 0) === 'Bakery' && await stayName(page, 2) === 'Club');
check('existing entry wins over the old name', await stayName(page, 1) === 'Current');
await openSettings(page);
let names = places().map(p => p.name).sort();
check('one entry per place, newest name', JSON.stringify(names) === '["Bakery","Club","Current"]', JSON.stringify(names));
await page.close();
page = await open();
check('second start adds nothing', places().length === 3);
await pencil(page, 0, '');
await page.close();
page = await open();
check('cleared name does not come back, the area name stays on the other stay',
  await stayName(page, 0) === 'Unknown place' && await stayName(page, 3) === 'Bakery' && places().length === 3);
check('old table is unchanged', oldRows() === before);
await page.close();

console.log('--- markup');
fs.writeFileSync(state, '');
const evil = '<img src=x onerror=__x=1>';
page = await open();
await pencil(page, 0, evil);
await openSettings(page);
await form(page, evil, '48.6', '11.3', '120');
await form(page, '"><b>bold</b>', '48.61', '11.31', '120');
check('HTML stays text at the stays', await stayName(page, 0) === evil && await stayName(page, 1) === '"><b>bold</b>');
check('HTML stays text in the list', await rows(page).filter({ hasText: evil }).count() === 1
  && await page.locator('#favList img, #favList b, #chain img, #chain .nmTxt b').count() === 0
  && !(await page.evaluate(() => window.__x)));
await page.close();

check('no JS errors', !errors.length, errors.join(' | '));
await browser.close();
fs.rmSync(tmp, { recursive: true, force: true });
console.log(failed ? `${failed} failed` : 'all passed');
process.exit(failed ? 1 : 0);
