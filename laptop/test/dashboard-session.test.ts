import { test, type TestContext } from 'node:test';
import assert from 'node:assert/strict';
import { createHash, randomBytes } from 'node:crypto';
import { once } from 'node:events';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { IncomingMessage, ServerResponse, request } from 'node:http';
import { Socket } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { validatePlan } from '../src/budget.ts';
import { approveBrowser, dashboardSessions, forgetDashboards } from '../src/dashboard-sessions.ts';
import { createSyncServer } from '../src/server.ts';
import { Store } from '../src/store.ts';

const plan = validatePlan(JSON.parse(readFileSync(new URL('../example.json', import.meta.url), 'utf8')));

async function startDashboard(t: TestContext) {
  const folder = mkdtempSync(join(tmpdir(), 'ttb-dashboard-session-'));
  const store = new Store(join(folder, 'test.sqlite'));
  const token = randomBytes(32).toString('base64url');
  const api = createSyncServer(store, plan, token);
  api.listen(0, '127.0.0.1');
  await once(api, 'listening');
  t.after(async () => {
    const closed = once(api, 'close');
    api.close();
    api.closeAllConnections();
    await closed;
    store.close();
    rmSync(folder, { recursive: true, force: true });
  });

  const address = api.address();
  assert.ok(address && typeof address !== 'string');
  const origin = `http://127.0.0.1:${address.port}`;
  return { store, token, origin };
}

test('dashboard sessions are bound to the browser device and revoked on lock', async (t) => {
  const { token, origin } = await startDashboard(t);
  const sessionUrl = origin + '/v1/dashboard/session';
  const summaryUrl = origin + '/v1/dashboard/summary?month=2027-01';
  const device = { 'X-Dashboard-Device': randomBytes(32).toString('base64url') };
  const otherDevice = { 'X-Dashboard-Device': randomBytes(32).toString('base64url') };
  const sameOrigin = { Origin: origin, 'Sec-Fetch-Site': 'same-origin' };
  const crossSite = { Origin: 'https://elsewhere.example', 'Sec-Fetch-Site': 'cross-site' };
  const bearer = { Authorization: 'Bearer ' + token };

  for (const headers of [
    { ...sameOrigin, ...device },
    { ...sameOrigin, ...device, Authorization: 'Bearer wrong-token' },
    { ...sameOrigin, ...bearer },
    { ...sameOrigin, ...bearer, 'X-Dashboard-Device': 'invalid' },
    { ...crossSite, ...bearer, ...device },
  ]) {
    const denied = await fetch(sessionUrl, { method: 'POST', headers });
    assert.ok(denied.status >= 400 && denied.status < 500);
    assert.ok(!denied.headers.has('set-cookie'));
  }

  const created = await fetch(sessionUrl, { method: 'POST', headers: { ...sameOrigin, ...bearer, ...device } });
  assert.equal(created.status, 200);
  const setCookie = created.headers.get('set-cookie');
  assert.ok(setCookie);
  const [cookie, ...attributes] = setCookie.split(';').map((part) => part.trim());
  assert.ok(/^[^=]+=[^=]+$/.test(cookie));
  for (const attribute of ['Secure', 'HttpOnly', 'SameSite=Strict', 'Max-Age=2592000', 'Path=/v1/dashboard']) {
    assert.ok(attributes.includes(attribute), `Missing cookie attribute ${attribute}`);
  }
  const session = { ...device, Cookie: cookie };

  for (const headers of [device, { Cookie: cookie }, { ...otherDevice, Cookie: cookie }]) {
    const denied = await fetch(summaryUrl, { headers });
    assert.ok(denied.status >= 400 && denied.status < 500);
  }
  const scopedRead = await fetch(summaryUrl, { headers: session });
  assert.equal(scopedRead.status, 200);
  assert.equal(scopedRead.headers.get('cache-control'), 'no-store');
  const phoneRead = await fetch(origin + '/v1/summary?month=2027-01', { headers: bearer });
  assert.equal(phoneRead.status, 200);
  assert.deepEqual(await scopedRead.json(), await phoneRead.json());

  assert.equal((await fetch(origin + '/v1/summary', { headers: session })).status, 401);
  const sync = await fetch(origin + '/v1/sync', {
    method: 'POST',
    headers: { ...session, 'Content-Type': 'application/json' },
    body: JSON.stringify({ transactions: [] }),
  });
  assert.equal(sync.status, 401);

  for (const headers of [{ ...session, ...crossSite }, { Cookie: cookie, ...otherDevice, ...sameOrigin }]) {
    const denied = await fetch(sessionUrl, { method: 'DELETE', headers });
    assert.ok(denied.status >= 400 && denied.status < 500);
  }
  assert.equal((await fetch(summaryUrl, { headers: session })).status, 200);

  const locked = await fetch(sessionUrl, { method: 'DELETE', headers: { ...session, ...sameOrigin } });
  assert.equal(locked.status, 200);
  assert.ok(/(?:^|;\s*)Max-Age=0(?:;|$)/.test(locked.headers.get('set-cookie') ?? ''));
  const revoked = await fetch(summaryUrl, { headers: session });
  assert.ok(revoked.status >= 400 && revoked.status < 500);
});

