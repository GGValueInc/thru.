// Kalender-Sonde: prueft den Kalender-Umbau vom 24.12. im Chromium-Stub
// (Home-Look-Steuerung, Liste abgebaut, Auswahl-Overlay, HEUTE-Sprung, Gruen statt Blau)
// und misst Ueberlaeufe wie layout_sizes.mjs — POSITION statt Gefuehl.
//   CHROME_PATH=... node tests/calendar_probe.mjs
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';
import fs from 'fs';

const here = path.dirname(fileURLToPath(import.meta.url));
const pageUrl = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');
const outDir = process.env.OUT || '/tmp/cal-shots';
fs.mkdirSync(outDir, { recursive: true });

const T = (h, m) => new Date(`2026-12-17T${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:00`).getTime();
const chain = [
  { stop: 1, name: 'Penny', conf: 0, kind: 'shop', start: T(8, 5), end: T(8, 15), lat: 48.61, lon: 11.31, steps: 96, visits: 1, fav: 0 },
  { stop: 0, mode: 'drive', start: T(8, 17), end: T(9, 26), dist: 72500, steps: 0,
    parts: [{ mode: 'drive', start: T(8, 17), end: T(9, 26), dist: 72500, auto: 'drive' }] },
];
const day = {
  date: '2026-12-17', running: true, bg: true, points: 3971, segments: [], chain,
  path: [[48.6, 11.3], [48.7, 11.5]],
  totals: { walk: 0, run: 0, cycle: 0, drive: 0, still: 0, unknown: 0 },
  stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null,
};

// December 2026 voll mit Daten; jeder andere Monat leer.
const days31 = Array.from({ length: 31 }, (_, i) => {
  const d = i + 1;
  const km = Math.round((d % 7) * 1.3 * 10) / 10;
  return { d, km, n: km > 0 ? 123 : 0 };
});
const bridgeMock = `
window.Android = new Proxy({
  day: () => JSON.stringify(__day),
  today: () => JSON.stringify(__day),
  days: () => JSON.stringify(['2026-12-17']),
  monthSummary: (ym) => ym === '2026-12' ? JSON.stringify({ ym, days: __m31, km: 50.1, active: 21 }) : JSON.stringify({ ym, days: [], km: 0, active: 0 }),
  packs: () => '[]', packTiles: () => '0',
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  setupDone: () => 'ok', running: () => true, getProfile: () => 'normal', setProfile: () => {},
  favoritesJson: () => '[]', diag: () => '{}', stepsState: () => 'ok',
  lastPoint: () => '{}', pointCount: () => 3971, logTail: () => '', note: () => {},
  linkLegs: () => 'ok', setLabel: () => 'ok', dayLabels: () => '{}', exportLabels: () => 'ok',
  exportRange: () => {}, backup: () => {}
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });
`;

const SIZES = [['a_360x640', 360, 640, 2], ['b_393x852', 393, 852, 3], ['c_412x915', 412, 915, 3]];
const chrome = process.env.CHROME_PATH;
const browser = await chromium.launch({ executablePath: chrome, args: ['--no-sandbox'] });
let problems = 0;
const fail = (msg) => { problems++; console.log('  ✗ ' + msg); };
const ok = (msg) => console.log('  ✓ ' + msg);

