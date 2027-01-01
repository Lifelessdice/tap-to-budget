import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createLab } from '../src/lab.ts';

test('capture check only serves its local page, alert and scoped worker', async (t) => {
  const app = await createLab();
  app.listen(0, '127.0.0.1');
  await once(app, 'listening');
  t.after(() => {
    app.close();
    app.closeAllConnections();
  });
  const address = app.address();
  assert.ok(address && typeof address !== 'string');
  const base = 'http://127.0.0.1:' + address.port + '/lab/phone/';
  for (const path of ['', 'post.js', 'worker.js']) {
    const response = await fetch(base + path);
    assert.equal(response.status, 200);
    assert.equal(response.headers.get('content-type')?.split(';')[0], path ? 'text/javascript' : 'text/html');
    assert.equal(response.headers.get('service-worker-allowed'), null);
    assert.match(response.headers.get('content-security-policy') ?? '', /default-src 'self'/);
    await response.text();
  }
  assert.equal((await fetch(base + 'post.js', { method: 'POST' })).status, 404);
  assert.equal((await fetch(base + 'anything')).status, 404);
});

test('synthetic lab actions and route isolation', async () => {
  const app = await createLab();
  app.listen(0, '127.0.0.1');
  await once(app, 'listening');
  const address = app.address();
  assert.ok(address && typeof address !== 'string');
  const base = `http://127.0.0.1:${address.port}`;
  const action = async (name: string) => {
    const response = await fetch(base + '/lab/action', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ action: name }),
    });
    assert.equal(response.status, 200);
    return (await response.json()) as {
      summary: {
        count: number;
        spent: number;
        remaining: number;
        unknown: number;
        left: { groceries: number };
      };
    };
  };
  try {
    const initial = (await (await fetch(base + '/lab/state')).json()) as Awaited<ReturnType<typeof action>>;
    assert.equal(initial.summary.count, 0);
    const purchase = await action('purchase');
    assert.equal(purchase.summary.count, 1);
    assert.equal(purchase.summary.spent, 7500);
    assert.equal(purchase.summary.remaining, initial.summary.remaining - 7500);
    assert.equal(purchase.summary.unknown, 7500);
    const categorised = await action('categorise');
    assert.equal(categorised.summary.count, 1);
    assert.equal(categorised.summary.unknown, 0);
    assert.equal(categorised.summary.left.groceries, initial.summary.left.groceries - 7500);
    assert.equal(categorised.summary.remaining, purchase.summary.remaining);
    const retry = await action('retry');
    assert.equal(retry.summary.count, categorised.summary.count);
    assert.equal(retry.summary.spent, categorised.summary.spent);
    assert.equal(retry.summary.remaining, categorised.summary.remaining);
    assert.deepEqual(retry.summary.left, categorised.summary.left);
    const reset = await action('reset');
    assert.equal(reset.summary.count, 0);
    assert.equal(reset.summary.remaining, initial.summary.remaining);
    for (const body of ['{', '{"action":"other"}', '{"action":"purchase","amount":1}']) {
      const response = await fetch(base + '/lab/action', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body,
      });
      assert.equal(response.status, 400);
    }
    for (const path of ['/v1/summary', '/v1/sync']) {
      assert.equal((await fetch(base + path)).status, 404);
    }
    assert.equal((await fetch(base + '/v1/sync', { method: 'POST' })).status, 404);
  } finally {
    const closed = once(app, 'close');
    app.close();
    app.closeAllConnections();
    await closed;
  }
});
