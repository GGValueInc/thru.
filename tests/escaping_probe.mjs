// Place names with quotes, apostrophes, angle brackets and entities must show up
// as text everywhere, keep attributes intact and reach the bridge unchanged.
//
//   node tests/escaping_probe.mjs     (APP=<app.html> checks another copy)
//
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const url = 'file://' + path.resolve(process.env.APP || path.join(here, '..', 'android', 'assets', 'app.html'));
const NAMES = [
  `Ort "x" <b>&'“ &amp;`,
  `"><img src=x onerror="window.__pwned=1"> \\' ');window.__pwned=1;//`,
];
const T = h => new Date(`2026-12-17T${String(h).padStart(2, '0')}:00:00`).getTime();

let failed = 0;
const check = (name, ok, detail = '') => {
  if (!ok) failed++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
};

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
for (const name of NAMES) {
  console.log('-- name ' + name);
  const chain = [
    { stop: 1, name, conf: 1, kind: 'shop', start: T(8), end: T(9), lat: 48.6, lon: 12.3, steps: 5, visits: 1 },
    { stop: 1, name: 'Unknown place', conf: 0, kind: '', start: T(10), end: T(11), lat: 48.7, lon: 12.4, steps: 5, visits: 1 },
  ];
  const day = { date: '2026-12-17', running: true, bg: true, points: 10, segments: [], chain, path: [],
    totals: {}, stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null };
  const mock = `window.__calls = []; window.__day = ${JSON.stringify(day)};
const NAME = ${JSON.stringify(name)};
window.Android = new Proxy({ day: () => JSON.stringify(__day), today: () => JSON.stringify(__day),
  days: () => JSON.stringify(['2026-12-17']), packs: () => '[]', running: () => true,
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  monthSummary: () => JSON.stringify({ days: [], km: 0, active: 0 }), diag: () => '{}',
  suggest: () => JSON.stringify([{ name: NAME, dist: 12, own: true }]),
  favoritesJson: () => JSON.stringify([{ id: 1, name: NAME, radius: 120, visits: 1, secs: 60 }]),
  setPlaceName: (...a) => { __calls.push(['setPlaceName', ...a]); return 'ok'; },
  linkStops: (...a) => { __calls.push(['linkStops', ...a]); return 'ok'; } },
  { get: (t, k) => (k in t ? t[k] : (() => '')) });`;
  const page = await browser.newPage({ viewport: { width: 393, height: 852 } });
  page.on('pageerror', e => check('no JS error', false, e.message));
  await page.addInitScript(mock);
  await page.goto(url);
  await page.waitForTimeout(600);
  const freeze = () => page.evaluate(() => { for (let i = 1; i < 10000; i++) clearInterval(i); });
  await freeze();
  await page.evaluate(() => { const o = document.getElementById('onb'); o.classList.remove('on'); o.hidden = true; o.style.display = 'none'; });
  const injected = sel => page.evaluate(sel => document.querySelectorAll(`${sel} b:not(.line b):not(.sugg b), ${sel} img`).length
    + (window.__pwned ? 1 : 0), sel);
  const node = page.locator('#chain .node').first();
  const settle = async () => { await page.waitForTimeout(500); await freeze(); };

  check('row shows the name as text', await node.locator('.nmTxt').textContent() === name);
  check('no HTML created in the row', await page.evaluate(() => !document.querySelector('#chain .nmTxt *, #chain img')));
  check('data-name intact', await node.getAttribute('data-name') === name);
  const attrs = await node.locator('.linkBtn').evaluate(b => b.getAttributeNames().sort().join(','));
  check('⛓ attributes intact', attrs === 'aria-label,class,onclick,role,tabindex,title', attrs);

  // ⛓ from the named place to the unknown one hands the name to the bridge.
  await node.locator('.linkBtn').click();
  const hint = await page.locator('#linkHint').textContent();
  check('⛓ hint carries the exact name', hint.includes(`“${name}”`), hint);
  await page.locator('#chain .node .linkBtn').nth(1).click();
  await settle();
  let calls = await page.evaluate(() => __calls);
  check('⛓ stores the exact name', calls.some(c => c[0] === 'setPlaceName' && c[3] === name)
    && calls.some(c => c[0] === 'linkStops'), JSON.stringify(calls));

  // ✎ shows the name in the input and saves it unchanged.
  await page.evaluate(() => { __calls.length = 0; });
  await node.locator('.editBtn').click();
  check('✎ input holds the exact name', await node.locator('.namein').inputValue() === name);
  const sug = node.locator('.sug');
  check('suggestion as text', await sug.locator('span').textContent() === name
    && await sug.getAttribute('data-name') === name);
  check('no HTML in the suggestions', await node.locator('.sugg img, .sugg span *').count() === 0);
  await node.locator('.savename').click();
  await settle();
  calls = await page.evaluate(() => __calls);
  check('✎ saves the exact name', calls.some(c => c[0] === 'setPlaceName' && c[3] === name), JSON.stringify(calls));

  // Calendar day view and the saved places in Settings.
  await page.evaluate(() => { document.getElementById('btnCalendar').click(); window.__calPick('2026-12-17'); });
  await page.waitForTimeout(200);
  check('calendar shows the name as text', await page.locator('#calDay .calRow b').first().textContent() === name);
  check('no HTML in the calendar', await injected('#calDay .calRow b') === 0
    && await page.locator('#calDay .calRow b *').count() === 0);
  check('settings list shows the name as text', await page.locator('#favList .fName').textContent() === name
    && await page.locator('#favList .fName *').count() === 0);
  check('nothing executed', !(await page.evaluate(() => window.__pwned)));
  await page.close();
}
await browser.close();
console.log(failed ? `${failed} FAILED` : 'ALL PASSED');
process.exit(failed ? 1 : 0);
