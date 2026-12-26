// UI smoke test for thru. — runs in Chromium against the real app.html
// with a rebuilt Android bridge. That is exactly what is active in the WebView,
// only without a device: the same HTML state, the same bridge, real clicks.
//
//   node tests/ui_test.mjs
//
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const page_url = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');

const T = (h, m) => new Date(`2026-12-17T${String(h).padStart(2,'0')}:${String(m).padStart(2,'0')}:00`).getTime();

// Kette wie im Screenshot vom 17.12.: sechs Fahrstücke zwischen Penny und Work,
// drei Work-Einträge, ein unbekannter Ort.
const chain = [
  { stop: 1, name: 'Penny',  conf: 1, kind: 'shop',      start: T(8,5),  end: T(8,15), lat: 48.60, lon: 12.30, steps: 121, visits: 1, fav: 0 },
  { stop: 0, mode: 'drive', start: T(8,17), end: T(8,19), dist: 1300, steps: 0, parts: [{ mode: 'drive', start: T(8,17), end: T(8,19), dist: 1300, auto: 'drive' }] },
  { stop: 0, mode: 'drive', start: T(8,27), end: T(8,45), dist: 21200, steps: 0, parts: [{ mode: 'drive', start: T(8,27), end: T(8,45), dist: 21200, auto: 'drive' }] },
  { stop: 0, mode: 'drive', start: T(8,53), end: T(8,56), dist: 820, steps: 0, parts: [{ mode: 'drive', start: T(8,53), end: T(8,56), dist: 820, auto: 'drive' }] },
  { stop: 0, mode: 'drive', start: T(9,4),  end: T(9,18), dist: 16700, steps: 0, parts: [{ mode: 'drive', start: T(9,4), end: T(9,18), dist: 16700, auto: 'drive' }] },
  { stop: 1, name: 'Work', conf: 0, kind: '', start: T(9,24), end: T(11,55), lat: 48.70, lon: 12.50, steps: 1039, visits: 2, fav: 1 },
  { stop: 1, name: 'Work', conf: 0, kind: '', start: T(12,0), end: T(12,3), lat: 48.7001, lon: 12.5001, steps: 222, visits: 1, fav: 1 },
  { stop: 0, mode: 'drive', start: T(12,20), end: T(12,54), dist: 48300, steps: 0, parts: [{ mode: 'drive', start: T(12,20), end: T(12,54), dist: 48300, auto: 'drive' }] },
  { stop: 1, name: 'Unknown place', conf: 0, kind: '', start: T(12,49), end: T(12,58), lat: 48.90, lon: 12.20, steps: 27, visits: 1, fav: 0 },
];

const calls = [];
const day = {
  date: '2026-12-17', running: true, bg: true, points: 3971,
  segments: [], chain, path: [[48.6, 12.3], [48.7, 12.5]],
  totals: { walk: 0, run: 0, cycle: 0, drive: 0, still: 0, unknown: 0 },
  stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null,
};

const bridgeMock = `
window.__calls = [];
window.Android = new Proxy({
  day: (d) => { __calls.push(['day', d]); return JSON.stringify(__day); },
  today: () => { __calls.push(['today']); return JSON.stringify(__day); },
  days: () => { __calls.push(['days']); return JSON.stringify(['2026-12-17', '2026-12-16']); },
  packs: () => { __calls.push(['packs']); return '[]'; },
  packTiles: (id) => { __calls.push(['packTiles', id]); return '0'; },
  packData: (id) => { __calls.push(['packData', id]); return null; },
  monthSummary: (ym) => { __calls.push(['monthSummary', ym]); return JSON.stringify({ ym, days: [], km: 0, active: 0 }); },
  favoritesJson: () => { __calls.push(['favoritesJson']); return JSON.stringify([]); },
  diag: () => JSON.stringify({ recording: true, fine: true, coarse: true, fixAge: 30 }),
  stepsState: () => 'ok',
  running: () => true,
  getProfile: () => { __calls.push(['getProfile']); return 'normal'; },
  setProfile: (p) => { __calls.push(['setProfile', p]); },
  linkLegs: (a, b) => { __calls.push(['linkLegs', a, b]); return 'ok'; },
  unlinkLegs: (a, b) => { __calls.push(['unlinkLegs', a, b]); },
  setPlaceName: (lat, lon, name) => { __calls.push(['setPlaceName', lat, lon, name]); return 'ok'; },
  addFavorite: (n, lat, lon, r) => { __calls.push(['addFavorite', n, lat, lon, r]); return '1'; },
  delFavorite: (id) => { __calls.push(['delFavorite', id]); },
  exportRange: (f, d, n) => { __calls.push(['exportRange', f, d, n]); },
  exportDay: (f, d) => { __calls.push(['exportDay', f, d]); },
  backup: () => { __calls.push(['backup']); },
  lastPoint: () => JSON.stringify({ lat: '48.6', lon: '12.3' }),
  pointCount: () => 3971, logTail: () => '', note: () => {},
}, { get: (t, k) => (k in t ? t[k] : (() => '')) });
`;

const results = [];
const check = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
};

// Chromium: CHROME_PATH wins; otherwise ask playwright-core for its own browser.
const exe = process.env.CHROME_PATH
  || (() => { try { return chromium.executablePath(); } catch { return undefined; } })();
