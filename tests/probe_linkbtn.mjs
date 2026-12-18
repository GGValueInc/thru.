
import { chromium } from 'playwright-core';
const b = await chromium.launch({ executablePath: process.env.CHROME_PATH });
const p = await b.newPage({ viewport: { width: 360, height: 640 } });
await p.goto('file:///home/hermes/apps/timeline/android/assets/app.html');
await p.waitForTimeout(300);
await p.evaluate(() => { for (let i=1;i<10000;i++) clearInterval(i); const o=document.getElementById('onb'); if(o){o.hidden=true;o.style.display='none';o.classList.remove('on');} });
const r = await p.evaluate(() => {
  const lb = document.querySelector('.linkBtn');
  if (!lb) return 'kein linkBtn';
  const out = [];
  let e = lb;
  while (e && e !== document.body) {
    const r = e.getBoundingClientRect();
    out.push({ tag: e.tagName, cls: e.className.toString().slice(0,30), w: Math.round(r.width), left: Math.round(r.left), right: Math.round(r.right), disp: getComputedStyle(e).display, wrap: getComputedStyle(e).flexWrap });
    e = e.parentElement;
  }
  return out;
});
console.log(JSON.stringify(r, null, 1));
await b.close();
