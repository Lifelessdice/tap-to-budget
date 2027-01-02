import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { once } from 'node:events';
import { join } from 'node:path';
import { backup } from 'node:sqlite';
import { Store } from '../src/store.ts';
import { validatePlan, summary, dateKey, validatePayment, intervals } from '../src/budget.ts';
import { createSyncServer } from '../src/server.ts';
import { seal, restore } from '../src/backup.ts';
import { match, localHints, diagnose } from '../src/worker.ts';

const plan = validatePlan(JSON.parse(readFileSync(new URL('../example.json', import.meta.url), 'utf8')));
const now = new Date('2027-01-19T10:00:00.000Z');
const first = validatePayment({
  id: 'event-1',
  revision: 1,
  occurredAt: now.toISOString(),
  category: null,
  merchant: 'MARKET 042',
  source: 'wallet',
  amountMinor: 7500,
  currency: 'SEK',
  wasUnknown: true,
});
const edit = validatePayment({ ...first, revision: 2, category: 'groceries' });
const second = { ...edit, id: 'event-2', revision: 1, occurredAt: '2027-01-19T10:01:00Z', wasUnknown: false };
const header = 'reference;date;merchant;amount\n';
const csv = header + 'ref-a;2027-01-19;Market 042;-75,00\nref-b;2027-01-19;Market 042;-75.00\n';
const withFolder = () => mkdtempSync(join(tmpdir(), 'ttb-synthetic-'));

test('first pairing seeds category limits without copying account data', (t) => {
  const store = new Store(':memory:');
  t.after(() => store.close());
  const budget = {
    ...plan,
    cash: { available: 340000, protected: 130000, obligations: 9000, asOf: now.toISOString() },
  };
  const result = store.sync({ transactions: [] }, budget, now);
  assert.equal(result.budget.allowanceMinor, 100000);
  assert.equal(result.budget.month, '2027-01');
  assert.equal(result.budget.limits.groceries, 40000);
  assert.equal(JSON.stringify(result).includes('cash'), false);
  assert.equal(JSON.stringify(result).includes('340000'), false);
});

test('SQLite restart, lost acknowledgement, same-price purchases, manual assignment and CSV replay', (t) => {
  const folder = withFolder();
  const file = join(folder, 'test.sqlite');
  let s = new Store(file);
  t.after(() => {
    s.close();
    rmSync(folder, { recursive: true, force: true });
  });
  s.sync({ transactions: [first] }, plan);
  s.close();
  s = new Store(file);
  const ack = s.sync({ transactions: [first] }, plan);
  assert.deepEqual(ack.acknowledged, [{ id: first.id, revision: 1 }]);
  assert.equal(s.month(plan, now).remaining, 92500);
  assert.equal(s.month(plan, now).unknown, 7500);
  s.sync({ transactions: [edit] }, plan);
  s.sync({ transactions: [first] }, plan);
  assert.equal(s.month(plan, now).remaining, 92500);
  assert.equal(s.month(plan, now).left.groceries, 32500);
  assert.equal(s.month(plan, now).unknown, 0);
  s.sync({ transactions: [second] }, plan);
  assert.deepEqual(s.importStatement(csv), { added: 2, matched: 0, review: 2 });
  s.confirm('ref-a', first.id);
  assert.deepEqual(s.importStatement(csv), { added: 0, matched: 1, review: 0 });
  assert.deepEqual(s.importStatement(csv), { added: 0, matched: 0, review: 0 });
  assert.equal(s.month(plan, now).remaining, 85000);
  assert.equal(s.month(plan, now).left.groceries, 25000);
  assert.equal(s.month(plan, now).count, 2);
  assert.equal(s.month(plan, now).pending, 0);
  assert.deepEqual(s.sync({ transactions: [] }, plan).confirmedIds.sort(), ['event-1', 'event-2']);
  assert.throws(() => s.importStatement(csv.replace('-75,00', '-78,00')));
  assert.throws(() => s.importStatement(header + 'ref-c;2027-02-30;Market;-77,11'));
});

