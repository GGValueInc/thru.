// Prüft, wie eine Lückenzeile (no GPS) dargestellt wird.
// Eine Lücke hat kein Segment; ein Auswahlfeld dort nahm Änderungen an, die nirgends
// wirken konnten. Erwartet: kein Auswahlfeld, Art als Text, Kennzeichen "no GPS".
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const pageUrl = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');

const T = (h, m) => new Date(`2026-12-17T${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:00`).getTime();
const day = {
  date: '2026-12-17', running: true, bg: true, points: 700, segments: [],
  chain: [
    { stop: 1, name: 'Büro', conf: 1, kind: 'office', start: T(9, 0), end: T(9, 30), lat: 48.6, lon: 12.3, steps: 40, visits: 1, fav: 0 },
    // echte Fahrt mit Auswahlfeld
    { stop: 0, mode: 'drive', start: T(9, 32), end: T(9, 40), dist: 4200, steps: 0,
      parts: [{ mode: 'drive', start: T(9, 32), end: T(9, 40), dist: 4200, auto: 'drive' }] },
    // Lücke: kein Segment, kein Auswahlfeld erlaubt
    { stop: 0, mode: 'unknown', auto: 'unknown', start: T(9, 40), end: T(9, 52), dist: 0,
      steps: 0, gap: 1, parts: [] },
  ],
  path: [[48.6, 12.3]], totals: {}, stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null,
};

const bridge = `window.__day = ${JSON.stringify(day)};
window.Android = new Proxy({
  day: () => JSON.stringify(__day), today: () => JSON.stringify(__day), days: () => '[]',
  packs: () => '[]', packTiles: () => '0', packData: () => null,
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  setupDone: () => 'ok', running: () => true, getProfile: () => 'normal', favoritesJson: () => '[]',
  monthSummary: () => '{}', diag: () => '{}', stepsState: () => 'ok',
  pointCount: () => 700, lastPoint: () => '{}', logTail: () => '', note: () => {}
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH });
const page = await browser.newPage({ viewport: { width: 393, height: 852 } });
await page.addInitScript(bridge);
await page.goto(pageUrl);
await page.waitForTimeout(600);
await page.evaluate(() => {
  const o = document.getElementById('onb');
  if (o) { o.hidden = true; o.style.display = 'none'; o.classList.remove('on'); }
});
await page.waitForTimeout(400);

let problems = 0;
const check = (name, ok, detail) => {
  console.log(`${ok ? 'OK  ' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
  if (!ok) problems++;
};

const info = await page.evaluate(() => {
  const rows = [...document.querySelectorAll('#chain .link')];
  return rows.map(r => ({
    gap: r.dataset.gap,
    auswahl: !!r.querySelector('.modesel'),
    art: r.querySelector('.modesel') ? r.querySelector('.modesel').value : (r.querySelector('.what .txt') || {}).textContent,
    noGps: r.textContent.includes('no GPS'),
  }));
});

console.log('Zeilen:', JSON.stringify(info));
const gapRow = info.find(r => r.gap === '1');
const realRow = info.find(r => r.gap === '0');

check('Lückenzeile vorhanden', !!gapRow, gapRow ? 'gefunden' : 'fehlt');
if (gapRow) {
  check('Lücke ohne Auswahlfeld', !gapRow.auswahl, gapRow.auswahl ? 'hat eines' : 'keines');
  check('Lücke zeigt die Art als Text', /Unclear/i.test(String(gapRow.art)), String(gapRow.art));
  check('Lücke trägt "no GPS"', gapRow.noGps);
}
check('echte Fahrt behält Auswahlfeld', !!realRow && realRow.auswahl, realRow ? realRow.art : 'fehlt');

await browser.close();
console.log(problems === 0 ? 'LÜCKE WIE ERWARTET' : `${problems} Abweichung(en)`);
process.exit(problems === 0 ? 0 : 1);
