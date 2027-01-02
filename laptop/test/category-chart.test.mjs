import assert from 'node:assert/strict';
import { test } from 'node:test';
import { categorySpending } from '../public/app.js';

const left = {
  groceries: -250,
  fun: 2000,
  household: 4000,
  miscellaneous: 1500,
  buffer: 5000,
  fixed: 750,
};
const noSpending = Object.fromEntries(Object.keys(left).map((key) => [key, 0]));

test('slices divide positive net spending and preserve signed category details', () => {
  const result = categorySpending({
    left,
    unknown: 1000,
    spentByCategory: { ...noSpending, groceries: 2000, fun: -600, fixed: 1000 },
  });
  assert.equal(result.total, 4000);
  assert.deepEqual(
    result.slices.map(({ key, start, length }) => [key, start, length]),
    [
      ['groceries', 0, 50],
      ['fixed', 50, 25],
      ['unknown', 75, 25],
    ],
  );
  assert.deepEqual(
    result.categories.map(({ key, spent, left }) => [key, spent, left]),
    [
      ['groceries', 2000, -250],
      ['fun', -600, 2000],
      ['household', 0, 4000],
      ['miscellaneous', 0, 1500],
      ['buffer', 0, 5000],
      ['fixed', 1000, 750],
      ['unknown', 1000, null],
    ],
  );
});

test('empty and credit-only months have no slices', () => {
  for (const unknown of [0, -150]) {
    const result = categorySpending({ left, unknown, spentByCategory: noSpending });
    assert.equal(result.total, 0);
    assert.deepEqual(result.slices, []);
    assert.equal(result.categories.find(({ key }) => key === 'unknown').spent, unknown);
  }
});

test('legacy summaries retain the existing balance list without a chart', () => {
  assert.equal(categorySpending({ left, unknown: 0 }), null);
});
