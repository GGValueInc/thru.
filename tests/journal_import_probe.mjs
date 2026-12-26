// Attaching existing files: the two extra menu entries, the bridge target, the
// menu on an earlier day and the visible capture time. The pickers themselves
// need a device.
//
//   node tests/journal_import_probe.mjs        (SHOTS=<dir> writes screenshots)
//
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const url = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');
const iso = back => {
  const d = new Date(); d.setDate(d.getDate() - back);
  return d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0');
};
const mock = `window.__calls = []; window.__items = [[], []];
const iso = d => d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0');
const make = date => {
  const T = h => new Date(date + 'T' + String(h).padStart(2, '0') + ':00:00').getTime();
  return JSON.stringify({ date, running: true, bg: true, points: 10, segments: [], path: [], totals: {},
    stepsState: 'ok', chain: [
      { stop: 1, name: 'Penny', conf: 0, kind: 'shop', start: T(8), end: T(9), lat: 48.6, lon: 12.3, steps: 5, visits: 1 },
      { stop: 0, mode: 'drive', start: T(9), end: T(10), dist: 1300, steps: 0, parts: [] }] });
};
window.Android = new Proxy({ today: () => make(iso(new Date())), day: d => make(d),
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  packs: () => '[]' }, { get: (t, k) => (k in t ? t[k] : () => '') });
const log = (...a) => __calls.push(a);
window.Journal = {
  list: d => { window.__listDay = d; return JSON.stringify({ rows: __items, loose: [], playing: -1 }); },
  setOverlay: () => {}, image: () => 'data:image/gif;base64,R0lGODlhAQABAIAAAFvkmwAAACwAAAAAAQABAAACAkQBADs=',
  pickPhotos: t => log('pickPhotos', JSON.parse(t)), pickAudio: t => log('pickAudio', JSON.parse(t)),
};`;

let failed = 0;
const check = (name, ok, detail = '') => {
  if (!ok) failed++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
};
const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
for (const [width, height] of [[360, 640], [420, 800]]) {
  console.log('-- width ' + width);
  const page = await browser.newPage({ viewport: { width, height } });
  page.on('pageerror', e => check('no JS error', false, e.message));
  await page.addInitScript(mock);
  await page.goto(url);
  await page.waitForTimeout(500);
  await page.evaluate(() => {
    for (let i = 1; i < 10000; i++) clearInterval(i);
    document.getElementById('onb').style.display = 'none';
  });
  for (let i = 0; i < 3; i++) await page.locator('#btnPrev').click();
  const early = iso(3);
  check('earlier day is shown', await page.evaluate(() => window.__listDay) === early, early);
  check('plus on stop and movement of that day', await page.locator('#chain .node .plusBtn').isVisible()
    && await page.locator('#chain .link .plusBtn').isVisible());

  await page.locator('#chain .node .plusBtn').click();
  const labels = await page.locator('#jBox button').allTextContents();
  check('menu entries', labels.join('|') === 'Record audio|Take photo|Photo from gallery|Audio file|Write a note|Cancel', labels.join('|'));
  check('whole menu inside the screen', await page.evaluate(() => [...document.querySelectorAll('#jBox button')]
    .every(b => { const r = b.getBoundingClientRect(); return r.top >= 0 && r.bottom <= innerHeight && r.height >= 40; })));
  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/import-menu-${width}.png` });
  await page.getByText('Photo from gallery').click();
  let c = (await page.evaluate(() => __calls)).find(x => x[0] === 'pickPhotos');
  check('gallery gets the stop of the earlier day', !!c && c[1].type === 'place' && c[1].lat === 48.6
    && c[1].start === new Date(early + 'T08:00:00').getTime());
  check('menu closes', !(await page.locator('#jSheet').isVisible()));

  await page.locator('#chain .link .plusBtn').click();
  await page.getByText('Audio file', { exact: true }).click();
  c = (await page.evaluate(() => __calls)).find(x => x[0] === 'pickAudio');
  check('audio file gets the movement of the earlier day', !!c && c[1].type === 'movement'
    && c[1].start === new Date(early + 'T09:00:00').getTime());

  await page.evaluate(() => {
    __items[0] = [{ id: 1, kind: 'image', created: new Date(2019, 6, 4, 15, 30).getTime() }];
    __items[1] = [{ id: 2, kind: 'audio', created: new Date(2019, 6, 4, 16, 45).getTime() }];
    __journal('saved', 'Photo added');
  });
  await page.locator('#chain .node .mediaIcon[data-kind="image"]').click();
  check('photo shows its capture time', await page.locator('#mediaOverlayList .mWhen').isVisible()
    && (await page.locator('#mediaOverlayList .mWhen').textContent()) === '4/7/2019 15:30');
  await page.locator('#mediaOverlayClose').click();
  await page.locator('#chain .link .mediaIcon[data-kind="audio"]').click();
  check('audio shows its time', (await page.locator('#mediaOverlayList .mPlay').textContent()).includes('4/7/2019 16:45'));
  await page.locator('#mediaOverlayClose').click();
  const over = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
  check('no horizontal overflow', over <= 0, String(over));
  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/import-media-${width}.png`, fullPage: true });
  await page.close();
}
await browser.close();
console.log(failed ? `${failed} FAILED` : 'ALL PASSED');
process.exit(failed ? 1 : 0);
