// Vermisst alle Steuerelemente der App: Breite, Höhe, Eckenradius, und ob sie rund sind.
// Ein Element gilt als rund, wenn der Radius die halbe Kürzerseite erreicht (Toleranz 1 px).
// Grund: Flo meldet ovale Elemente, wo runde erwartet werden — das lässt sich messen statt schätzen.
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const pageUrl = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');

const T = (h, m) => new Date(`2026-12-17T${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:00`).getTime();
const day = {
  date: '2026-12-17', running: true, bg: true, points: 700, segments: [],
  chain: [
    { stop: 1, name: 'Büro', conf: 1, kind: 'office', start: T(9, 0), end: T(9, 30), lat: 48.6, lon: 12.3, steps: 40, visits: 1, fav: 1 },
    { stop: 0, mode: 'walk', conf: 0.82, start: T(9, 32), end: T(9, 40), dist: 700, steps: 900,
      parts: [{ mode: 'walk', start: T(9, 32), end: T(9, 40), dist: 700, auto: 'walk', conf: 0.82 }] },
  ],
  path: [[48.6, 12.3]], totals: {}, stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null,
};

const bridge = `window.__day = ${JSON.stringify(day)};
window.Android = new Proxy({
  day: () => JSON.stringify(__day), today: () => JSON.stringify(__day), days: () => '[]',
  packs: () => '[]', packTiles: () => '0', packData: () => null,
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  setupDone: () => 'ok', running: () => true, getProfile: () => 'normal',
  favoritesJson: () => JSON.stringify([{id:1,name:'Bäckerei Huber',lat:48.6,lon:12.3,radius:120,visits:3,dur:25}]),
  monthSummary: () => JSON.stringify({}), diag: () => JSON.stringify({}), stepsState: () => 'ok',
  pointCount: () => 700, lastPoint: () => '{}', logTail: () => '', note: () => {},
  calMonth: () => JSON.stringify({})
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH });
const page = await browser.newPage({ viewport: { width: 393, height: 852 } });
await page.addInitScript(bridge);
await page.goto(pageUrl);
await page.waitForTimeout(700);
await page.evaluate(() => {
  const o = document.getElementById('onb');
  if (o) { o.hidden = true; o.style.display = 'none'; o.classList.remove('on'); }
});
await page.waitForTimeout(300);

const measureAll = `(() => {
  const out = [];
  const seen = new Set();
  // Nur Steuerelemente, die rund sein SOLLEN: Symbolknoepfe mit quadratischer Absicht.
  // Breite Buttons (Start, Export, Kalender) sind rechteckig richtig und werden nicht geprueft.
  const ROUND = '#btnSettings, .navBtn, #btnPrev, #btnNext, #btnCalNav, #btnCloseCal, #btnCloseMenu, ' +
                '.fDel, .circ, .dot, .mapZoom button, #btnZoomIn, #btnZoomOut, #btnLocate';
  document.querySelectorAll(ROUND).forEach(el => {
    const r = el.getBoundingClientRect();
    if (r.width < 5 || r.height < 5) return;
    const cs = getComputedStyle(el);
    if (cs.display === 'none' || cs.visibility === 'hidden') return;
    const key = (el.id || el.className || el.tagName) + '@' + Math.round(r.width) + 'x' + Math.round(r.height);
    if (seen.has(key)) return;
    seen.add(key);
    let radius = cs.borderRadius;
    let rpx = 0;
    if (radius.includes('%')) {
      rpx = (parseFloat(radius) / 100) * Math.min(r.width, r.height);
    } else {
      rpx = parseFloat(radius) || 0;
    }
    const short = Math.min(r.width, r.height);
    const round = Math.abs(rpx - short / 2) <= 1.2;
    out.push({
      el: el.id ? '#' + el.id : ('.' + String(el.className).split(' ').filter(Boolean).join('.')),
      w: Math.round(r.width), h: Math.round(r.height),
      radius: radius, rpx: Math.round(rpx), round
    });
  });
  return out;
})()`;

const check = (label, rows) => {
  console.log(`\n=== ${label} ===`);
  let bad = 0;
  for (const r of rows) {
    const quadrat = r.w === r.h;
    const note = r.round ? 'rund' : (r.radius === '0px' ? 'eckig' : 'teilrund');
    // Ovale Form = nicht quadratisch und nicht rund
    const oval = !r.round && !quadrat && rpx(r) > 0;
    if (oval) bad++;
    console.log(`${oval ? 'OVAL  ' : '      '}${r.el.padEnd(22)} ${r.w}x${r.h}  radius=${r.radius}  ${note}`);
  }
  return bad;
};
function rpx(r) { return r.rpx; }

const startRows = await page.evaluate(measureAll);
const badStart = check('Startbildschirm', startRows);

// Kalender öffnen
await page.evaluate(() => { const c = document.getElementById('cal'); if (c) c.hidden = false; });
await page.waitForTimeout(400);
const calRows = await page.evaluate(measureAll);
const badCal = check('Kalender', calRows);

// Einstellungen öffnen
await page.evaluate(() => {
  const c = document.getElementById('cal'); if (c) c.hidden = true;
  const s = document.getElementById('settings'); if (s) { s.hidden = false; s.style.display = 'block'; }
});
await page.waitForTimeout(400);
const setRows = await page.evaluate(measureAll);
const badSet = check('Einstellungen', setRows);

await browser.close();
console.log(`\nOvale Elemente gesamt: ${badStart + badCal + badSet}`);