test('invalid input and conflicting revisions roll back the entire batch', (t) => {
  const s = new Store(':memory:');
  t.after(() => s.close());
  s.sync({ transactions: [first] }, plan);
  assert.throws(
    () => s.sync({ transactions: [second, { ...first, amountMinor: 200 }] }, plan),
    /Conflicting/,
  );
  for (const bad of [
    { amountMinor: 0.1 },
    { amountMinor: 0 },
    { currency: 'USD' },
    { occurredAt: '2027-02-31T12:00:00Z' },
    { occurredAt: '2027-01-15T12:00:00' },
    { category: 'junk' },
    { id: '⛔' },
    { revision: 0 },
  ]) {
    assert.throws(() => s.sync({ transactions: [second, { ...first, ...bad }] }, plan));
  }
  assert.equal(s.entries().length, 1);
});

test('fixed bills, corrections, splits, refund, deletion and historical plan', (t) => {
  const s = new Store(':memory:');
  t.after(() => s.close());
  s.sync({ transactions: [{ ...edit, category: 'fixed' }] }, plan);
  assert.equal(s.month(plan, now).remaining, 100000);
  s.sync({ transactions: [{ ...edit, revision: 3 }] }, plan);
  assert.throws(() => s.split(edit.id, [{ category: 'fun', amountMinor: 3000 }]));
  s.split(edit.id, [
    { category: 'fun', amountMinor: 3000 },
    { category: 'groceries', amountMinor: 4500 },
  ]);
  s.sync({ transactions: [{ ...second, category: 'fun', amountMinor: -2000 }] }, plan);
  const snapshot = s.month({ ...plan, groceries: 0 }, now);
  assert.equal(snapshot.remaining, 94500);
  assert.equal(snapshot.left.fun, 29000);
  assert.equal(snapshot.left.groceries, 35500);
  s.sync({ transactions: [{ ...second, deleted: true, revision: 3 }] }, plan);
  s.sync({ transactions: [second] }, plan);
  assert.equal(s.month(plan, now).remaining, 92500);
  assert.equal(s.month(plan, now, '2027-02').remaining, 100000);
});

test('stockholm midnight, DST, unpaid obligations, safe limits and overspending', () => {
  assert.equal(dateKey('2027-03-31T22:30:00Z'), '2027-04-01');
  assert.equal(dateKey('2027-01-31T23:00:00Z'), '2027-02-01');
  assert.equal(intervals('2028-02', new Date('2028-02-28T12:00:00Z')), 2);
  const budget = validatePlan({
    ...plan,
    cash: { available: 60000, protected: 30000, obligations: 9000, asOf: '2027-01-19T09:00:00Z' },
  });
  const s = summary(budget, [{ ...first, confirmed: false }], now);
  assert.equal(s.safe, 13500);
  assert.equal(s.daysLeft, 13);
  assert.ok(s.safeWeekly! <= s.weekly);
  const over = summary(plan, [{ ...first, amountMinor: 155000, confirmed: false }], now);
  assert.equal(over.remaining, -55000);
  assert.equal(over.daily, 0);
  assert.equal(over.safe, null);
  assert.throws(() => validatePlan({ ...plan, total: 100 }));
});

test('AI sees only sanitized unknown names, and never changes manual edits', async (t) => {
  const store = new Store(':memory:');
  t.after(() => store.close());
  store.sync(
    {
      transactions: [
        edit,
        { ...second, merchant: 'PRIVATE KNOWN' },
        { ...first, id: 'hidden', merchant: 'Private 123456789' },
        { ...first, id: 'manual', source: 'manual', merchant: 'Personal note' },
      ],
    },
    plan,
  );
  const saved = await match(store, async (names) => {
    assert.deepEqual(names, ['MARKET']);
    return [
      { merchant: 'MARKET', category: 'fun' },
      { merchant: 'other', category: 'fun' },
    ];
  });
  assert.equal(saved, 1);
  assert.equal(store.entries().find((e) => e.id === edit.id)?.category, 'groceries');
  const suggestions = store.sync({ transactions: [] }, plan).suggestions;
  assert.equal(suggestions.length, 1);
  assert.equal(suggestions[0].category, 'groceries');
});

