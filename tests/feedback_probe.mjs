// Feedback-Sonde (24.12.): das Feedback-Blatt muss ueber dem Einstellungsblatt
// liegen und dieses beim Oeffnen schliessen — bis 0.28.5 sank das geoeffnete
// Blatt unter die Einstellungen (gleiche z-Ebene, frueherer DOM-Knoten) und der
// Dialog wirkte tot. Ausserdem: Kategorie-Dropdown (Bug/Feature/Other), der
// Wert landet als ZWEITES Argument an der Bruecke, leerer Text wehrt sich,
// Send zeigt das Ergebnis und schliesst, Cancel haelt den Entwurf.
//   CHROME_PATH=... node tests/feedback_probe.mjs
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';
import fs from 'fs';

const here = path.dirname(fileURLToPath(import.meta.url));
const pageUrl = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');
const outDir = process.env.OUT || '/tmp/fb-shots';
fs.mkdirSync(outDir, { recursive: true });

const T = (h, m) => new Date(`2026-12-17T${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:00`).getTime();
const chain = [
  { stop: 1, name: 'Penny', conf: 0, kind: 'shop', start: T(8, 5), end: T(8, 15), lat: 48.61, lon: 12.31, steps: 96, visits: 1, fav: 0 },
];
const day = {
  date: '2026-12-17', running: true, bg: true, points: 3971, segments: [], chain,
  path: [[48.6, 12.3], [48.7, 12.5]],
  totals: { walk: 0, run: 0, cycle: 0, drive: 0, still: 0, unknown: 0 },
  stepsState: 'ok', stepsUnassigned: 0, corrected: 0, error: null,
};

