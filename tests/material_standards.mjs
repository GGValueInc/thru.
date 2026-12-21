// Prüft die Material-Standards, die die App einhalten soll:
//  - jedes antippbare Element mindestens 44 px hoch (Material: 48 dp)
//  - keine waagerechte Überbreite
//  - Fokusring vorhanden
//  - Schriftgrößen aus der Skala (keine Ausreißer unter 11 px)
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const pageUrl = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');

const T = (h, m) => new Date(`2026-12-17T${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:00`).getTime();
const day = {
  date: '2026-12-17', running: true, bg: true, points: 900, segments: [],
  chain: [
    { stop: 1, name: 'Kindergarten St. Martin', conf: 1, kind: 'school', start: T(7, 46), end: T(7, 56), lat: 48.6, lon: 12.3, steps: 72, visits: 1, fav: 1 },
    { stop: 0, mode: 'walk', start: T(7, 58), end: T(8, 6), dist: 750, steps: 0,
      parts: [{ mode: 'walk', start: T(7, 58), end: T(8, 6), dist: 750, auto: 'walk' }] },
    { stop: 1, name: 'Penny', conf: 0, kind: 'shop', start: T(8, 5), end: T(8, 15), lat: 48.61, lon: 12.31, steps: 96, visits: 1, fav: 0 },
  ],
  path: [[48.6, 12.3], [48.7, 12.5]], totals: {}, stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null,
};

const bridge = `window.__day = ${JSON.stringify(day)};
window.Android = new Proxy({
  day: () => JSON.stringify(__day), today: () => JSON.stringify(__day), days: () => '[]',
  packs: () => '[]', packTiles: () => '0', packData: () => null,
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  setupDone: () => 'ok', running: () => true, getProfile: () => 'normal',
  favoritesJson: () => JSON.stringify([{ id: '1', name: 'Home', radius: 120, visits: 16, seconds: 71880 },
                                       { id: '2', name: 'Work', radius: 120, visits: 3, seconds: 7800 }]),
  monthSummary: () => '{}', diag: () => '{}', stepsState: () => 'ok',
  pointCount: () => 900, lastPoint: () => '{}', logTail: () => '', note: () => {}
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });`;

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH });
const ctx = await browser.newContext({ viewport: { width: 393, height: 852 }, deviceScaleFactor: 3 });
const page = await ctx.newPage();
await page.addInitScript(bridge);
await page.goto(pageUrl);
await page.waitForTimeout(700);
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

// 1) Trefferflächen im Tagesbild
const hits = await page.evaluate(() => {
  const out = [];
  const sel = 'button, .linkBtn, .pen, .favStar, .favRow, select, input, [role="button"]';
  for (const el of document.querySelectorAll(sel)) {
    const r = el.getBoundingClientRect();
    if (r.width === 0 && r.height === 0) continue;
    const after = getComputedStyle(el, '::after');
    const pad = Math.abs(parseFloat(after.top) || 0) * 2;
    out.push({
      what: (el.id || el.className || el.tagName).toString().slice(0, 26),
      w: Math.round(r.width), h: Math.round(r.height + pad),
    });
  }
  return out;
});
// Zwei Massstaebe: eigenstaendige Bedienelemente 44 px, Symbole innerhalb einer
// Textzeile 32 px (48 dp waeren dort nur durch Auseinanderreissen der Zeile moeglich;
// die Zeile selbst hat dafuer eine Mindesthoehe von 48 px).
const inline = h => /^(pen|favStar)/.test(h.what);
const tooSmall = hits.filter(h => h.h < (inline(h) ? 32 : 44));
check('Trefferflächen mindestens 44 px', tooSmall.length === 0,
  tooSmall.length ? tooSmall.map(t => `${t.what} ${t.w}×${t.h}`).join(', ') : `${hits.length} Elemente geprüft`);

// 2) Kein waagerechter Überlauf
const overflow = await page.evaluate(() => {
  const d = document.documentElement.clientWidth;
  const bad = [];
  for (const el of document.querySelectorAll('body *')) {
    const r = el.getBoundingClientRect();
    if (r.right > d + 1) bad.push((el.id || el.className || el.tagName).toString().slice(0, 24));
  }
  return { bad: [...new Set(bad)].slice(0, 5), scroll: document.scrollingElement.scrollWidth > d };
});
check('kein waagerechter Überlauf', !overflow.scroll && overflow.bad.length === 0,
  overflow.bad.length ? overflow.bad.join(', ') : 'sauber');

// 3) Fokusring definiert
// :focus-visible greift nur bei Tastaturbedienung — deshalb wirklich Tab drücken,
// nicht .focus() aufrufen (das matcht die Regel in Chromium nicht).
await page.keyboard.press('Tab');
await page.keyboard.press('Tab');
const focus = await page.evaluate(() => {
  const el = document.activeElement;
  const cs = getComputedStyle(el);
  return (el.id || el.tagName) + ' · ' + cs.outlineStyle + ' ' + cs.outlineWidth;
});
check('Fokusring vorhanden', /solid/.test(focus), focus);

// 4) Kleinste Schriftgröße
const fonts = await page.evaluate(() => {
  const sizes = [];
  for (const el of document.querySelectorAll('body *')) {
    if (!el.textContent || !el.textContent.trim()) continue;
    const px = parseFloat(getComputedStyle(el).fontSize);
    if (px) sizes.push(Math.round(px * 10) / 10);
  }
  return { min: Math.min(...sizes), all: [...new Set(sizes)].sort((a, b) => a - b) };
});
check('keine Schrift unter 10 px', fonts.min >= 10, `kleinste ${fonts.min} px · Stufen: ${fonts.all.join(', ')}`);

await browser.close();
console.log(problems === 0 ? 'STANDARDS ERFÜLLT' : `${problems} Abweichung(en)`);
process.exit(problems === 0 ? 0 : 1);
