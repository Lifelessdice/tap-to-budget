import { mkdtempSync, mkdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { once } from 'node:events';
import { spawn } from 'node:child_process';
import crypto from 'node:crypto';
import { createServer } from 'node:net';
import * as api from '@actual-app/api';
import { pushToActual } from '../src/actual.ts';
import assert from 'node:assert/strict';
const root = mkdtempSync(join(tmpdir(), 'ttb-actual-'));
const probe = createServer().listen(0, '127.0.0.1');
await once(probe, 'listening');
const port = probe.address().port;
probe.close();
const serverURL = 'http://127.0.0.1:' + port;
const password = crypto.randomBytes(32).toString('hex');
const proc = spawn(
  process.execPath,
  [resolve(import.meta.dirname, '../node_modules/@actual-app/sync-server/build/app.js')],
  {
    cwd: root,
    windowsHide: true,
    env: {
      ...Object.fromEntries(Object.entries(process.env).filter(([key]) => !/^(ACTUAL_|TTB_)/i.test(key))),
      ACTUAL_HOSTNAME: '127.0.0.1',
      ACTUAL_PORT: String(port),
      ACTUAL_DATA_DIR: root,
    },
  },
);
let stderr = '';
proc.stderr.on('data', (d) => (stderr += d));
proc.stdout.resume();
const client = (name) => {
  const dataDir = join(root, name);
  mkdirSync(dataDir);
  return { dataDir, serverURL, password, verbose: false };
};
try {
  let ready = false;
  for (let i = 0; i < 70; i++) {
    if (proc.exitCode !== null) throw new Error('exited ' + stderr.slice(0, 400));
    try {
      if ((await fetch(serverURL + '/account/needs-bootstrap')).ok) {
        ready = true;
        break;
      }
    } catch {}
    await new Promise((r) => setTimeout(r, 200));
  }
  assert.ok(ready);
  const boot = await fetch(serverURL + '/account/bootstrap', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ password }),
  });
  assert.equal(boot.status, 200, 'bootstrap');
  await api.init(client('create'));
  await api.runImport('Synthetic', async () => {});
  const accountId = await api.createAccount({ name: 'Testing' });
  const group_id = await api.createCategoryGroup({ name: 'Shop' });
  const groceries = await api.createCategory({ name: 'Food', group_id });
  await api.sync();
  const budget = (await api.getBudgets()).find((b) => b.groupId);
  if (!budget) throw new Error('budget unavailable');
  const syncId = budget.groupId;
  await api.shutdown();
  const cfg = { ...client('push'), syncId, accountId, categoryIds: { groceries } };
  const tx = {
    id: 'event1',
    revision: 1,
    merchant: 'MARKET 042',
    amountMinor: 7500,
    occurredAt: '2027-01-19T09:31:42Z',
    category: null,
    deleted: false,
    confirmed: false,
  };
  await pushToActual([tx], cfg);
  const changes = [
    { ...tx, revision: 2, category: 'groceries', confirmed: true },
    { ...tx, id: 'event2' },
  ];
  await pushToActual(changes, cfg);
  await pushToActual(changes, cfg);
  await api.init(client('verify'));
  await api.downloadBudget(syncId);
  await api.sync();
  const rows = await api.getTransactions(accountId, '2027-01-01', '2027-02-01');
  assert.equal(rows.length, 2);
  assert.equal(rows.filter((r) => r.cleared).length, 1);
  assert.equal(rows.filter((r) => r.category === groceries).length, 1);
  assert.equal(
    rows.reduce((n, r) => n + r.amount, 0),
    -15000,
  );
  console.log(
    'Authenticated Actual roundtrip passed: two purchases, correction, clearing, retry, separate cache download',
  );
} catch (e) {
  console.log('Failed', String(e).replaceAll(password, '[omitted]').slice(0, 350));
  process.exitCode = 1;
} finally {
  try {
    await api.shutdown();
  } catch {}
  if (proc.exitCode === null) {
    const end = once(proc, 'exit');
    proc.kill();
    await end;
  }
  rmSync(root, { recursive: true, force: true, maxRetries: 3 });
}