test('remembered sessions survive a Store restart, expire, and can all be forgotten', (t) => {
  const folder = mkdtempSync(join(tmpdir(), 'ttb-dashboard-session-'));
  const file = join(folder, 'test.sqlite');
  let store = new Store(file);
  t.after(() => {
    store.close();
    rmSync(folder, { recursive: true, force: true });
  });
  const token = randomBytes(32).toString('base64url');
  let sessions = dashboardSessions(store, token);
  let now = Date.now();
  t.mock.method(Date, 'now', () => now);
  const host = 'budget.example';
  const issueSession = () => {
    const headers = { host, 'x-dashboard-device': randomBytes(32).toString('base64url') };
    const incoming = new IncomingMessage(new Socket());
    incoming.method = 'POST';
    incoming.headers = { ...headers, origin: 'https://' + host };
    const response = new ServerResponse(incoming);
    assert.equal(sessions.issue(incoming, response, true), true);
    const setCookie = response.getHeader('set-cookie');
    assert.equal(typeof setCookie, 'string');
    const cookie = String(setCookie).split(';')[0];
    assert.ok(cookie);
    const read = new IncomingMessage(new Socket());
    read.method = 'GET';
    read.headers = { ...headers, cookie };
    return read;
  };

  const first = issueSession();
  store.close();
  store = new Store(file);
  sessions = dashboardSessions(store, token);
  assert.equal(sessions.canRead(first), true);
  const rotated = dashboardSessions(store, randomBytes(32).toString('base64url'));
  assert.equal(rotated.canRead(first), false);

  now += 2_592_000_000 - 1;
  assert.equal(sessions.canRead(first), true);
  now += 1;
  assert.equal(sessions.canRead(first), false);

  const active = [issueSession(), issueSession()];
  for (const request of active) assert.equal(sessions.canRead(request), true);
  forgetDashboards(store);
  for (const request of active) assert.equal(sessions.canRead(request), false);
});

test('local approval unlocks only the matching browser once within two minutes', async (t) => {
  const { store, origin } = await startDashboard(t);
  const url = origin + '/v1/dashboard/session';
  const device = randomBytes(32).toString('base64url');
  const otherDevice = randomBytes(32).toString('base64url');
  const code = createHash('sha256').update(device).digest('hex').slice(0, 24);
  let now = Date.now();
  t.mock.method(Date, 'now', () => now);
  const unlock = async (browser: string, site = origin) => {
    const post = request(url, {
      method: 'POST',
      headers: { Host: new URL(site).host, Origin: site, 'Sec-Fetch-Site': 'same-origin', 'X-Dashboard-Device': browser },
    });
    const received = once(post, 'response');
    post.end();
    const [res] = await received as [IncomingMessage];
    res.resume();
    return { status: res.statusCode, issuedCookie: !!res.headers['set-cookie'] };
  };
  async function denied(browser: string, site?: string) {
    const { status, issuedCookie } = await unlock(browser, site);
    assert.ok(status && status >= 400 && status < 500);
    assert.equal(issuedCookie, false);
  }

  await denied(device);
  approveBrowser(store, code);
  await denied(otherDevice);
  await denied(device, 'https://dashboard.example');
  now += 120_000 - 1;
  assert.deepEqual(await unlock(device), { status: 200, issuedCookie: true });
  await denied(device);

  approveBrowser(store, code);
  now += 120_000;
  await denied(device);
});
