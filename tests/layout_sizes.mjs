// Layout-Prüfung über Bildschirmgrößen — im Browser statt im Emulator.
// Der Emulator auf einem geteilten Server hat den Valheim-Host lahmgelegt; hier läuft
// derselbe HTML-Stand in Chromium, nur eben ohne Android. Für die Frage "läuft eine
// Zeile seitlich heraus?" ist das dieselbe Aussage wie im Gerät, nur in Sekunden.
//
//   node tests/layout_sizes.mjs
//
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';
import fs from 'fs';

const here = path.dirname(fileURLToPath(import.meta.url));
const pageUrl = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');
const outDir = process.env.OUT || '/tmp/layout-shots';
fs.mkdirSync(outDir, { recursive: true });

const T = (h, m) => new Date(`2026-12-17T${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:00`).getTime();

// Ein Tag mit langen Texten — genau die Fälle, die vorher über den Rand liefen.
const chain = [
  { stop: 1, name: 'Kindergarten St. Martin', conf: 1, kind: 'school', start: T(7, 46), end: T(7, 56), lat: 48.60, lon: 12.30, steps: 72, visits: 1, fav: 0 },
  { stop: 0, mode: 'drive', start: T(7, 58), end: T(8, 6), dist: 750, steps: 0,
    parts: [{ mode: 'drive', start: T(7, 58), end: T(8, 6), dist: 750, auto: 'drive' }] },
  { stop: 1, name: 'Penny', conf: 0, kind: 'shop', start: T(8, 5), end: T(8, 15), lat: 48.61, lon: 12.31, steps: 96, visits: 1, fav: 0 },
  { stop: 0, mode: 'drive', start: T(8, 17), end: T(9, 26), dist: 72500, steps: 0,
    parts: [{ mode: 'drive', start: T(8, 17), end: T(8, 40), dist: 21200, auto: 'drive' },
            { mode: 'drive', start: T(8, 44), end: T(9, 2), dist: 31800, auto: 'drive' },
            { mode: 'drive', start: T(9, 8), end: T(9, 26), dist: 19500, auto: 'drive' }] },
  { stop: 1, name: 'Unknown place', conf: 0, kind: '', start: T(9, 30), end: T(9, 44), lat: 48.70, lon: 12.50, steps: 18, visits: 2, fav: 1 },
];

const day = {
  date: '2026-12-17', running: true, bg: true, points: 3971, segments: [], chain,
  path: [[48.6, 12.3], [48.7, 12.5]],
  totals: { walk: 0, run: 0, cycle: 0, drive: 0, still: 0, unknown: 0 },
  stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null,
};

const bridgeMock = `
window.Android = new Proxy({
  day: () => JSON.stringify(__day),
  today: () => JSON.stringify(__day),
  days: () => JSON.stringify(['2026-12-17']),
  packs: () => JSON.stringify([{ id: 'vilsbiburg', name: 'Vilsbiburg', level: 'city', size: 129578, builtin: true, bbox: [48.395,12.275,48.505,12.44] }]),
  packTiles: () => '0',
  packData: () => JSON.stringify({ name: 'Vilsbiburg', bbox: [48.395,12.275,48.505,12.44], roads: [[2, [[48.45,12.35],[48.46,12.36]]]] }),
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  setupDone: () => 'ok', running: () => true, getProfile: () => 'normal', setProfile: () => {},
  monthSummary: () => JSON.stringify({ days: [], km: 0, active: 0 }), favoritesJson: () => '[]',
  diag: () => JSON.stringify({ recording: true, fine: true, fixAge: 30 }), stepsState: () => 'ok',
  lastPoint: () => JSON.stringify({ lat: '48.45', lon: '12.35' }), pointCount: () => 3971,
  logTail: () => '', note: () => {}, linkLegs: () => 'ok', setLabel: () => 'ok',
  dayLabels: () => '{}', exportLabels: () => 'ok', exportRange: () => {}, backup: () => {}
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });
`;

