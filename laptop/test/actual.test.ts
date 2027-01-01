import assert from 'node:assert/strict';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import * as actual from '@actual-app/api';
import { applyActualEntries } from '../src/actual.ts';
import type { ActualEntry } from '../src/actual.ts';

const purchase: ActualEntry = {
  id: 'synthetic-1',
  revision: 1,
  merchant: 'MARKET 042',
  amountMinor: 7500,
  occurredAt: '2027-01-19T23:42:00Z',
  category: null,
  deleted: false,
  confirmed: false,
};

test('retries a committed write without merging a second equal purchase', async () => {
  const rows = new Map<string, Record<string, unknown>>();
  const payees = new Map<string, string>();
  let additions = 0;
  const api: Parameters<typeof applyActualEntries>[2] = {
    q: actual.q,
    aqlQuery: async (query) => ({
      data: query.state.filterExpressions.flatMap((filter) => {
        const row = rows.get(String(filter.id));
        return row ? [row] : [];
      }),
    }),
    getAccounts: async () => [{ id: 'account', name: 'Synthetic account' }],
    getCategories: async () => [
      {
        id: 'category',
        name: 'Groceries',
        group_id: 'group',
        is_income: false,
        hidden: false,
      },
    ],
    getPayees: async () => [...payees].map(([name, id]) => ({ id, name, transfer_acct: '' })),
    createPayee: async ({ name }) => {
      const id = `payee-${payees.size}`;
      payees.set(name, id);
      return id;
    },
    addTransactions: async (account, transactions) => {
      for (const transaction of transactions) {
        const { id } = transaction as typeof transaction & { id: string };
        assert.equal(rows.has(id), false);
        rows.set(id, { account, ...transaction });
      }
      if (++additions === 1) throw new Error('synthetic lost response');
      return 'ok';
    },
    updateTransaction: async (id, changes) => {
      rows.set(id, { ...rows.get(id), ...changes });
      return [];
    },
    deleteTransaction: async (id) => {
      rows.delete(id);
      return [];
    },
  };
  const config = { accountId: 'account', categoryIds: { groceries: 'category' } };
  await assert.rejects(applyActualEntries([purchase], config, api), /synthetic lost response/);
  const second = { ...purchase, id: 'synthetic-2' };
  await applyActualEntries([purchase, second], config, api);
  assert.equal(rows.size, 2);
  assert.equal(additions, 2);
  assert.equal(rows.get('tap-to-budget:synthetic-1')?.date, '2027-01-20');
  assert.equal(rows.get('tap-to-budget:synthetic-1')?.amount, -7500);
  assert.equal(rows.get('tap-to-budget:synthetic-1')?.cleared, false);

  const correction = { ...purchase, revision: 2, category: 'groceries', confirmed: true };
  await applyActualEntries([correction, purchase], config, api);
  assert.equal(rows.get('tap-to-budget:synthetic-1')?.category, 'category');
  assert.equal(rows.get('tap-to-budget:synthetic-1')?.cleared, true);
  assert.equal(rows.get('tap-to-budget:synthetic-2')?.category, null);
  assert.equal(payees.size, 1);
  const deletion = { ...correction, revision: 3, deleted: true };
  await applyActualEntries([deletion, purchase], config, api);
  await applyActualEntries([deletion], config, api);
  assert.deepEqual([...rows.keys()], ['tap-to-budget:synthetic-2']);
});

test('Actual 26.12.0 preserves identity across local corrections, retries and deletion', async () => {
  const dataDir = await mkdtemp(join(tmpdir(), 'tap-to-budget-actual-'));
  try {
    await actual.init({ dataDir, verbose: false });
    await actual.runImport('Synthetic budget', async () => {});
    const accountId = await actual.createAccount({ name: 'Synthetic account' });
    const groupId = await actual.createCategoryGroup({ name: 'Synthetic group' });
    const category = await actual.createCategory({ name: 'Synthetic groceries', group_id: groupId });
    const config = { accountId, categoryIds: { groceries: category } };
    const read = () => actual.getTransactions(accountId, '2027-01-01', '2027-02-28');

    const duplicate = { ...purchase, id: 'synthetic-2' };
    await applyActualEntries([purchase, duplicate], config, actual);
    await applyActualEntries([purchase, duplicate], config, actual);
    assert.deepEqual(
      (await read()).map((row) => row.amount),
      [-7500, -7500],
    );

    const corrected = {
      ...purchase,
      revision: 2,
      merchant: 'MARKET 043',
      category: 'groceries',
      confirmed: true,
    };
    await applyActualEntries([corrected], config, actual);
    const updated = (await read()).find((row) => row.id === 'tap-to-budget:synthetic-1');
    assert.equal(updated?.imported_payee, 'MARKET 043');
    assert.equal(updated?.category, category);
    assert.equal(updated?.cleared, true);
    assert.equal(updated?.date, '2027-01-20');
    assert.equal((await actual.getPayees()).find((payee) => payee.id === updated?.payee)?.name, 'MARKET 043');

    const clearing = { ...corrected, revision: 3, category: null, merchant: null };
    await applyActualEntries([clearing], config, actual);
    const cleared = (await read()).find((row) => row.id === updated?.id);
    assert.equal(cleared?.category, null);
    assert.equal(cleared?.payee, null);
    assert.equal(cleared?.imported_payee, null);

    const deleted = { ...clearing, revision: 4, deleted: true };
    await applyActualEntries([deleted], config, actual);
    await applyActualEntries([deleted], config, actual);
    assert.deepEqual(
      (await read()).map((row) => row.id),
      ['tap-to-budget:synthetic-2'],
    );
  } finally {
    await actual.shutdown();
    await rm(dataDir, { recursive: true, force: true });
  }
});
