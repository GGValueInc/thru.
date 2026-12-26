// "Places I care about" in Settings: typed entry, list, delete, against a
// stateful mocked bridge at three widths.
//
//   node tests/saved_places_probe.mjs        (SHOTS=<dir> writes screenshots)
//
import { chromium } from 'playwright-core';
import { fileURLToPath } from 'url';
import path from 'path';

const here = path.dirname(fileURLToPath(import.meta.url));
const url = 'file://' + path.join(here, '..', 'android', 'assets', 'app.html');

const mock = `
window.__calls = []; window.__favs = []; window.__alerts = [];
window.alert = m => __alerts.push(m);
let nextId = 1;
window.Android = new Proxy({
  favoritesJson: () => JSON.stringify(__favs),
  addFavorite: (name, lat, lon, radius) => {
    __calls.push(['add', name, lat, lon, radius]);
    __favs.push({ id: nextId, name, lat: +lat, lon: +lon, radius, secs: 0, visits: 0 });
    return String(nextId++);
  },
  delFavorite: id => { __calls.push(['del', id]); __favs = __favs.filter(f => String(f.id) !== String(id)); },
  lastPoint: () => JSON.stringify({ lat: '48.6', lon: '12.3' }),
}, { get: (t, k) => (k in t ? t[k] : () => '') });`;

let failed = 0;
const check = (name, ok, detail = '') => {
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
  if (!ok) failed++;
};

const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || chromium.executablePath() });
for (const width of [360, 393, 420]) {
  console.log(`--- ${width}px`);
  const page = await browser.newPage({ viewport: { width, height: 852 } });
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  await page.addInitScript(mock);
  await page.goto(url);
  await page.waitForTimeout(400);
  await page.evaluate(() => {
    for (let i = 1; i < 10000; i++) clearInterval(i);
    const o = document.getElementById('onb');
    if (o) { o.classList.remove('on'); o.hidden = true; o.style.display = 'none'; }
  });
  await page.click('#btnSettings');
  const calls = () => page.evaluate(() => window.__calls);
  const rows = () => page.locator('#favList .favRow');
  const fill = async (name, lat, lon, radius = '120') => {
    await page.fill('#favName', name);
    await page.fill('#favLat', lat);
    await page.fill('#favLon', lon);
    await page.fill('#favRadius', radius);
    await page.click('#btnFavAdd');
  };

  check('card visible', await page.locator('#favCard').isVisible());
  await fill('Grandma', '48,4512', '-12.35', '200');   // decimal comma and negative value
  let c = await calls();
  check('typed place reaches the bridge', JSON.stringify(c.at(-1)) === '["add","Grandma","48.4512","-12.35",200]', JSON.stringify(c.at(-1)));
  check('typed place is listed', await rows().count() === 1 && (await rows().first().innerText()).includes('Grandma'));
  check('fields cleared', await page.evaluate(() => ['favName', 'favLat', 'favLon'].every(id => !document.getElementById(id).value)));

  await fill('Here', '', '');
  c = await calls();
  check('empty coordinates use last position', JSON.stringify(c.at(-1)) === '["add","Here","48.6","12.3",120]', JSON.stringify(c.at(-1)));

  for (const [lat, lon] of [['48.1', ''], ['99', '12'], ['abc', '12'], ['48', '181']]) await fill('Bad', lat, lon);
  check('invalid coordinates rejected', (await calls()).length === 2 && await page.evaluate(() => __alerts.length === 4));
  await page.fill('#favName', '<img src=x onerror=window.__xss=1>');
  await page.fill('#favLat', '48'); await page.fill('#favLon', '12');
  await page.click('#btnFavAdd');
  check('markup in a name stays text', await page.locator('#favList img').count() === 0 && !(await page.evaluate(() => window.__xss)));
  check('no star in the list', !/[★☆]/.test(await page.locator('#favList').innerText()));

  const layout = await page.evaluate(() => {
    const d = document.documentElement.clientWidth;
    const box = document.getElementById('favCard');
    return {
      overflow: [...box.querySelectorAll('*')].filter(e => e.getBoundingClientRect().right > d + 1).length,
      heights: [...box.querySelectorAll('.favAdd > *')].map(e => Math.round(e.getBoundingClientRect().height)),
    };
  });
  check('card without overflow, fields >= 44 px', layout.overflow === 0 && layout.heights.every(h => h >= 44), JSON.stringify(layout));
  if (process.env.SHOTS) await page.locator('#favCard').screenshot({ path: path.join(process.env.SHOTS, `saved_places_${width}.png`) });

  const before = await rows().count();
  await page.locator('#favList .favRow', { hasText: 'Grandma' }).locator('.fDel').click();
  c = await calls();
  check('delete removes exactly that place', await rows().count() === before - 1
    && c.at(-1)[0] === 'del' && c.at(-1)[1] === '1'
    && !(await page.locator('#favList').innerText()).includes('Grandma'), JSON.stringify(c.at(-1)));
  while (await rows().count()) await page.locator('#favList .fDel').first().click();
  check('empty list message', (await page.locator('#favList').innerText()).includes('No places yet'));
  check('no JS errors', !errors.length, errors.join(' | '));
  await page.close();
}
await browser.close();
console.log(failed ? `${failed} failed` : 'all passed');
process.exit(failed ? 1 : 0);
