// Journal surface in Chromium: plus button, choice sheet, recording sheet, media
// list and delete confirmation, against a mocked window.Journal bridge.
//
//   node tests/journal_probe.mjs        (SHOTS=<dir> writes screenshots)
//
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const url = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');
const T = h => new Date(`2026-12-17T${String(h).padStart(2, '0')}:00:00`).getTime();
const day = {
  date: '2026-12-17', running: true, bg: true, points: 10, segments: [], path: [],
  totals: {}, stepsState: 'ok',
  chain: [
    { stop: 1, name: 'Penny', conf: 0, kind: 'shop', start: T(8), end: T(9), lat: 48.6, lon: 12.3, steps: 5, visits: 1 },
    { stop: 0, mode: 'drive', start: T(9), end: T(10), dist: 1300, steps: 0, parts: [] },
  ],
};
const mock = `
window.__calls = []; window.__items = [[], []]; window.__secs = -1;
window.Android = new Proxy({ today: () => JSON.stringify(${JSON.stringify(day)}) },
  { get: (t, k) => (k in t ? t[k] : () => '') });
const log = (...a) => __calls.push(a);
const pix = 'data:image/gif;base64,R0lGODlhAQABAIAAAFvkmwAAACwAAAAAAQABAAACAkQBADs=';
window.Journal = {
  list: () => JSON.stringify({ rows: __items, loose: [], playing: -1 }),
  setOverlay: v => log('overlay', v),
  takePhoto: t => log('photo', JSON.parse(t)),
  startAudio: t => { log('audio', JSON.parse(t)); __secs = 3; __journal('recording', ''); },
  recordingSeconds: () => __secs,
  stopAudio: keep => { log('stop', keep); __secs = -1;
    __items[1] = [{ id: 2, kind: 'audio', created: ${T(9)} }]; __journal('stopped', 'Voice note added'); },
  image: () => pix, play: id => log('play', id),
  // Answers later, like the app: the row is written on the UI thread.
  addNote: (t, text) => { log('note', JSON.parse(t), text); setTimeout(() => {
    __items[0] = [{ id: 3, kind: 'note', text, created: ${T(9)} }]; __journal('saved', 'Note added'); }, 50); },
  remove: id => { log('remove', id); __items = [[], []]; __journal('changed', ''); },
};`;

let failed = 0;
const check = (name, ok, detail = '') => {
  if (!ok) failed++;
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
};
const exe = process.env.CHROME_PATH || chromium.executablePath();
const browser = await chromium.launch({ executablePath: exe });
for (const width of [360, 420]) {
  console.log('-- width ' + width);
  const page = await browser.newPage({ viewport: { width, height: 800 } });
  page.on('pageerror', e => check('no JS error', false, e.message));
  await page.addInitScript(mock);
  await page.goto(url);
  await page.waitForTimeout(300);
  await page.evaluate(() => {
    for (let i = 1; i < 10000; i++) clearInterval(i);
    document.getElementById('onb').style.display = 'none';
  });
  const calls = () => page.evaluate(() => window.__calls);
  check('plus on stop and on movement', await page.locator('#chain .node .plusBtn').count() === 1
    && await page.locator('#chain .link .plusBtn').count() === 1);
  await page.locator('#chain .node .plusBtn').click();
  const labels = await page.locator('#jBox button').allTextContents();
  check('choice sheet', labels.join('|') === 'Record audio|Take photo|Photo from gallery|Audio file|Write a note|Cancel', labels.join('|'));
  check('name editor stays closed', !(await page.locator('.editrow').isVisible()));
  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/choice-${width}.png` });
  await page.getByText('Write a note').click();
  await page.getByText('Save note').click();
  check('empty note is not sent', !(await calls()).some(x => x[0] === 'note'));
  await page.locator('#jNoteText').fill('<b>Bread</b> & milk');
  await page.getByText('Save note').click();
  await page.waitForTimeout(150);
  const n = (await calls()).find(x => x[0] === 'note');
  check('note gets the stop', !!n && n[1].type === 'place' && n[1].start === T(8));
  await page.locator('#chain .node .mediaIcon[data-kind="note"]').click();
  check('note appears as plain text',
    (await page.locator('#mediaOverlayList .mNoteText').allTextContents()).join() === '<b>Bread</b> & milk');
  await page.locator('#mediaOverlayClose').click();
  check('movements show no note icon', await page.locator('#chain .link .mediaIcon[data-kind="note"]').count() === 0);
  await page.locator('#chain .node .plusBtn').click();
  await page.getByText('Take photo').click();
  let c = (await calls()).find(x => x[0] === 'photo');
  check('photo gets the stop', !!c && c[1].type === 'place' && c[1].lat === 48.6 && c[1].end === T(9));
  await page.locator('#chain .link .plusBtn').click();
  await page.getByText('Record audio').click();
  c = (await calls()).find(x => x[0] === 'audio');
  check('audio gets the movement', !!c && c[1].type === 'movement' && c[1].start === T(9) && c[1].end === T(10));
  check('recording sheet with clock', (await page.locator('#jClock').textContent()) === '00:03');
  await page.mouse.click(5, 5);
  check('tap outside keeps recording', await page.locator('#jClock').isVisible());
  await page.getByText('Stop and save').click();
  check('audio icon appears', await page.locator('#chain .link .mediaIcon[data-kind="audio"]').count() === 1);
  await page.locator('#chain .link .mediaIcon[data-kind="audio"]').click();
  await page.locator('#mediaOverlayList .mPlay').click();
  check('play reaches the bridge', (await calls()).some(x => x[0] === 'play' && x[1] === '2'));
  await page.locator('#mediaOverlayClose').click();
  await page.evaluate(t => { __items[0] = [{ id: 1, kind: 'image', created: t }]; __journal('saved', 'Photo added'); }, T(8));
  check('photo icon appears', await page.locator('#chain .node .mediaIcon[data-kind="image"]').count() === 1);
  await page.locator('#chain .node .mediaIcon[data-kind="image"]').click();
  check('photo preview appears', await page.locator('#mediaOverlayList .mThumb img').count() === 1);
  await page.locator('#mediaOverlayClose').click();
  const over = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
  check('no horizontal overflow', over <= 0, String(over));
  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/media-${width}.png`, fullPage: true });
  await page.locator('#chain .node .mediaIcon[data-kind="image"]').click();
  await page.locator('#mediaOverlayList .mThumb').click();
  check('photo opens', await page.locator('#jBox img').isVisible());
  await page.getByText('Close', { exact: true }).click();
  await page.locator('#mediaOverlayList .mDel').click();
  check('delete asks first', !(await calls()).some(x => x[0] === 'remove'));
  await page.getByText('Keep', { exact: true }).click();
  check('keep does not delete', !(await calls()).some(x => x[0] === 'remove'));
  await page.locator('#mediaOverlayList .mDel').click();
  await page.locator('#jBox [data-act="confirm"]').click();
  check('confirm deletes', (await calls()).some(x => x[0] === 'remove' && x[1] === '1'));
  await page.close();
}
await browser.close();
console.log(failed ? `${failed} FAILED` : 'ALL PASSED');
process.exit(failed ? 1 : 0);
