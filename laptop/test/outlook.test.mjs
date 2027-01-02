import assert from 'node:assert/strict';
import { test } from 'node:test';
import { outlook, parseAmount, preview } from '../public/app.js';

test('parses a positive amount in SEK to integer öre', () => {
  for (const [input, expected] of [
    [' 75 ', 7500],
    ['75,5', 7550],
    ['75.05', 7505],
    ['1 234,56', 123456],
    ['1\u00a0234,56', 123456],
    ['1\u202f234.56', 123456],
    ['10 000 000 000,00', 1_000_000_000_000],
    ['0,01', 1],
  ]) {
    assert.equal(parseAmount(input), expected, input);
  }
});

test('rejects ambiguous, malformed and out-of-range amounts', () => {
  for (const input of [
    '',
    '0',
    '0.00',
    '+10',
    '-10',
    '1e3',
    '1,000',
    '1.234',
    '1,234.56',
    '12 34',
    '1  234',
    '1\t234',
    '10,',
    ',50',
    '75 kr',
    '10000000000,01',
  ]) {
    assert.equal(parseAmount(input), null, input);
  }
});

const february = Object.freeze({
  month: '2028-02',
  total: 12000,
  reserved: 2000,
  remaining: 6500,
  spent: 6000,
  left: Object.freeze({ groceries: 2200, fixed: -500 }),
  daysLeft: 20,
  safe: 4400,
});

test('calculates target and projection through today in a leap month', () => {
  assert.deepEqual(outlook(february, '2028-02-10'), {
    phase: 'current',
    days: 29,
    elapsed: 10,
    used: 3500,
    target: 3448,
    projected: -150,
  });
});

test('omits projections from other months, the first two days and nonpositive net use', () => {
  assert.deepEqual(outlook(february, '2028-01-31'), {
    phase: 'future',
    days: 29,
    elapsed: 0,
    used: 3500,
    target: 0,
    projected: null,
  });
  assert.deepEqual(outlook(february, '2028-03-01'), {
    phase: 'past',
    days: 29,
    elapsed: 29,
    used: 3500,
    target: 10000,
    projected: null,
  });
  assert.equal(outlook(february, '2028-02-02').projected, null);
  assert.equal(outlook(february, '2028-02-03').projected, -23834);
  assert.equal(outlook({ ...february, remaining: 10001 }, '2028-02-03').projected, null);
  assert.equal(outlook(february, '2028-02-29').projected, 6500);
});

test('previews the category, discretionary budget and available cash after a purchase', () => {
  assert.deepEqual(preview(february, 751, 'groceries'), {
    remaining: 5749,
    categoryLeft: 1449,
    daily: 287,
    weekly: 2012,
    safe: 3649,
    safeDaily: 182,
    safeWeekly: 1277,
  });
});

test('retains overages, caps the weekly allowance and preserves missing cash data', () => {
  assert.deepEqual(preview(february, 7000, 'groceries'), {
    remaining: -500,
    categoryLeft: -4800,
    daily: 0,
    weekly: 0,
    safe: 0,
    safeDaily: 0,
    safeWeekly: 0,
  });
  assert.deepEqual(preview({ ...february, daysLeft: 2, safe: null }, 751, 'unknown'), {
    remaining: 5749,
    categoryLeft: null,
    daily: 2874,
    weekly: 5749,
    safe: null,
    safeDaily: null,
    safeWeekly: null,
  });
  assert.deepEqual(preview({ ...february, daysLeft: 0 }, 751, 'unknown'), {
    remaining: 5749,
    categoryLeft: null,
    daily: 0,
    weekly: 0,
    safe: 3649,
    safeDaily: null,
    safeWeekly: null,
  });
});
