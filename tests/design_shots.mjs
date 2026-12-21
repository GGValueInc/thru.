// Zeigt die Hauptansicht (Tagesliste) statt der Einstellungen — für die Sichtprüfung
// des Designs. Der Einstellungs-Screenshot allein sagt nichts über die Liste.
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';
import fs from 'fs';

const here = path.dirname(fileURLToPath(import.meta.url));
const pageUrl = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');
const outDir = process.env.OUT || '/tmp/design-shots';
fs.mkdirSync(outDir, { recursive: true });

const T = (h, m) => new Date(`2026-12-17T${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:00`).getTime();
const chain = [
  { stop: 1, name: 'Kindergarten St. Martin', conf: 1, kind: 'school', start: T(7, 46), end: T(7, 56), lat: 48.60, lon: 12.30, steps: 72, visits: 1, fav: 1 },
  { stop: 0, mode: 'walk', start: T(7, 58), end: T(8, 6), dist: 750, steps: 0,
    parts: [{ mode: 'walk', start: T(7, 58), end: T(8, 6), dist: 750, auto: 'walk' }] },
  { stop: 1, name: 'Penny', conf: 0, kind: 'shop', start: T(8, 5), end: T(8, 15), lat: 48.61, lon: 12.31, steps: 96, visits: 1, fav: 0 },
  { stop: 0, mode: 'drive', start: T(8, 17), end: T(9, 26), dist: 72500, steps: 0,
    parts: [{ mode: 'drive', start: T(8, 17), end: T(8, 40), dist: 21200, auto: 'drive' },
            { mode: 'drive', start: T(8, 44), end: T(9, 2), dist: 31800, auto: 'drive' }] },
  { stop: 1, name: 'Unknown place', conf: 0, kind: '', start: T(9, 30), end: T(9, 44), lat: 48.70, lon: 12.50, steps: 18, visits: 2, fav: 0 },
];
const day = { date: '2026-12-17', running: true, bg: true, points: 3971, segments: [], chain,
  path: [[48.6, 12.3], [48.7, 12.5]], totals: {}, stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null };

const bridge = `window.__day = ${JSON.stringify(day)};
window.Android = new Proxy({
  day: () => JSON.stringify(__day), today: () => JSON.stringify(__day), days: () => '[]',
  packs: () => JSON.stringify([{ id: 'vilsbiburg', name: 'Vilsbiburg', level: 'city', size: 129578, builtin: true, bbox: [48.395,12.275,48.505,12.44] }]),
  packTiles: () => '0',
  packData: () => JSON.stringify({ name: 'Vilsbiburg', bbox: [48.395,12.275,48.505,12.44], roads: [[2, [[48.45,12.35],[48.46,12.36]]],[1,[[48.44,12.33],[48.47,12.38]]]] }),
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  setupDone: () => 'ok', running: () => true, getProfile: () => 'normal', setProfile: () => {},
  favoritesJson: () => JSON.stringify([{ id: '1', name: 'Home', radius: 120, visits: 16, seconds: 71880 }]),
  monthSummary: () => JSON.stringify({ days: [], km: 0 }), diag: () => JSON.stringify({ recording: true }),
  stepsState: () => 'ok', pointCount: () => 3971, lastPoint: () => JSON.stringify({lat:'48.45',lon:'12.35'}),
  logTail: () => '', note: () => {}, linkLegs: () => 'ok', dayLabels: () => '{}'
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

const sizes = [['phone', 393, 852, 3], ['klein', 360, 640, 2], ['breit', 480, 1067, 3]];
const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH });

for (const [name, w, h, dpr] of sizes) {
  const ctx = await browser.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: dpr });
  const p = await ctx.newPage();
  await p.addInitScript(bridge);
  await p.goto(pageUrl);
  await p.waitForTimeout(700);
  await p.evaluate(() => {
    const o = document.getElementById('onb');
    if (o) { o.hidden = true; o.style.display = 'none'; o.classList.remove('on'); }
  });
  await p.waitForTimeout(900);   // Einblend-Animation auslaufen lassen
  await p.screenshot({ path: path.join(outDir, `day_${name}.png`) });

  // Einstellungen mit Segmentgruppe
  await p.evaluate(() => {
    const s = document.getElementById('settings');
    s.hidden = false; s.style.display = 'block';
    const pc = document.getElementById('profileCard');
    if (pc) pc.scrollIntoView({ block: 'center' });
  });
  await p.waitForTimeout(500);
  await p.screenshot({ path: path.join(outDir, `settings_${name}.png`) });
  await ctx.close();
}
await browser.close();
console.log('fertig:', outDir);
