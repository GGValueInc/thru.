// Place cards are lighter than what they sit on, and movement lines end 12 px short of
// the place markers. Measured at 360 and 393 px, also with media, editor and linking mode.
//
//   node tests/visual_probe.mjs     (SHOTS=<dir> writes screenshots)
//
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const url = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');
const T = (h, m) => new Date(`2026-12-17T${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:00`).getTime();
const leg = (mode, a, b, extra = {}) => ({ stop: 0, mode, start: a, end: b, dist: 700, steps: 900,
  parts: [{ mode, start: a, end: b, dist: 700, auto: mode, conf: 0.82 }], ...extra });
const stop = (name, a, b) => ({ stop: 1, name, conf: 1, kind: 'shop', start: a, end: b, lat: 48.6, lon: 12.3, steps: 60, visits: 1 });
const chain = [
  leg('walk', T(7, 0), T(7, 40)),                          // start of day: no place above
  stop('Kindergarten St. Martin', T(7, 46), T(9, 31)),
  leg('walk', T(9, 32), T(9, 40)),
  stop('Penny', T(9, 42), T(9, 50)),
  leg('drive', T(10, 0), T(10, 30)),                       // two rows between two places
  leg('unknown', T(10, 30), T(10, 50), { gap: true, parts: [{ mode: 'unknown', auto: 'unknown', gap: true, start: T(10, 30), end: T(10, 50), dist: 0 }] }),
  stop('Home', T(11, 0), T(12, 0)),
  leg('cycle', T(12, 0), T(12, 30)),                       // end of day: no place below
];
const day = { date: '2026-12-17', running: true, bg: true, points: 700, segments: [], chain,
  path: [[48.6, 12.3]], totals: {}, stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null };
const mock = `window.__day = ${JSON.stringify(day)};
window.Android = new Proxy({ day: () => JSON.stringify(__day), today: () => JSON.stringify(__day),
  days: () => '[]', packs: () => '[]', packTiles: () => '0',
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  running: () => true, getProfile: () => 'normal', monthSummary: () => '{}', diag: () => '{}',
  stepsState: () => 'ok', lastPoint: () => '{}',
  suggest: () => JSON.stringify([{ name: 'Bakery', dist: 20 }]) }, { get: (t, k) => (k in t ? t[k] : (() => '')) });
window.Journal = { list: (d, rows) => JSON.stringify({ rows: JSON.parse(rows).map((r, i) =>
    i === 1 || i === 2 ? [{ id: i, kind: 'audio', created: ${T(8, 0)} }] : []), loose: [] }),
  setOverlay: () => {}, image: () => '' };`;

let failed = 0;
const check = (name, ok, detail = '') => {
  if (!ok) failed++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
};

const measure = () => [...document.querySelectorAll('#chain > .link')].map(row => {
  const R = e => e.getBoundingClientRect(), r1 = v => Math.round(v * 10) / 10;
  const line = R(row.querySelector('.rail i'));
  const end = (sib, dist) => {
    if (!sib || !sib.classList.contains('node')) return null;
    const c = R(sib.querySelector('.circ'));
    return { gap: r1(dist(c)), axis: r1(Math.abs((c.left + c.right) / 2 - (line.left + line.right) / 2)) };
  };
  return {
    from: end(row.previousElementSibling, c => line.top - c.bottom),
    to: end(row.nextElementSibling, c => c.top - line.bottom),
    freeTop: r1(line.top - R(row).top), freeBottom: r1(R(row).bottom - line.bottom),
  };
});

