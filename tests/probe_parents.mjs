// Zeigt die Elternkette eines Wegeintrags mit Breiten.
import { chromium } from 'playwright-core';

const b = await chromium.launch({ executablePath: process.env.CHROME_PATH });
const p = await b.newPage({ viewport: { width: 600, height: 960 } });
await p.goto('file:///home/hermes/apps/timeline/android/assets/app.html');
await p.waitForTimeout(300);
await p.evaluate(() => {
  for (let i = 1; i < 10000; i++) clearInterval(i);
  const o = document.getElementById('onb');
  if (o) { o.hidden = true; o.style.display = 'none'; o.classList.remove('on'); }
});

const r = await p.evaluate(() => {
  const link = document.querySelector('#chain .link');
  if (!link) return 'kein .link';
  const out = [];
  let e = link;
  while (e) {
    const rect = e.getBoundingClientRect();
    const cs = getComputedStyle(e);
    out.push({
      tag: e.tagName, cls: (e.className.toString() || '').slice(0, 20),
      w: Math.round(rect.width), x: Math.round(rect.left),
      disp: cs.display, jc: cs.justifyContent, ai: cs.alignItems, dir: cs.flexDirection,
    });
    e = e.parentElement;
  }
  return out;
});

console.log(JSON.stringify(r, null, 1));
await b.close();