for (const [name, w, h, dpr] of SIZES) {
  const ctx = await browser.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: dpr });
  const page = await ctx.newPage();
  await page.addInitScript(`window.__day = ${JSON.stringify(day)};window.__m31 = ${JSON.stringify(days31)};${bridgeMock}`);
  await page.goto(pageUrl);
  await page.waitForTimeout(600);
  await page.evaluate(() => {
    for (let i = 1; i < 10000; i++) clearInterval(i);
    const o = document.getElementById('onb');
    if (o) { o.classList.remove('on'); o.hidden = true; o.style.display = 'none'; }
  });
  await page.waitForTimeout(300);

  console.log(`— ${name} (${w}x${h}) —`);

  // 1) Kalender oeffnen ueber den echten Kriegspfad (Kalender-Knopf der Tagleiste)
  await page.evaluate(() => { document.getElementById('btnCalNav').click(); });
  await page.waitForTimeout(400);

  const open = await page.evaluate(() => {
    const q = (s) => document.querySelectorAll(s);
    return {
      calOpen: document.getElementById('cal').hidden === false,
      calListGone: document.getElementById('calList') === null,
      navBtns: q('.calNav .calBtn').length,
      todayBtn: q('.calNav .calBtn[aria-label="Today"]').length,
      label: (document.getElementById('calMonthLabel') || {}).textContent || '',
      cells: q('.mgrid .mcell:not(.empty)').length,
      hint: [...q('#calMonth .hint2')].map(e => e.textContent.trim()).join(' | '),
      weekday: [...(document.querySelector('.mwd') || { children: [] }).children].map(e => e.textContent).join(''),
    };
  });
  if (open.calOpen && open.calListGone) ok('Kalender offen, Tagesliste entfernt');
  else fail('calList noch da oder Kalender zu: ' + JSON.stringify(open));
  if (open.navBtns === 3 && open.todayBtn === 1) ok('Monatsleiste: 3 runde Tasten, HEUTE dabei');
  else fail('Tastenleiste falsch: navBtns=' + open.navBtns + ' todayBtn=' + open.todayBtn);
  if (open.cells === 31) ok('Raster voll: 31 Tageszellen');
  else fail('Raster unvollstendig: ' + open.cells + ' Zellen');
  if (/December 2026/.test(open.label)) ok('Monatslabel im Home-Look: "' + open.label + '"');
  else fail('Label falsch: ' + open.label);
  if (open.weekday === 'MoTuWeThFrSaSu') ok('Wochentage english');
  else fail('Wochentage: ' + open.weekday);

  // 2) Tag waehlen: Auswahl gruen, kein inline-Hitze-Stil, Detail darunter
  await page.evaluate(() => { document.querySelectorAll('.mgrid .mcell:not(.empty)')[9].click(); });
  await page.waitForTimeout(300);
  if (process.env.CAL_MEASURE) {
    const m = await page.evaluate(() => ({
      bubs: [...document.querySelectorAll('#calDay .dBub .c')].map(c => ({ txt: c.textContent, w: Math.round(c.getBoundingClientRect().width) })),
      fills: [...document.querySelectorAll('#calDay .dBars .fill')].map(f => ({ style: f.style.width, px: Math.round(f.getBoundingClientRect().width) })),
      vals: [...document.querySelectorAll('#calDay .dBars .v')].map(v => v.textContent),
      monthSum: (document.body.innerText.match(/[0-9.,]+ km in [0-9]+ active day\(s\)/) || [''])[0],
    }));
    console.log('MEASURE ' + JSON.stringify(m));
  }
  if (process.env.CAL_SHOT) { const el = await page.$('#calDay'); if (el) await el.screenshot({ path: process.env.CAL_SHOT }); }
  const pick = await page.evaluate(() => {
    const sel = document.querySelector('.mgrid .msel');
    const detail = document.getElementById('calDay');
    return {
      selDay: sel ? sel.querySelector('b').textContent : null,
      selInline: sel ? (sel.getAttribute('style') || '') : 'no-sel',
      dayBtns: document.querySelectorAll('.calNav .calBtn').length,
      detail: (detail.textContent || '').trim().slice(0, 60),
      detailCards: detail.querySelectorAll('.dSec').length,
      rows: detail.querySelectorAll('.dBub').length + detail.querySelectorAll('.dBars .track').length,
      greens: [...document.querySelectorAll('.mgrid .mcell')].filter(e => (getComputedStyle(e).backgroundColor || '').includes('91, 228, 155')).length,
      blues: [...document.querySelectorAll('.mgrid .mcell')].filter(e => (getComputedStyle(e).backgroundColor || '').match(/2, 110, 255|255, 255, 255/)).length,
    };
  });
  if (pick.selDay === '10') ok('Auswahl: Tag ' + pick.selDay + ' markiert (.msel)');
  else fail('msel falsch: ' + pick.selDay);
  if (pick.selInline === '') ok('Auswahlzelletraegt keine Inline-Hitzefarbe');
  else fail('inline style ueberschreibt .msel: ' + pick.selInline);
  if (pick.detailCards === 3 && pick.rows >= 1) ok('Detail unter dem Kalender: Orte, Bewegung, Medien-Tabs (' + pick.rows + ' Balken/Kreise)');
  else fail('Detail fehlt/leer: ' + JSON.stringify(pick).slice(0, 120));
  if (pick.greens > 0 && pick.blues === 0) ok('Hitze in App-Gruen (' + pick.greens + ' Zellen), kein Blau/Weiss');
  else fail('Falsche Farben: gruen=' + pick.greens + ' blau=' + pick.blues);

  // 3) Monatswechsel: Auswahl und Detail ruecken zurueck
  await page.evaluate(() => { document.querySelector('.calNav .calBtn[aria-label="Previous month"]').click(); });
  await page.waitForTimeout(300);
  const shifted = await page.evaluate(() => ({
    label: document.getElementById('calMonthLabel').textContent,
    msel: document.querySelectorAll('.mgrid .msel').length,
    detail: document.getElementById('calDay').textContent.trim(),
    emptyHint: (document.getElementById('calDay').textContent || '').trim(),
    hint: [...document.querySelectorAll('#calMonth .hint2')].map(e => e.textContent.trim()).join(' | '),
  }));
  if (/November 2026/.test(shifted.label) && shifted.msel === 0) ok('Monatswechsel: Auswahl zurueckgesetzt');
  else fail('Wechsel falsch: ' + JSON.stringify(shifted).slice(0, 150));
  if (shifted.detail === '' && /No days recorded yet/.test(shifted.hint)) ok('Leerer Monat: Hinweis, keine Liste');
  else fail('Leerzustand falsch: ' + JSON.stringify(shifted).slice(0, 150));

  // 4) HEUTE-Sprung: zurueck auf Dezember, HEUTE ausgewaehlt, Detail da
  await page.evaluate(() => { document.querySelector('.calNav .calBtn[aria-label="Today"]').click(); });
  await page.waitForTimeout(300);
  const today = await page.evaluate(() => {
    const sel = document.querySelector('.mgrid .msel');
    return {
      label: document.getElementById('calMonthLabel').textContent,
      selDay: sel ? sel.querySelector('b').textContent : null,
      todayRing: document.querySelectorAll('.mgrid .mtoday').length,
      detail: (document.getElementById('calDay').textContent || '').trim().slice(0, 40),
    };
  });
  const dayNow = await page.evaluate(() => new Date().getDate());
  if (/December 2026/.test(today.label) && Number(today.selDay) === dayNow) ok('HEUTE-Sprung: Tag ' + dayNow + ' im aktuellen Monat gewaehlt');
  else fail('Sprung falsch: ' + JSON.stringify(today));
  if (today.detail) ok('Uebersicht nach Sprung sichtbar');
  else fail('Nach Sprung keine Uebersicht');

  // 5) Ueberlauf-Scan (Position statt Breite)
  const scan = await page.evaluate(() => {
    const docW = document.documentElement.clientWidth;
    const bad = [];
    for (const el of document.querySelectorAll('#cal, #cal *')) {
      const r = el.getBoundingClientRect();
      if (r.width > docW + 1 || r.right > docW + 1)
        bad.push({ what: (el.id || el.className || el.tagName).toString().slice(0, 40), w: Math.round(r.width), right: Math.round(r.right) });
    }
    const navW = document.querySelector('.calNav').getBoundingClientRect().width;
    return { docW, bad: bad.slice(0, 6), navW };
  });
  if (scan.bad.length === 0 && scan.navW <= scan.docW + 1) ok('Kein seitlicher Ueberlauf im Kalender');
  else fail('Ueberlauf: ' + JSON.stringify(scan));

  // 6) Each place once: total time, visits, longest first; the chain stays as it is
  const sums = await page.evaluate(() => {
    const H = 3600e3, t0 = new Date('2026-12-17T06:00:00').getTime();
    const s = (name, kind, from, h, lat, lon, visits) => ({ stop: 1, name, kind, conf: 0, start: t0 + from * H, end: t0 + (from + h) * H, lat, lon, steps: 0, visits: visits || 1 });
    __day.chain = [
      s('Home', 'own', 0, 2, 48.6000, 11.3000),
      s('Penny', 'shop', 2, 0.25, 48.6100, 11.3100),
      s('Unknown place', '', 3, 0.5, 48.6200, 11.3200),
      s('Home', 'own', 4, 1, 48.6010, 11.3000, 2),          // 111 m off, inside a large own area
      s('Unknown place', '', 6, 0.5, 48.6203, 11.3200),     // 33 m off: the same place
      s('Unknown place', '', 7, 0.75, 48.6300, 11.3300),    // another place
      s('Penny', 'shop', 8, 0.5, 48.7000, 11.4000),         // another branch
      s('Unknown place', '', 9, 0.1, 48.6101, 11.3100),     // 11 m from the first Penny
      s('Market', 'station', 10, 0.2, 48.6500, 11.3500),
      s('Market', 'station', 11, 0.1, 48.6530, 11.3500),    // 334 m off, another platform
      s('Market', 'station', 12, 0.05, 48.9000, 11.3500),   // a station of that name elsewhere
      s('Mill', 'station', 13, 0.15, 48.6102, 11.3100),     // 22 m from the first Penny
      s('Unknown place', '', 14, 0.1, 48.6504, 11.3500),    // 44 m from the first Market
    ];
    const before = JSON.stringify(__day.chain);
    window.__calPick('2026-12-17');
    return { same: JSON.stringify(__day.chain) === before,
      got: [...document.querySelectorAll('#calDay .dBub')].map(b => [...b.children].map(e => e.textContent).join('|')) };
  });
  // Home is listed twice: the raw stays in `visits` (1 + 2) are not what the day shows.
  const want = ['2×|Home|3 h 00 min', '2×|Unbekannt|1 h 00 min', '1×|Unbekannt|45 min', '1×|Penny|30 min', '3×|Penny|30 min', '3×|Market|24 min', '1×|Market|3 min'];
  if (sums.same && JSON.stringify(sums.got) === JSON.stringify(want)) ok('Orte je Tag einmal, mit Gesamtdauer und Besuchen');
  else fail('Orte falsch summiert: ' + JSON.stringify(sums));

  await page.screenshot({ path: path.join(outDir, name + '.png'), fullPage: false });
  await ctx.close();
}

await browser.close();
console.log(problems === 0 ? 'KALENDER-SONDE: ALLE PRUEFUNGEN GRUEN' : `KALENDER-SONDE: ${problems} Pruefungen rot`);
process.exit(problems === 0 ? 0 : 1);
