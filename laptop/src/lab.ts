import { createServer, type ServerResponse } from 'node:http';
import { once } from 'node:events';
import { randomBytes, randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { performance } from 'node:perf_hooks';
import { Store } from './store.ts';
import { validatePayment, validatePlan, type Payment } from './budget.ts';
import { createSyncServer } from './server.ts';

type Result = { method: string; path: string; status: number; ms: number; at: string; action: string };
const assets: Record<string, [string, string]> = {
  '/': ['index.html', 'text/html'],
  '/lab/style.css': ['style.css', 'text/css'],
  '/lab/app.js': ['app.js', 'text/javascript'],
  '/lab/phone/': ['phone/index.html', 'text/html'],
  '/lab/phone/post.js': ['phone/post.js', 'text/javascript'],
  '/lab/phone/worker.js': ['phone/worker.js', 'text/javascript'],
};
const plan = validatePlan(JSON.parse(readFileSync(new URL('../example.json', import.meta.url), 'utf8')));

// One disposable shared test session. Nothing in this module reads the private
// home, starts an Actual/AI worker, accepts arbitrary payloads or exposes bearer tokens.
async function createSession() {
  const store = new Store(':memory:');
  const secret = randomBytes(32).toString('hex');
  const service = createSyncServer(store, plan, secret);
  service.listen(0, '127.0.0.1');
  await once(service, 'listening');
  const addr = service.address();
  if (!addr || typeof addr === 'string') throw Error('No test API');
  const base = 'http://127.0.0.1:' + addr.port;
  const events: Result[] = [];
  const pending: Payment[] = [];
  let last: Payment | undefined;
  async function exchange(action: string, tx?: Payment) {
    const method = tx ? 'POST' : 'GET';
    const path = tx ? '/v1/sync' : '/v1/summary';
    const start = performance.now();
    const response = await fetch(base + path, {
      method,
      headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + secret },
      body: tx ? JSON.stringify({ transactions: [tx] }) : undefined,
      redirect: 'error',
      signal: AbortSignal.timeout(5000),
    });
    const payload = await response.json();
    events.unshift({
      action,
      method,
      path,
      status: response.status,
      ms: Math.round((performance.now() - start) * 10) / 10,
      at: new Date().toISOString(),
    });
    events.length = Math.min(events.length, 16);
    if (!response.ok) throw Error('Test request failed');
    return payload;
  }
  return {
    async run(action: string) {
      if (action === 'purchase') {
        const purchase = validatePayment({
          id: randomUUID(),
          merchant: 'MARKET 042',
          amountMinor: 7500,
          occurredAt: new Date().toISOString(),
          currency: 'SEK',
          source: 'wallet',
          category: null,
          revision: 1,
          wasUnknown: true,
        });
        await exchange(action, purchase);
        last = purchase;
        pending.push(purchase);
      } else if (action === 'categorise' && pending.length) {
        const previous = pending.at(-1)!;
        const edit = { ...previous, revision: previous.revision + 1, category: 'groceries' as const };
        await exchange(action, edit);
        last = edit;
        pending.pop();
      } else if (action === 'retry' && last) await exchange(action, last);
      return { summary: await exchange(action), events: [...events] };
    },
    close() {
      service.close();
      service.closeAllConnections();
      store.close();
    },
  };
}
export async function createLab() {
  let session = await createSession();
  // A page can stay open across a watch-mode restart of the API.
  let version = Date.now();
  let state = { ...(await session.run('reset')), version };
  const viewers = new Set<ServerResponse>();
  const frame = () => 'data: ' + JSON.stringify(state) + '\n\n';
  let busy = false;
  const app = createServer({ requestTimeout: 10000 }, async (req, res) => {
    res.setHeader('Cache-Control', 'no-store');
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader(
      'Content-Security-Policy',
      "default-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'",
    );
    res.setHeader('Referrer-Policy', 'no-referrer');
    const send = (code: number, obj: unknown) => {
      res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify(obj));
    };
    const path = req.url || '/';
    if (req.method === 'GET' && Object.hasOwn(assets, path)) {
      const [file, type] = assets[path];
      try {
        const data = readFileSync(new URL('../lab/' + file, import.meta.url));
        res.writeHead(200, { 'Content-Type': type + '; charset=utf-8' });
        res.end(data);
      } catch {
        send(404, { error: 'Missing page' });
      }
      return;
    }
    if (req.method === 'GET' && path === '/lab/state') return send(200, state);
    if (req.method === 'GET' && path === '/lab/events') {
      if (viewers.size >= 16) return send(429, { error: 'Too many open previews' });
      res.writeHead(200, { 'Content-Type': 'text/event-stream', 'X-Accel-Buffering': 'no' });
      viewers.add(res);
      res.write(frame());
      const heartbeat = setInterval(() => res.write(': ping\n\n'), 15000);
      res.on('close', () => {
        clearInterval(heartbeat);
        viewers.delete(res);
      });
      return;
    }
    if (req.method !== 'POST' || path !== '/lab/action') return send(404, { error: 'Unknown path' });
    if (req.headers['sec-fetch-site'] && req.headers['sec-fetch-site'] !== 'same-origin')
      return send(403, { error: 'Open the test page first' });
    if (req.headers['content-type']?.split(';')[0] !== 'application/json')
      return send(415, { error: 'Expected JSON' });
    let action: string;
    try {
      let data = '';
      for await (const part of req) {
        data += part;
        if (data.length > 128) throw Error();
      }
      const input = JSON.parse(data);
      action = input.action;
      if (Object.keys(input).length !== 1 || !['purchase', 'categorise', 'retry', 'reset'].includes(action))
        throw Error();
    } catch {
      return send(400, { error: 'Use a demo action' });
    }
    if (busy) return send(409, { error: 'A test is in progress' });
    if (state.summary.count >= 100 && action === 'purchase')
      return send(409, { error: 'Reset the test first' });
    busy = true;
    try {
      if (action === 'reset') {
        const old = session;
        session = await createSession();
        old.close();
      }
      state = { ...(await session.run(action)), version: ++version };
      for (const client of viewers) client.write(frame());
      send(200, state);
    } catch {
      send(503, { error: 'Test API unavailable' });
    } finally {
      busy = false;
    }
  });
  app.on('close', () => session.close());
  return app;
}
if (resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const app = await createLab();
  app.listen(4787, '127.0.0.1', () => console.log('Synthetic API lab running on http://127.0.0.1:4787'));
}