if (!exe) throw new Error('Set CHROME_PATH to a Chromium binary (see tests/README.md).');
const browser = await chromium.launch({ executablePath: exe });
const page = await browser.newPage({ viewport: { width: 420, height: 900 } });
page.on('pageerror', e => check('kein JS-Fehler', false, e.message));
await page.addInitScript(`window.__day = ${JSON.stringify(day)};${bridgeMock}`);
await page.goto(page_url);
await page.waitForTimeout(400);
// Die Oberfläche baut sich alle vier Sekunden neu auf; ein Klick, der länger braucht,
// trifft sonst ein Element, das inzwischen ersetzt wurde. Für den Test die Taktgeber
// anhalten — das ist derselbe Grund, aus dem auf dem Gerät ein Tippen „ins Leere"
// gehen kann, wenn gerade neu gezeichnet wird.
await page.evaluate(() => { for (let i = 1; i < 10000; i++) clearInterval(i); });
// Erststart-Karte schließen: auf dem Gerät ist sie längst weg, im Test liegt sie
// sonst über allem und fängt jeden Klick ab.
await page.evaluate(() => {
  const o = document.getElementById('onb');
  if (o) { o.classList.remove('on'); o.hidden = true; o.style.display = 'none'; }
});

// 1) Kette wird gezeichnet
const nodes = await page.locator('#chain .node').count();
check('Kette gezeichnet', nodes >= 3, nodes + ' Orte');

// 2) Jede Zeile hat die Aktionsleiste, Lesezeichen gibt es nicht mehr
const bars = await page.locator('#chain .rowActs').count();
const rows = await page.locator('#chain .node, #chain .link').count();
const stars = await page.locator('.favStar').count();
check('Aktionsleiste je Zeile, keine Sterne', bars === rows && stars === 0, `${bars}/${rows} Leisten, ${stars} Sterne`);

// 3) Profil: aktiver Knopf ist markiert (Einstellungen direkt öffnen — der Knopf
//    im Kopf hat nach dem Kopfzeilen-Umbau einen anderen Namen)
await page.evaluate(() => { document.getElementById('settings').hidden = false; });
await page.waitForTimeout(100);
const activeProfile = await page.locator('#profileBtns button.active').getAttribute('data-profile').catch(() => null);
check('aktives Profil markiert', activeProfile === 'normal', String(activeProfile));

// 4) Profilwechsel ruft die Brücke
await page.locator('#profileBtns button[data-profile="sparsam"]').click();
await page.waitForTimeout(150);
let c = await page.evaluate(() => window.__calls);
check('Profilwechsel an die App', c.some(x => x[0] === 'setProfile' && x[1] === 'sparsam'));

// 5) Export: Format + Spanne
await page.locator('#btnExportGeo').click();
await page.waitForTimeout(80);
await page.locator('#btnRangeWeek').click();
await page.waitForTimeout(120);
c = await page.evaluate(() => window.__calls);
check('Export mit Format und Spanne', c.some(x => x[0] === 'exportRange' && x[1] === 'geojson' && x[3] === 7),
  JSON.stringify(c.filter(x => x[0] === 'exportRange')));

// 6) Verknüpfen zweier Fahrten: erster Klick merkt, zweiter verknüpft
await page.evaluate(() => { document.getElementById('settings').hidden = true; });
await page.waitForTimeout(100);
const legLinks = page.locator('#chain .link .linkBtn');   // nur Fahrten, nicht Orte
const firstLegIdx = 0;
await legLinks.nth(firstLegIdx).click();
await page.waitForTimeout(120);
const linking = await page.evaluate(() => document.body.classList.contains('linking'));
const hint = await page.locator('#linkHint').textContent();
check('Verknüpfungsmodus sichtbar', linking && hint.includes('tap'), hint.slice(0, 60));
await legLinks.nth(1).click();
await page.waitForTimeout(300);
await page.waitForTimeout(150);
c = await page.evaluate(() => window.__calls);
const linked = c.filter(x => x[0] === 'linkLegs');
check('Fahrten verknüpft mit Leg-Startzeiten', linked.length === 1 && linked[0][1] === String(T(8,17)) && linked[0][2] === String(T(8,27)),
  JSON.stringify(linked));

// 7) Ortsverknüpfung: Unknown place auf Penny ziehen
await page.evaluate(() => { window.__calls.length = 0; });
const stopLinks = page.locator('#chain .node .linkBtn');
const stopCount = await stopLinks.count();
await stopLinks.nth(0).click();                    // Penny (erster Ort)
await page.waitForTimeout(120);
await stopLinks.nth(stopCount - 1).click();        // letzter Ort: Unknown place
await page.waitForTimeout(300);
await page.waitForTimeout(150);
c = await page.evaluate(() => window.__calls);
const named = c.filter(x => x[0] === 'setPlaceName');
check('Ortsverknüpfung setzt den Namen', named.length === 1 && named[0][3] === 'Penny', JSON.stringify(named));

// 8) Stift am Ort öffnet den Namenseditor
await page.locator('#chain .node .editBtn').first().click();
await page.waitForTimeout(120);
check('Stift öffnet Namenseditor', await page.locator('#chain .node .editrow').first().isVisible());

await browser.close();

const failed = results.filter(r => !r.ok);
console.log(`\n${results.length - failed.length}/${results.length} Prüfungen bestanden`);
if (failed.length) {
  console.log('Fehlgeschlagen: ' + failed.map(f => f.name).join(', '));
  process.exit(1);
}
