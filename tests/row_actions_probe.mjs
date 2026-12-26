// Action bar on its own line below the row text, flush right, 44 px targets,
// no horizontal overflow. Prints the measured values per row.
//
//   node tests/row_actions_probe.mjs     (APP=<app.html> measures another copy,
//                                         SHOTS=<dir> writes screenshots)
//
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const url = 'file://' + path.resolve(process.env.APP || path.join(here, '..', 'android', 'assets', 'app.html'));
const T = (h, m) => new Date(`2026-12-17T${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:00`).getTime();
const leg = (mode, a, b, dist) => ({ stop: 0, mode, start: a, end: b, dist, steps: 900,
  parts: [{ mode, start: a, end: b, dist, auto: mode, conf: 0.82 }] });
const chain = [
  { stop: 1, name: 'Kindergarten St. Martin', conf: 0, kind: 'school', start: T(7, 46), end: T(9, 31), lat: 48.6, lon: 12.3, steps: 1842, visits: 2 },
  leg('walk', T(9, 32), T(9, 40), 700),
  { stop: 1, name: 'Penny', conf: 1, kind: 'shop', start: T(9, 42), end: T(9, 50), lat: 48.61, lon: 12.31, steps: 60, visits: 1 },
  { stop: 0, mode: 'drive', start: T(10, 0), end: T(11, 9), dist: 72500, steps: 0, parts: [
    { mode: 'drive', start: T(10, 0), end: T(10, 30), dist: 40000, auto: 'walk' },
    { mode: 'drive', start: T(10, 35), end: T(11, 9), dist: 32500, auto: 'drive' }] },
  { stop: 0, mode: 'unknown', start: T(11, 10), end: T(11, 30), dist: 0, steps: -1, gap: true,
    parts: [{ mode: 'unknown', auto: 'unknown', gap: true, start: T(11, 10), end: T(11, 30), dist: 0 }] },
];
const day = { date: '2026-12-17', running: true, bg: true, points: 700, segments: [], chain,
  path: [[48.6, 12.3]], totals: {}, stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null };
const mock = `window.__day = ${JSON.stringify(day)};
window.Android = new Proxy({ day: () => JSON.stringify(__day), today: () => JSON.stringify(__day),
  days: () => '[]', packs: () => '[]', packTiles: () => '0', packData: () => null,
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  running: () => true, getProfile: () => 'normal', monthSummary: () => '{}', diag: () => '{}',
  stepsState: () => 'ok', lastPoint: () => '{}' }, { get: (t, k) => (k in t ? t[k] : (() => '')) });
window.Journal = { list: (d, rows) => JSON.stringify({ rows: JSON.parse(rows).map((r, i) =>
    i < 2 ? [{ id: i + 1, kind: 'audio', created: ${T(8, 0)} }] : []), loose: [] }),
  setOverlay: () => {}, image: () => '' };`;

let failed = 0;
const check = (name, ok, detail = '') => {
  if (!ok) failed++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
};

const measure = () => [...document.querySelectorAll('#chain .node, #chain .link')].map(row => {
  const n = Math.round, R = e => e.getBoundingClientRect();
  const bar = row.querySelector('.rowActs'), what = row.querySelector('.what'), media = row.querySelector('.media');
  const btns = [...bar.children], boxes = btns.map(R);
  const hit = btns.every(b => {
    b.scrollIntoView({ block: 'center' });
    const r = R(b);
    // middle of each edge: the rounded corners are outside the hit area by design
    return [[1, r.height / 2], [r.width - 1, r.height / 2], [r.width / 2, 1], [r.width / 2, r.height - 1]].every(([x, y]) => b.contains(document.elementFromPoint(r.left + x, r.top + y)));
  });
  const cs = getComputedStyle(row);
  const inner = R(row).right - parseFloat(cs.paddingRight) - parseFloat(cs.borderRightWidth);
  return {
    row: row.className, gap: row.dataset.gap === '1', rowH: n(R(row).height), textW: n(R(what).width),
    icons: btns.map(b => b.classList.contains('linkBtn') ? 'link' : b.classList.contains('plusBtn') ? 'plus' : 'edit').join(','),
    w: Math.min(...boxes.map(r => r.width)), h: Math.min(...boxes.map(r => r.height)),
    svg: [...new Set(btns.map(b => { const r = R(b.querySelector('svg')); return n(r.width) + 'x' + n(r.height); }))].join(' '),
    gaps: boxes.slice(1).map((r, i) => n(r.left - boxes[i].right)).join(','),
    below: n(R(bar).top - R(what).bottom), right: n(inner - boxes[boxes.length - 1].right),
    mediaBelow: media && media.childElementCount ? n(R(media).top - R(bar).bottom) : null,
    oneLine: new Set(boxes.map(r => n(r.top))).size === 1, hit,
    cut: [...row.querySelectorAll('.nmTxt, .line > span, .txt > span, .unconf')]
      .filter(e => e.scrollWidth > e.clientWidth).map(e => e.textContent),
  };
});

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
for (const [width, height] of [[360, 640], [393, 852]]) {
  console.log('-- width ' + width);
  const page = await browser.newPage({ viewport: { width, height } });
  page.on('pageerror', e => check('no JS error', false, e.message));
  await page.addInitScript(mock);
  await page.goto(url);
  await page.waitForTimeout(700);
  await page.evaluate(() => {
    for (let i = 1; i < 10000; i++) clearInterval(i);
    const o = document.getElementById('onb');
    o.classList.remove('on'); o.hidden = true; o.style.display = 'none';
  });
  const overflow = () => page.evaluate(() => Math.max(
    document.documentElement.scrollWidth - document.documentElement.clientWidth,
    ...[...document.querySelectorAll('#chain *')].map(e => Math.round(e.getBoundingClientRect().right - document.documentElement.clientWidth))));
  const verify = async state => {
    const rows = await page.evaluate(measure);
    for (const r of rows) console.log('     ' + JSON.stringify(r));
    check(state + ': bar below the text', rows.every(r => r.below >= 0));
    check(state + ': bar flush right, one line', rows.every(r => r.right === 0 && r.oneLine));
    check(state + ': targets at least 44 x 44 and hittable', rows.every(r => r.w >= 44 && r.h >= 44 && r.hit));
    check(state + ': every row has edit, link, plus', rows.every(r => r.icons === 'edit,link,plus'));
    check(state + ': media under the bar', rows.every(r => r.mediaBelow === null || r.mediaBelow >= 0));
    const o = await overflow();
    check(state + ': no horizontal overflow', o <= 0, String(o));
  };
  await verify('rows');
  if (process.env.SHOTS) await page.locator('#chain').screenshot({ path: `${process.env.SHOTS}/rows-${width}.png` });
  await page.locator('#chain .node .linkBtn').first().click();
  await verify('linking');
  if (process.env.SHOTS) await page.locator('#chain').screenshot({ path: `${process.env.SHOTS}/armed-${width}.png` });
  await page.keyboard.press('Escape');
  await page.locator('#chain .node .editBtn').first().click();
  check('editor opens below the bar', await page.evaluate(() => {
    const n = document.querySelector('#chain .node');
    return n.querySelector('.editrow').getBoundingClientRect().top >= n.querySelector('.rowActs').getBoundingClientRect().bottom;
  }));
  const o = await overflow();
  check('editor: no horizontal overflow', o <= 0, String(o));
  if (process.env.SHOTS) await page.locator('#chain').screenshot({ path: `${process.env.SHOTS}/editor-${width}.png` });
  await page.close();
}
await browser.close();
console.log(failed ? `${failed} FAILED` : 'ALL PASSED');
process.exit(failed ? 1 : 0);
