// Gap rows ("no GPS") carry the link symbol and link like any other leg.
//
//   node tests/gap_link_probe.mjs     (APP=<app.html> checks another copy,
//                                      SHOTS=<dir> writes a screenshot)
//
// The merge itself is Java (LegLinks), covered by tests/java/LinkTest.java.
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const url = 'file://' + path.resolve(process.env.APP || path.join(here, '..', 'android', 'assets', 'app.html'));
const T = (h, m) => new Date(2026, 11, 17, h, m).getTime();
const gap = (a, b) => ({ stop: 0, mode: 'unknown', auto: 'unknown', gap: 1, start: a, end: b, dist: 0, steps: 400, parts: [] });
const G1 = T(9, 31), G2 = T(11, 10), LEG = T(10, 0);
const chain = [
  { stop: 1, name: 'Penny', conf: 1, kind: 'shop', start: T(9, 0), end: G1, lat: 48.6, lon: 12.3, steps: 60, visits: 1 },
  gap(G1, T(9, 59)),
  { stop: 0, mode: 'drive', start: LEG, end: G2, dist: 40000, steps: 0,
    parts: [{ mode: 'drive', auto: 'drive', start: LEG, end: G2, dist: 40000 }] },
  gap(G2, T(11, 30)),
];
const day = { date: '2026-12-17', running: true, bg: true, points: 700, segments: [], chain,
  path: [[48.6, 12.3]], totals: {}, stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null };
const mock = `window.__day = ${JSON.stringify(day)}; window.__calls = [];
window.Android = new Proxy({ day: () => JSON.stringify(__day), today: () => JSON.stringify(__day),
  days: () => '[]', packs: () => '[]', packTiles: () => '0', packData: () => null,
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  running: () => true, getProfile: () => 'normal', monthSummary: () => '{}', diag: () => '{}',
  stepsState: () => 'ok', lastPoint: () => '{}',
  linkLegs: (a, b) => { __calls.push(['linkLegs', a, b]); return 'ok'; },
  linkStops: (a, b) => { __calls.push(['linkStops', a, b]); return 'ok'; } },
  { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

let failed = 0;
const check = (name, ok, detail = '') => {
  if (!ok) failed++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
};

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
const page = await browser.newPage({ viewport: { width: 360, height: 640 } });
page.on('pageerror', e => check('no JS error', false, e.message));
await page.addInitScript(mock);
await page.goto(url);
await page.waitForTimeout(700);
await page.evaluate(() => {
  for (let i = 1; i < 10000; i++) clearInterval(i);
  const o = document.getElementById('onb');
  o.classList.remove('on'); o.hidden = true; o.style.display = 'none';
});

const gaps = await page.evaluate(() => [...document.querySelectorAll('#chain .link[data-gap="1"]')].map(row => {
  const b = row.querySelector('.linkBtn'), r = b && b.getBoundingClientRect();
  return { w: r ? r.width : 0, h: r ? r.height : 0, noGps: row.textContent.includes('no GPS'),
    icons: [...row.querySelector('.rowActs').children].map(c => c.classList[1]).join(',') };
}));
check('two gap rows', gaps.length === 2);
check('(a) gap rows show the link symbol, 44 x 44', gaps.every(g => g.w === 44 && g.h === 44), JSON.stringify(gaps));
check('gap rows keep "no GPS", edit and plus', gaps.every(g => g.noGps && g.icons === 'editBtn,linkBtn,plusBtn'));

const tap = async (start, sel = '.link') => {
  await page.locator(`#chain ${sel}[data-start="${start}"] .linkBtn`).click();
  await page.waitForTimeout(400);
};
const calls = () => page.evaluate(() => __calls.splice(0));
const run = async (name, a, b) => {
  await calls();
  await tap(a); await tap(b);
  const c = await calls();
  check(name, JSON.stringify(c) === JSON.stringify([['linkLegs', String(a), String(b)]]), JSON.stringify(c));
};
await run('(b) gap + gap calls linkLegs with both starts', G1, G2);
await run('(c) gap + GPS leg', G1, LEG);
await run('(c) GPS leg + gap', LEG, G2);

await tap(G1); await tap(T(9, 0), '.node');
check('gap + place is refused', (await calls()).length === 0, await page.locator('#linkHint').textContent());

await tap(G1);
const over = await page.evaluate(() => Math.max(
  document.documentElement.scrollWidth - document.documentElement.clientWidth,
  ...[...document.querySelectorAll('#chain *')].map(e => Math.round(e.getBoundingClientRect().right - document.documentElement.clientWidth))));
check('(d) no horizontal overflow at 360 px (armed)', over <= 0, String(over));
if (process.env.SHOTS) await page.locator('#chain').screenshot({ path: `${process.env.SHOTS}/gap-link-360.png` });
await browser.close();
console.log(failed ? `${failed} FAILED` : 'ALL PASSED');
process.exit(failed ? 1 : 0);
