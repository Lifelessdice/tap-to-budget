import { createServer, type IncomingMessage } from 'node:http';
import { timingSafeEqual } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { InputError, check, dateKey, type Plan } from './budget.ts';
import type { Store } from './store.ts';
import { dashboardSessions } from './dashboard-sessions.ts';

const assets = new Map([
  ['/', ['index.html', 'text/html']],
  ['/app.js', ['app.js', 'text/javascript']],
  ['/style.css', ['style.css', 'text/css']],
]);
async function readBody(req: IncomingMessage) {
  const chunks: Buffer[] = [];
  let length = 0;
  for await (const part of req) {
    length += part.length;
    check(length <= 256 * 1024, 'Batch too large');
    chunks.push(part);
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString('utf8')) as unknown;
  } catch {
    throw new InputError('Invalid JSON');
  }
}
export function createSyncServer(store: Store, plan: Plan, token: string, onCommit: () => void = () => {}) {
  check(token.length >= 32, 'Missing pairing secret');
  const expected = Buffer.from('Bearer ' + token);
  const sessions = dashboardSessions(store, token);
  return createServer({ requestTimeout: 15000, headersTimeout: 10000 }, async (req, res) => {
    res.setHeader('Cache-Control', 'no-store');
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader(
      'Content-Security-Policy',
      "default-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'",
    );
    res.setHeader('Referrer-Policy', 'no-referrer');
    const send = (code: number, obj: unknown) => {
      res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify(obj));
    };
    try {
      const url = new URL(req.url ?? '/', 'http://localhost');
      const asset = assets.get(url.pathname);
      if (asset && req.method === 'GET') {
        const data = readFileSync(new URL('../public/' + asset[0], import.meta.url));
        res.writeHead(200, { 'Content-Type': asset[1] + '; charset=utf-8' });
        res.end(data);
        return;
      }
      const auth = Buffer.from(req.headers.authorization ?? '');
      const paired = auth.length === expected.length && timingSafeEqual(auth, expected);
      const denied = () => send(401, { error: 'Pairing required' });
      if (url.pathname === '/v1/dashboard/session') {
        if (req.method === 'POST' && sessions.issue(req, res, paired)) return send(200, { remembered: true });
        if (req.method === 'DELETE' && sessions.revoke(req, res)) return send(200, { remembered: false });
        return denied();
      }
      if (req.method === 'GET' && (url.pathname === '/v1/dashboard/summary' || url.pathname === '/v1/summary')) {
        if (url.pathname === '/v1/dashboard/summary' ? !sessions.canRead(req) : !paired) return denied();
        const now = new Date();
        return send(200, store.month(plan, now, url.searchParams.get('month') ?? dateKey(now).slice(0, 7)));
      }
      if (!paired) return denied();
      if (req.method === 'POST' && url.pathname === '/v1/sync') {
        if (req.headers['content-type']?.split(';')[0].trim() !== 'application/json')
          return send(415, { error: 'Expected JSON' });
        const result = store.sync(await readBody(req), plan);
        send(200, result);
        if (result.acknowledged.length) setImmediate(onCommit);
        return;
      }
      return send(404, { error: 'Unknown route' });
    } catch (e) {
      if (!res.headersSent)
        send(e instanceof InputError ? 400 : 500, {
          error: e instanceof InputError ? e.message : 'Could not process request',
        });
    }
  });
}