const lum = css => {
  const [r, g, b] = css.match(/[\d.]+/g).slice(0, 3).map(v => v / 255)
    .map(v => v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
};
const ratio = (a, b) => (Math.max(lum(a), lum(b)) + 0.05) / (Math.min(lum(a), lum(b)) + 0.05);

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
for (const [width, height] of [[360, 640], [393, 852], [320, 640]]) {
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

  const c = await page.evaluate(() => {
    const s = (q, p) => getComputedStyle(document.querySelector(q))[p];
    return { page: s('body', 'backgroundColor'), dayCard: document.querySelector('#chain').closest('.card') && getComputedStyle(document.querySelector('#chain').closest('.card')).backgroundColor,
      place: s('#chain .node', 'backgroundColor'), border: s('#chain .node', 'borderTopColor'), radius: s('#chain .node', 'borderTopLeftRadius'),
      text: s('#chain .node .name', 'color'), sub: s('#chain .node .line', 'color'), icon: s('#chain .node .actBtn', 'color') };
  });
  console.log('     ' + JSON.stringify(c));
  check('place card lighter than page and day card', lum(c.place) > lum(c.dayCard) && lum(c.dayCard) > lum(c.page));
  const k = { text: ratio(c.text, c.place), sub: ratio(c.sub, c.place), icon: ratio(c.icon, c.place) };
  check('contrast on the place card (text/sub 4.5, icons 3)', k.text >= 4.5 && k.sub >= 4.5 && k.icon >= 3,
    Object.entries(k).map(([n, v]) => n + ' ' + v.toFixed(2)).join(', '));

  const verify = async state => {
    await page.waitForTimeout(350);
    const rows = await page.evaluate(measure);
    const ends = rows.flatMap(r => [r.from, r.to]).filter(Boolean);
    console.log('     ' + state + ' ' + JSON.stringify(rows.map(r => [r.from && r.from.gap, r.to && r.to.gap])));
    check(state + ': every end at a place is 12 px ± 1 from the marker', ends.length === 6 && ends.every(e => Math.abs(e.gap - 12) <= 1));
    check(state + ': line on the marker axis', ends.every(e => e.axis <= 1), 'max ' + Math.max(...ends.map(e => e.axis)));
    check(state + ': free day ends and leg-to-leg joints unchanged',
      rows[0].freeTop === 0 && rows[rows.length - 1].freeBottom === 0 && rows[2].freeBottom === 0 && rows[3].freeTop === 0);
    // The overview shows symbols only; the audio chips are measured inside the overlay.
    const chipH = [];
    const audioIcons = page.locator('#chain .mediaIcon[data-kind="audio"]');
    for (let k = 0; k < await audioIcons.count(); k++) {
      await audioIcons.nth(k).click();
      chipH.push(...(await page.locator('#mediaOverlayList .mPlay').evaluateAll(els => els.map(b => Math.round(b.getBoundingClientRect().height)))));
      await page.locator('#mediaOverlayClose').click();
    }
    const fit = await page.evaluate(() => {
      const box = document.getElementById('chain').getBoundingClientRect();
      return {
        inside: [...document.querySelectorAll('#chain > .node')].every(n => {
          const r = n.getBoundingClientRect(); return r.left >= box.left - 0.5 && r.right <= box.right + 0.5; }),
      };
    });
    check(state + ': place cards stay inside the day card', fit.inside);
    // 320 px is too narrow for the chip on one line; 360 px and up must manage it.
    if (width >= 360) check(state + ': audio chip on one line', chipH.length >= 1 && chipH.every(h => h <= 41), String(chipH));
    const o = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
    check(state + ': no horizontal overflow', o <= 0, String(o));
    if (process.env.SHOTS) await page.locator('#chain').screenshot({ path: `${process.env.SHOTS}/visual-${state}-${width}.png` });
  };
  await verify('rows');
  await page.locator('#chain .node .editBtn').first().click();
  await verify('editor');
  await page.keyboard.press('Escape');
  await page.waitForTimeout(300);
  await page.locator('#chain .node .linkBtn').nth(1).click();
  await verify('armed-place');
  await page.close();
}
await browser.close();
console.log(failed ? `${failed} FAILED` : 'ALL PASSED');
process.exit(failed ? 1 : 0);
