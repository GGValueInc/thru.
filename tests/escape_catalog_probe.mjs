// Ids, names and sizes from the catalog and from installed packages that contain quotes
// or tags must stay text: no element, no script, and the id reaches the bridge unchanged.
//
//   node tests/escape_catalog_probe.mjs     (APP=<app.html> checks another copy)
//
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const url = 'file://' + path.resolve(process.env.APP || path.join(here, '..', 'android', 'assets', 'app.html'));
const ID = `x"><img src=x onerror="window.__pwned=1"><script>window.__pwned=1</script>`;
const SIZE = `<img src=x onerror="window.__pwned=1">`;

let failed = 0;
const check = (name, ok, detail = '') => {
  if (!ok) failed++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
};

const mock = `window.__calls = [];
const ID = ${JSON.stringify(ID)}, SIZE = ${JSON.stringify(SIZE)};
window.Android = new Proxy({
  today: () => JSON.stringify({ date: '2026-12-25', running: true, bg: true, points: 0, chain: [], segments: [],
    path: [], totals: {}, stepsState: 'ok' }),
  days: () => '[]',
  packs: () => JSON.stringify([{ id: ID, name: ID, level: 'city', size: 3000000, parent: ID }]),
  catalog: () => JSON.stringify({ packages: [{ id: 'c' + ID, name: 'Area', level: 'city', size: SIZE }] }),
  packTiles: () => '0', diag: () => '{}', favoritesJson: () => '[]',
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  monthSummary: () => '{"days":[],"km":0,"active":0}',
  downloadPack: id => { __calls.push(['downloadPack', id]); return 'badid'; },
  deletePack: id => { __calls.push(['deletePack', id]); return 'ok'; },
  prepareTiles: id => { __calls.push(['prepareTiles', id]); return 'badid'; },
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
const page = await browser.newPage({ viewport: { width: 393, height: 852 } });
page.on('pageerror', e => check('no JS error', false, e.message));
const alerts = [];
page.on('dialog', d => { alerts.push(d.message()); d.accept(); });
await page.addInitScript(mock);
await page.goto(url);
await page.waitForTimeout(600);
await page.evaluate(() => {
  const o = document.getElementById('onb'); o.classList.remove('on'); o.hidden = true; o.style.display = 'none';
  document.getElementById('btnSettings').click();
  document.getElementById('btnAddArea').click();
});
await page.waitForTimeout(400);

const injected = await page.evaluate(() => document.querySelectorAll('#packList img, #packList script, #packAdd img, #packAdd script').length);
check('no element created from catalog or package fields', injected === 0, String(injected));
check('no script ran', !(await page.evaluate(() => window.__pwned)));
const attr = sel => page.evaluate(sel => { const e = document.querySelector(sel); return e ? Object.values(e.dataset)[0] : null; }, sel);
check('data-del holds the id as text', await attr('#packList [data-del]') === ID);
check('data-prep holds the id as text', await attr('#packList [data-prep]') === ID);
check('data-get holds the id as text', await attr('#packAdd [data-get]') === 'c' + ID);
check('name is shown as text', (await page.locator('#packList .nm').first().textContent()).startsWith(ID));

await page.evaluate(() => document.querySelector('#packAdd [data-get]').click());
const calls = await page.evaluate(() => __calls);
check('download passes the id unchanged', calls.some(c => c[0] === 'downloadPack' && c[1] === 'c' + ID));
check('a refused id is reported', alerts.some(a => /invalid id/.test(a)), alerts.join(' | '));

await browser.close();
process.exit(failed ? 1 : 0);
