// Calendar: visits and steps per place agree with the rows of Home on a day with location
// jumps, an open calendar rests while nothing changes, and the close button stays in reach.
// The day is made up. Run: CHROME_PATH=... node tests/neo_calendar_load_probe.mjs
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const pageUrl = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');
const T = h => new Date('2026-11-10T00:00:00').getTime() + h * 3600000;
const stop = (name, a, b, steps, visits, lat) => ({ stop: 1, name, conf: 1, kind: 'own', start: T(a), end: T(b), lat, lon: 9.1829, steps, visits });
const trip = (mode, a, b, steps, dist) => ({ stop: 0, mode, start: T(a), end: T(b), dist, steps, parts: [] });
// `visits` as the app writes it: seven and five raw stays merged into the two rows of Home.
const day = {
  date: '2026-11-10', running: true, bg: true, points: 2880, segments: [], path: [], totals: {},
  stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null,
  chain: [stop('Home', 0, 9, 935, 7, 48.7758), trip('walk', 9, 9.3, 1200, 3300), stop('Office', 9.3, 17, 0, 1, 48.8058),
    trip('drive', 17, 17.3, 0, 3300), stop('Home', 17.3, 24, 3300, 5, 48.7758)]
};
const mock = `window.__n = { day: 0, month: 0 }; window.__day = ${JSON.stringify(day)};
window.Journal = { list: () => '{"rows":[],"loose":[],"playing":-1}', status: () => '{"playing":-1,"on":false}', setOverlay() {}, image: () => '' };
window.Android = new Proxy({
  day: () => { __n.day++; return JSON.stringify(__day); }, today: () => JSON.stringify(__day), days: () => '["2026-11-10"]',
  monthSummary: ym => { __n.month++; return JSON.stringify({ ym, days: Array.from({ length: 30 }, (_, i) => ({ d: i + 1, km: i, n: 9 })), km: 9, active: 30 }); },
  packs: () => '[]', packTiles: () => '0', running: () => true, getProfile: () => 'normal', favoritesJson: () => '[]',
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }), diag: () => '{}',
  stepsState: () => 'ok', lastPoint: () => '{}', pointCount: () => 2880, dayLabels: () => '{}'
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

let failed = 0;
const check = (name, ok, more) => { if (!ok) failed++; console.log((ok ? '  ✓ ' : '  ✗ ') + name + (ok ? '' : ' ' + JSON.stringify(more))); };
const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH, args: ['--no-sandbox'] });
for (const [w, h] of [[360, 640], [412, 915]]) {
  const page = await browser.newPage({ viewport: { width: w, height: h } });
  page.on('pageerror', e => check('no script error', false, e.message));
  await page.addInitScript(mock);
  await page.goto(pageUrl);
  await page.waitForTimeout(500);
  await page.evaluate(() => { const o = document.getElementById('onb'); if (o) { o.hidden = true; o.style.display = 'none'; } });
  console.log(`— ${w}x${h} —`);

  const rows = await page.evaluate(() => [...document.querySelectorAll('#chain .node .nmTxt')].map(e => e.textContent));
  await page.evaluate(() => { document.getElementById('btnCalNav').click(); __n.month = 0; window.__calPick('2026-11-10'); });
  const spots = await page.evaluate(() => [...document.querySelectorAll('#calDay .dBub')].map(b => ({
    name: b.querySelector('.n').textContent, visits: b.querySelector('.c').textContent, steps: (b.querySelector('.st') || { textContent: '' }).textContent })));
  const home = spots.find(s => s.name === 'Home') || {}, office = spots.find(s => s.name === 'Office') || {};
  check('visits are the rows of Home', rows.filter(r => r === 'Home').length === 2 && home.visits === '2×' && office.visits === '1×', { rows, spots });
  check('steps summed per place', home.steps === '4,235 steps', spots);
  check('without steps only the visits', office.steps === '', spots);
  check('a new selection does not read the month again', await page.evaluate(() => __n.month) === 0);

  await page.evaluate(() => { window.__calYm; __n.day = 0; window.__built = 0;
    new MutationObserver(() => window.__built++).observe(document.getElementById('calDay'), { childList: true }); });
  await page.waitForTimeout(1700);
  const rest = await page.evaluate(() => ({ day: __n.day, built: __built }));
  check('at rest nothing is read or rebuilt', rest.day === 0 && rest.built === 0, rest);

  // A real touch position while scrolled and while the month changes.
  let hit = 0;
  for (const top of [0, 60, 200, 5000]) {
    const at = await page.evaluate(top => { const c = document.getElementById('cal'); c.hidden = false; c.scrollTop = top;
      const r = document.getElementById('btnCloseCal').getBoundingClientRect(); return [r.left + r.width / 2, r.top + r.height / 2]; }, top);
    await page.mouse.click(at[0], at[1]);
    if (await page.evaluate(() => document.getElementById('cal').hidden)) hit++;
  }
  check('close works at every scroll position', hit === 4, hit);
  const at = await page.evaluate(() => { document.getElementById('cal').hidden = false; for (let i = 0; i < 12; i++) window.__calMonthShift(i < 6 ? -1 : 1);
    const r = document.getElementById('btnCloseCal').getBoundingClientRect(); return [r.left + r.width / 2, r.top + r.height / 2]; });
  await page.mouse.click(at[0], at[1]);
  check('close works right after paging', await page.evaluate(() => document.getElementById('cal').hidden));
  await page.close();
}
await browser.close();
console.log(failed ? failed + ' FAILED' : 'ALL PASSED');
process.exit(failed ? 1 : 0);
