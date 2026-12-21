// Prüft die beiden Designpunkte: Pfeil im Auswahlfeld mittig, gleiche Abstände
// und gleiche Überschriften in den Einstellungen.
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const pageUrl = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');

const T = (h, m) => new Date(`2026-12-17T${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:00`).getTime();
const day = {
  date: '2026-12-17', running: true, bg: true, points: 900, segments: [],
  chain: [
    { stop: 1, name: 'Kindergarten', conf: 1, kind: 'school', start: T(7, 46), end: T(7, 56), lat: 48.6, lon: 12.3, steps: 72, visits: 1, fav: 1 },
    { stop: 0, mode: 'unknown', start: T(7, 58), end: T(8, 6), dist: 750, steps: 0,
      parts: [{ mode: 'unknown', start: T(7, 58), end: T(8, 6), dist: 750, auto: 'unknown' }] },
  ],
  path: [[48.6, 12.3]], totals: {}, stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null,
};
const bridge = `window.__day = ${JSON.stringify(day)};
window.Android = new Proxy({
  day: () => JSON.stringify(__day), today: () => JSON.stringify(__day), days: () => '[]',
  packs: () => JSON.stringify([{ id: 'vilsbiburg', name: 'Vilsbiburg', level: 'city', size: 129578, builtin: true }]),
  packTiles: () => '0', packData: () => null,
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  setupDone: () => 'ok', running: () => true, getProfile: () => 'normal',
  favoritesJson: () => JSON.stringify([{ id: '1', name: 'Home', radius: 120, visits: 16, seconds: 71880 }]),
  monthSummary: () => '{}', diag: () => '{}', stepsState: () => 'ok',
  pointCount: () => 900, lastPoint: () => '{}', logTail: () => '', note: () => {}
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH });
const ctx = await browser.newContext({ viewport: { width: 393, height: 852 }, deviceScaleFactor: 3 });
const page = await ctx.newPage();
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

// 1) Pfeil im Auswahlfeld: die beiden Gradienten müssen auf der Mittelachse sitzen.
const arrow = await page.evaluate(() => {
  const el = document.querySelector('.modesel');
  if (!el) return null;
  const cs = getComputedStyle(el);
  const h = el.getBoundingClientRect().height;
  return { pos: cs.backgroundPosition, size: cs.backgroundSize, h: Math.round(h) };
});
if (!arrow) {
  check('Pfeil vorhanden', false, 'kein Auswahlfeld gefunden');
} else {
  const centered = /center|50%/.test(arrow.pos);
  check('Pfeil vertikal mittig', centered, `Position: ${arrow.pos} · Höhe ${arrow.h} px`);
}

// 2) Einstellungen: gleiche Überschriften, gleiche Abstände
await page.evaluate(() => {
  const s = document.getElementById('settings');
  s.hidden = false; s.style.display = 'block';
});
await page.waitForTimeout(300);

const cards = await page.evaluate(() => {
  const out = [];
  for (const c of document.querySelectorAll('#settings .card')) {
    const h3 = c.querySelector('h3, h2');
    const cs = getComputedStyle(c);
    out.push({
      id: c.id || '(ohne)',
      heading: h3 ? h3.textContent.trim() : '(keine)',
      headingClass: h3 ? h3.className : '',
      marginBottom: Math.round(parseFloat(cs.marginBottom)),
      padding: Math.round(parseFloat(cs.paddingTop)),
    });
  }
  return out;
});

const withSecH = cards.filter(c => c.headingClass.includes('secH')).length;
check('alle Überschriften im Stil von „Maps & Places"', withSecH === cards.length,
  cards.map(c => `${c.heading}:${c.headingClass || 'ohne'}`).join(', '));

const inner = cards.slice(0, -1).map(c => c.marginBottom);
const margins = [...new Set(inner)];
check('gleicher Abstand zwischen den Karten', margins.length === 1, `margin-bottom: ${margins.join(' / ')} px`
      + (cards.length ? ` (letzte Karte ${cards[cards.length - 1].marginBottom} px zum Seitenende)` : ''));

const pads = [...new Set(cards.map(c => c.padding))];
check('gleiche Innenabstände', pads.length === 1, `padding-top: ${pads.join(' / ')} px`);

await page.screenshot({ path: (process.env.OUT || '/tmp') + '/settings_fixed.png', fullPage: false });
await browser.close();
console.log(problems === 0 ? 'DESIGNPUNKTE ERFÜLLT' : `${problems} Abweichung(en)`);
process.exit(problems === 0 ? 0 : 1);