// Spionage-Bruecke: jeder sendFeedback-Aufruf landet in __fbCalls als [text, cat].
const bridgeMock = `
window.__fbCalls = [];
window.Android = new Proxy({
  day: () => JSON.stringify(__day),
  today: () => JSON.stringify(__day),
  monthSummary: (ym) => JSON.stringify({ ym, days: [], km: 0, active: 0 }),
  sendFeedback: (t, c) => { __fbCalls.push([String(t), String(c)]); return 'sent'; },
  packs: () => '[]', packTiles: () => '0', packData: () => '{}',
  setupState: () => JSON.stringify({ done: true, notif: true, loc: true, bg: true, act: true }),
  setupDone: () => 'ok', running: () => true, getProfile: () => 'normal', setProfile: () => {},
  favoritesJson: () => '[]', diag: () => '{}', stepsState: () => 'ok',
  lastPoint: () => '{}', pointCount: () => 3971, logTail: () => '', note: () => {},
  linkLegs: () => 'ok', setLabel: () => 'ok', dayLabels: () => '{}', exportLabels: () => 'ok',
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
  await page.addInitScript(`window.__day = ${JSON.stringify(day)};${bridgeMock}`);
  await page.goto(pageUrl);
  await page.waitForTimeout(600);
  await page.evaluate(() => {
    for (let i = 1; i < 10000; i++) clearInterval(i);
    const o = document.getElementById('onb');
    if (o) { o.classList.remove('on'); o.hidden = true; o.style.display = 'none'; }
  });
  await page.waitForTimeout(300);

  console.log(`— ${name} (${w}x${h}) —`);

  // 1) Uechter Kriegspfad: Zahnrad oeffnet die Einstellungen, Feedback-Knopf
  //    oeffnet das Blatt UND schliesst die Einstellungen (0.28.5-Regression).
  await page.evaluate(() => document.getElementById('btnSettings').click());
  await page.waitForTimeout(150);
  const st1 = await page.evaluate(() => ({
    settings: document.getElementById('settings').hidden === false,
    sheet: document.getElementById('fbSheet').hidden === true,
  }));
  st1.settings ? ok('settings opens') : fail('settings did not open');

  await page.evaluate(() => document.getElementById('btnFeedback').click());
  await page.waitForTimeout(150);
  const st2 = await page.evaluate(() => {
    const sheet = document.getElementById('fbSheet');
    const mid = document.elementFromPoint(Math.floor(innerWidth / 2), Math.floor(innerHeight / 2));
    return {
      sheetOpen: sheet.hidden === false,
      // Positionsprobe statt Gefuehl: der Punkt mitten im Blatt MUSS zum Blatt gehoeren.
      onTop: !!(mid && mid.closest && mid.closest('#fbSheet')),
      settingsClosed: document.getElementById('settings').hidden === true,
    };
  });
  st2.sheetOpen ? ok('fbSheet opens') : fail('fbSheet did not open');
  st2.onTop ? ok('fbSheet paints on top (elementFromPoint in sheet)') : fail('fbSheet is covered by another layer');
  st2.settingsClosed ? ok('settings closes when feedback opens') : fail('settings stays open and buries the dialog');

  // 2) Dropdown: drei Optionen, Werte und Standard.
  const st3 = await page.evaluate(() => {
    const s = document.getElementById('fbCat');
    const labels = [...s.options].map(o => o.textContent.trim());
    const values = [...s.options].map(o => o.value);
    const ta = document.getElementById('fbText');
    const cs = getComputedStyle(ta);
    const send = document.getElementById('btnFbSend');
    const csS = getComputedStyle(send);
    return {
      labels, values, value: s.value,
      dark: cs.backgroundColor === 'rgb(21, 27, 35)',
      radius: cs.borderRadius,
      sendAccent: csS.backgroundColor === 'rgb(91, 228, 155)',
    };
  });
  (st3.labels.join(',') === 'Bug,Feature,Other') ? ok('dropdown labels Bug/Feature/Other') : fail('wrong labels: ' + st3.labels);
  (st3.values.join(',') === 'bug,feature,other') ? ok('dropdown values bug/feature/other') : fail('wrong values: ' + st3.values);
  st3.value === 'bug' ? ok('defaults to Bug') : fail('default is ' + st3.value);
  st3.dark ? ok('note field uses the dark input look') : fail('note field bg is ' + st3.value);
  st3.sendAccent ? ok('Send is the accent button') : fail('Send is not accent-colored');

  // 3) Leer abschicken wird abgewiesen, die Bruecke darf nicht angerufen werden.
  await page.evaluate(() => document.getElementById('btnFbSend').click());
  await page.waitForTimeout(120);
  const st4 = await page.evaluate(() => ({
    hint: document.getElementById('fbState').textContent,
    calls: window.__fbCalls.length,
  }));
  st4.hint === 'Write a line first.' ? ok('empty note keeps a hint') : fail('empty hint: ' + st4.hint);
  st4.calls === 0 ? ok('empty note does not call the bridge') : fail('bridge called with empty note');

  // 4) Senden mit Kategorie: zweites Argument, Ergebniszeile, Blatt schliesst.
  await page.selectOption('#fbCat', 'feature');
  await page.fill('#fbText', 'The dropdown must reach the bridge.');
  await page.evaluate(() => document.getElementById('btnFbSend').click());
  await page.waitForTimeout(200);
  const st5 = await page.evaluate(() => ({
    calls: window.__fbCalls.length,
    last: window.__fbCalls[window.__fbCalls.length - 1] || null,
    state: document.getElementById('fbState').textContent,
  }));
  st5.calls === 1 ? ok('bridge called once') : fail('call count ' + st5.calls);
  (st5.last && st5.last[1] === 'feature' && st5.last[0].length > 0)
    ? ok('category travels as 2nd argument (feature)') : fail('wrong args: ' + JSON.stringify(st5.last));
  st5.state.includes('Sent to the team') ? ok('result line shown') : fail('state: ' + st5.state);
  await page.waitForTimeout(1500);
  const closed = await page.evaluate(() => document.getElementById('fbSheet').hidden === true);
  closed ? ok('sheet closes after send') : fail('sheet stays open after send');

  // 5) Cancel haelt den Entwurf; erneutes Oeffnen zeigt ihn und die Kategorie bleibt.
  await page.evaluate(() => document.getElementById('btnSettings').click());
  await page.evaluate(() => document.getElementById('btnFeedback').click());
  await page.waitForTimeout(150);
  const st6 = await page.evaluate(() => document.getElementById('fbState').textContent === '');
  st6 ? ok('state line is clean on reopen') : fail('stale state line on reopen');
  await page.fill('#fbText', 'A draft that must survive Cancel.');
  await page.evaluate(() => document.getElementById('btnFbCancel').click());
  await page.waitForTimeout(150);
  const st7 = await page.evaluate(() => ({
    hidden: document.getElementById('fbSheet').hidden === true,
    calls: window.__fbCalls.length,
  }));
  st7.hidden ? ok('Cancel closes the sheet') : fail('Cancel does not close');
  st7.calls === 1 ? ok('Cancel does not send') : fail('Cancel sent something');
  await page.evaluate(() => document.getElementById('btnSettings').click());
  await page.evaluate(() => document.getElementById('btnFeedback').click());
  await page.waitForTimeout(150);
  const draft = await page.evaluate(() => ({
    text: document.getElementById('fbText').value,
    cat: document.getElementById('fbCat').value,
  }));
  draft.text === 'A draft that must survive Cancel.' ? ok('draft survives Cancel') : fail('draft lost');
  draft.cat === 'feature' ? ok('chosen category survives the round trip') : fail('category reset');

  // 6) Positionsprobe innerhalb des Blatts: nichts ragt seitlich heraus.
  const overflow = await page.evaluate(() => {
    const sheet = document.getElementById('fbSheet');
    let bad = [];
    sheet.querySelectorAll('*').forEach(el => {
      const r = el.getBoundingClientRect();
      if (r.width > 0 && (r.right > innerWidth + 0.5 || r.left < -0.5)) {
        bad.push(el.tagName + '.' + String(el.className).slice(0, 30));
      }
    });
    return bad;
  });
  overflow.length === 0 ? ok('no horizontal overflow inside the sheet') : fail('overflowing: ' + overflow.slice(0, 4).join(', '));

  await page.screenshot({ path: path.join(outDir, `fb_open_${name}.png`) });
  await ctx.close();
}

await browser.close();
console.log(problems === 0 ? 'feedback_probe: ALL GREEN' : `feedback_probe: ${problems} PROBLEM(S)`);
process.exit(problems === 0 ? 0 : 1);
