import assert from 'node:assert/strict';
import { test } from 'node:test';
import { categories, summary, type Entry, type Plan } from '../src/budget.ts';

test('monthly category spend nets refunds, follows splits and reconciles with unknown spend', () => {
  const plan: Plan = {
    total: 100_000,
    groceries: 30_000,
    fun: 10_000,
    household: 10_000,
    miscellaneous: 5_000,
    buffer: 5_000,
    fixed: 40_000,
  };
  const purchase: Entry = {
    id: 'synthetic-purchase',
    revision: 1,
    merchant: null,
    amountMinor: 5_000,
    currency: 'SEK',
    occurredAt: '2026-05-15T12:00:00Z',
    category: 'groceries',
    source: 'manual',
    deleted: false,
    wasUnknown: false,
    confirmed: false,
  };
  const entries: Entry[] = [
    purchase,
    {
      ...purchase,
      id: 'synthetic-split',
      category: 'household',
      amountMinor: 3_000,
      parts: [
        { category: 'groceries', amountMinor: 1_000 },
        { category: 'fun', amountMinor: 2_000 },
      ],
    },
    { ...purchase, id: 'synthetic-refund', category: 'household', amountMinor: -600 },
    { ...purchase, id: 'synthetic-fixed-bill', category: 'fixed', amountMinor: 10_000 },
    { ...purchase, id: 'synthetic-unknown', category: null, amountMinor: 700 },
    { ...purchase, id: 'synthetic-deleted', deleted: true },
    { ...purchase, id: 'synthetic-next-month', occurredAt: '2026-05-31T22:00:00Z' },
  ];

  const may = summary(plan, entries, new Date('2026-05-15T12:00:00Z'), '2026-05');
  assert.deepEqual(Object.keys(may.spentByCategory), [...categories]);
  assert.deepEqual(may.spentByCategory, {
    groceries: 6_000,
    fun: 2_000,
    household: -600,
    miscellaneous: 0,
    buffer: 0,
    fixed: 10_000,
  });
  assert.equal(may.unknown, 700);
  assert.equal(Object.values(may.spentByCategory).reduce((sum, amount) => sum + amount, may.unknown), may.spent);

  const june = summary(plan, entries, new Date('2026-05-15T12:00:00Z'), '2026-06');
  assert.equal(june.spentByCategory.groceries, 5_000);
  assert.equal(june.spent, 5_000);
});
