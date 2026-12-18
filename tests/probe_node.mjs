// Untersucht einen Ortseintrag: welche Breiten und Flex-Werte hat jedes Element?
import { chromium } from 'playwright-core';

const b = await chromium.launch({ executablePath: process.env.CHROME_PATH });
const p = await b.newPage({ viewport: { width: 360, height: 640 } });
await p.goto('file:///home/hermes/apps/timeline/android/assets/app.html');
await p.waitForTimeout(300);
await p.evaluate(() => {
  for (let i = 1; i < 10000; i++) clearInterval(i);
  const o = document.getElementById('onb');
  if (o) { o.hidden = true; o.style.display = 'none'; o.classList.remove('on'); }
});

const r = await p.evaluate(() => {
  const node = document.querySelector('#chain .link');
  if (!node) return 'kein .node';
  const walk = (el, depth) => {
    const rect = el.getBoundingClientRect();
    const cs = getComputedStyle(el);
    const row = {
      d: depth, tag: el.tagName,
      cls: (el.className.toString() || '').slice(0, 24),
      x: Math.round(rect.left), w: Math.round(rect.width),
      right: Math.round(rect.right),
      disp: cs.display, flex: cs.flex, wrap: cs.flexWrap,
      minw: cs.minWidth, ov: cs.overflowX,
    };
    const kids = [...el.children].flatMap(c => walk(c, depth + 1));
    return [row, ...kids];
  };
  return walk(node, 0).slice(0, 14);
});

console.log(JSON.stringify(r, null, 1));
await b.close();
