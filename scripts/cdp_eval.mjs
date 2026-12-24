#!/usr/bin/env node
// Roh-CDP-Treiber für die thru.-WebView: Node-22-Board-WebSocket, ohne Playwright.
// Nutzt die Seiten-Socket (nicht /devtools/browser), Runtime.evaluate in der App-Seite.
// Nutzung: node scripts/cdp_eval.mjs '<js-ausdruck>'
const expr = process.argv[2];
if (!expr) { console.error('Usage: node scripts/cdp_eval.mjs <js-expr>'); process.exit(2); }

const targets = await (await fetch('http://127.0.0.1:9223/json')).json();
const t = targets.find(x => /app\.html/.test(x.url)) || targets[0];
if (!t) { console.error('kein Target'); process.exit(1); }

const ws = new WebSocket(t.webSocketDebuggerUrl);
const done = new Promise((res, rej) => {
  ws.addEventListener('open', () => {
    ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate',
      params: { expression: expr, returnByValue: true, awaitPromise: true } }));
  });
  ws.addEventListener('message', e => {
    const m = JSON.parse(e.data);
    if (m.id === 1) {
      if (m.error) return rej(new Error(m.error.message));
      const r = m.result && m.result.result;
      if (r && r.exceptionDetails?.exception?.description) return rej(new Error(r.exceptionDetails.exception.description));
      res(r?.value);
    }
  });
  ws.addEventListener('error', rej);
});
try {
  const v = await Promise.race([done, new Promise((_, rj) => setTimeout(() => rj(new Error('CDP timeout')), 30000))]);
  console.log(JSON.stringify(v));
} finally {
  try { ws.close(1000); } catch {}
  process.exit(0);
}
