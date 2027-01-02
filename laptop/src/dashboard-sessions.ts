import { createHash, createHmac, randomBytes } from 'node:crypto';
import { check } from './budget.ts';
import type { IncomingMessage, ServerResponse } from 'node:http';
import type { Store } from './store.ts';

const lifetimeSeconds = 30 * 24 * 60 * 60;
const cookieName = '__Secure-ttb-view';
const cookieAttributes = 'Path=/v1/dashboard; Secure; HttpOnly; SameSite=Strict';
const idPattern = /^[A-Za-z0-9_-]{43}$/;
const localHost = /^(localhost|127\.0\.0\.1|\[::1\])(:\d+)?$/i;

// Approve a fingerprint displayed by the intended local tab. The private
// random value that produced it stays in that tab until redemption.
export function approveBrowser(store: Store, code: string) {
  check(/^[0-9a-f]{24}$/.test(code), 'Use the 24-character code shown by your local dashboard.');
  store.atomic(() => {
    store.db.exec("DELETE FROM settings WHERE key GLOB 'browser-approval:*'");
    store.db.prepare('INSERT INTO settings(key, value) VALUES (?, ?)').run(
      'browser-approval:' + code, String(Date.now() + 120_000),
    );
  });
}

export function forgetDashboards(store: Store) {
  store.db.exec("DELETE FROM settings WHERE key GLOB 'dashboard:*' OR key GLOB 'browser-approval:*'");
}

// Cookies are shared across ports. Also require the random identifier from this
// browser origin, and bind the server record to the host and current pairing key.
export function dashboardSessions(store: Store, token: string) {
  const key = (host: string, device: string, secret: string) =>
    'dashboard:' + createHmac('sha256', token).update(JSON.stringify([host, device, secret])).digest('hex');

  function identity(req: IncomingMessage) {
    const { host, origin, 'sec-fetch-site': site, 'x-dashboard-device': device } = req.headers;
    if (!host || typeof device !== 'string' || !idPattern.test(device)) return null;
    if (site !== undefined && site !== 'same-origin') return null;
    if (origin || req.method !== 'GET') {
      if (origin !== 'https://' + host && !(localHost.test(host) && origin === 'http://' + host)) return null;
    }
    return { host, device };
  }

  function validKey(req: IncomingMessage) {
    const id = identity(req);
    const cookie = req.headers.cookie?.split(';').map((s) => s.trim()).find((s) => s.startsWith(cookieName + '='));
    const secret = cookie?.slice(cookieName.length + 1);
    if (!id || !secret || !idPattern.test(secret)) return null;
    const digest = key(id.host, id.device, secret);
    const row = store.db.prepare('SELECT value FROM settings WHERE key = ?').get(digest);
    return row && Number(row.value) > Date.now() ? digest : null;
  }

  return {
    issue(req: IncomingMessage, res: ServerResponse, paired = false) {
      const id = identity(req);
      if (!id) return false;
      const fingerprint = createHash('sha256').update(id.device).digest('hex').slice(0, 24);
      const approval = 'browser-approval:' + fingerprint;
      if (!paired && (!localHost.test(id.host) || req.headers.authorization !== undefined ||
        !store.db.prepare('SELECT 1 FROM settings WHERE key = ?').get(approval))) return false;
      const secret = randomBytes(32).toString('base64url');
      const now = Date.now();
      const created = store.atomic(() => {
        if (!paired) {
          const result = store.db.prepare('DELETE FROM settings WHERE key = ? AND CAST(value AS INTEGER) > ?')
            .run(approval, now);
          if (result.changes !== 1) return false;
        }
        store.db.prepare("DELETE FROM settings WHERE key GLOB 'dashboard:*' AND CAST(value AS INTEGER) <= ?").run(now);
        const prior = validKey(req);
        if (prior) store.db.prepare('DELETE FROM settings WHERE key = ?').run(prior);
        store.db.prepare('INSERT INTO settings(key, value) VALUES (?, ?)').run(
          key(id.host, id.device, secret), String(now + lifetimeSeconds * 1000),
        );
        return true;
      });
      if (!created) return false;
      res.setHeader('Set-Cookie', cookieName + '=' + secret + '; ' + cookieAttributes + '; Max-Age=' + lifetimeSeconds);
      return true;
    },
    canRead(req: IncomingMessage) {
      return validKey(req) !== null;
    },
    revoke(req: IncomingMessage, res: ServerResponse) {
      const digest = validKey(req);
      if (!digest) return false;
      store.db.prepare('DELETE FROM settings WHERE key = ?').run(digest);
      res.setHeader('Set-Cookie', cookieName + '=; ' + cookieAttributes + '; Max-Age=0');
      return true;
    },
  };
}