const SIZES = [
  ['a_360x640', 360, 640, 2],     // kleines Telefon (720x1280 @ 320 dpi)
  ['b_393x852', 393, 852, 3],     // Pixel 5 (1080x2340 @ 440)
  ['c_412x915', 412, 915, 3],     // Pixel 7 (1080x2400 @ 420)
  ['d_480x1067', 480, 1067, 3],   // großes Telefon (1440x3200 @ 560)
  ['e_600x960', 600, 960, 2],     // kleines Tablet (1200x1920 @ 300)
];

const chrome = process.env.CHROME_PATH;
const browser = await chromium.launch({ executablePath: chrome, args: ['--no-sandbox'] });
let problems = 0;

for (const [name, w, h, dpr] of SIZES) {
  const ctx = await browser.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: dpr });
  const page = await ctx.newPage();
  await page.addInitScript(`window.__day = ${JSON.stringify(day)};${bridgeMock}`);
  await page.goto(pageUrl);
  await page.waitForTimeout(600);
  // Taktgeber anhalten und die Erststart-Karte wegnehmen — genau wie im UI-Test.
  await page.evaluate(() => { for (let i = 1; i < 10000; i++) clearInterval(i); });
  await page.evaluate(() => {
    const o = document.getElementById('onb');
    if (o) { o.classList.remove('on'); o.hidden = true; o.style.display = 'none'; }
  });
  await page.waitForTimeout(500);
  // Einstellungen einblenden, damit Orte-Liste und Logger mitgemessen werden.
  await page.evaluate(() => {
    const s = document.getElementById('settings');
    if (s) { s.hidden = false; s.style.display = 'block'; }
  });
  await page.waitForTimeout(300);

  // Überläufe messen: alles, was breiter ist als sein Behälter oder aus dem Bild ragt.
  const report = await page.evaluate(() => {
    const bad = [];
    const docW = document.documentElement.clientWidth;
    const scan = document.scrollingElement.scrollWidth;
    // Das ganze Dokument prüfen, nicht nur die Tagesliste: der Überlauf sass zuletzt
    // im Kopfbereich beim Aufnahmeknopf, den die alte Prüfung gar nicht ansah.
    for (const el of document.querySelectorAll('body *')) {
      const r = el.getBoundingClientRect();
      // Auch die Position prüfen: overflow-x:hidden versteckt den Überlauf, dann bleibt
      // scrollWidth klein, obwohl ein Element sichtbar über den Rand ragt.
      if (r.width > docW + 1 || r.right > docW + 1)
        bad.push({ what: (el.id || el.className || el.tagName).toString().slice(0, 40),
                   w: Math.round(r.width), right: Math.round(r.right) });
    }
    const rows = [...document.querySelectorAll('#chain .node, #chain .link')].map(el => {
      const r = el.getBoundingClientRect();
      return { cls: el.className, w: Math.round(r.width), right: Math.round(r.right), h: Math.round(r.height) };
    });
    return { docW, scan, bad: bad.slice(0, 6), rows, entries: rows.length };
  });

  const overflow = report.scan > report.docW + 1;
  if (overflow || report.bad.length) problems++;
  console.log(`${name} (${w}x${h}): Dokument ${report.docW}, Inhalt ${report.scan}`
    + `, Einträge ${report.entries}`
    + (overflow ? `  ← SEITLICHER ÜBERLAUF (${report.scan - report.docW} px)` : '')
    + (report.bad.length ? '  Ausreisser: ' + JSON.stringify(report.bad) : ''));

  await page.screenshot({ path: path.join(outDir, name + '.png'), fullPage: false });
  await ctx.close();
}

await browser.close();
console.log(problems === 0 ? 'ALLE GRÖSSEN SAUBER' : `${problems} Größe(n) mit Überlauf`);
process.exit(problems === 0 ? 0 : 1);