test('a missed branch suffix suggests a narrow rule and mixed purchases block it', (t) => {
  const store = new Store(':memory:');
  t.after(() => store.close());
  store.sync({ transactions: [edit, { ...first, id: 's2', merchant: 'Market 055' }] }, plan);
  assert.equal(localHints(store), 1);
  const hints = store.sync({ transactions: [] }, plan).suggestions;
  assert.equal(hints[0].category, 'groceries');
  assert.equal(hints[0].merchant, 'Market 055');
  store.sync(
    {
      transactions: [
        { ...second, category: 'fun' },
        { ...first, id: 's3', merchant: 'MARKET 010' },
      ],
    },
    plan,
  );
  assert.equal(diagnose(store).find((x) => x.merchant === 'MARKET 010')?.reason, 'conflicting choices');
  assert.equal(localHints(store), 0);
});

test('authenticated HTTP sync, private aggregate response and bad inputs', async (t) => {
  const s = new Store(':memory:');
  const token = 'a'.repeat(44);
  const api = createSyncServer(s, plan, token);
  api.listen(0, '127.0.0.1');
  await once(api, 'listening');
  t.after(() => {
    api.close();
    s.close();
  });
  const address = api.address();
  assert.ok(address && typeof address !== 'string');
  const base = 'http://127.0.0.1:' + address.port;
  const headers = { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' };
  const url = base + '/v1/summary?month=2027-01';
  assert.equal((await fetch(url)).status, 401);
  assert.equal((await fetch(base + '/v1/sync', { method: 'POST', headers, body: 'bad' })).status, 400);
  const response = await fetch(base + '/v1/sync', {
    method: 'POST',
    headers,
    body: JSON.stringify({ transactions: [first] }),
  });
  assert.equal(response.status, 200);
  assert.equal((await response.json()).acknowledged[0].id, first.id);
  const result = await fetch(url, { headers });
  const text = await result.text();
  assert.equal(JSON.parse(text).remaining, 92500);
  assert.ok(!text.includes('MARKET') && !text.includes('event-1'));
  for (const path of ['/', '/app.js', '/style.css']) assert.equal((await fetch(base + path)).status, 200);
  assert.equal((await fetch(base + '/.local/budget/pairing-token', { headers })).status, 404);
});

test('encrypted backup restores into a new file, rejects wrong key and overwrite', async (t) => {
  const folder = withFolder();
  const s = new Store(':memory:');
  t.after(() => {
    s.close();
    rmSync(folder, { recursive: true, force: true });
  });
  s.sync({ transactions: [edit] }, plan);
  const copy = join(folder, 'copy.sqlite'),
    archive = join(folder, 'encrypted'),
    dest = join(folder, 'restored.sqlite');
  s.db.exec("INSERT INTO settings VALUES ('dashboard:example', '1'), ('browser-approval:example', '2')");
  await backup(s.db, copy);
  const phrase = 'synthetic backup only';
  writeFileSync(archive, seal(readFileSync(copy), phrase));
  assert.equal(readFileSync(archive).includes('MARKET 042'), false);
  assert.throws(() => restore(archive, dest, 'incorrect passphrase'));
  restore(archive, dest, phrase);
  const restored = new Store(dest);
  try {
    assert.deepEqual(restored.entries(), s.entries());
    assert.equal(restored.db.prepare("SELECT 1 FROM settings WHERE key LIKE '%:example'").get(), undefined);
    assert.deepEqual(restored.db.prepare("SELECT value FROM settings WHERE key='sync'").get(),
      s.db.prepare("SELECT value FROM settings WHERE key='sync'").get());
  } finally {
    restored.close();
  }
  assert.throws(() => restore(archive, dest, phrase));
});
