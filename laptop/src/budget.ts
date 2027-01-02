export const categories = ['groceries', 'fun', 'household', 'miscellaneous', 'buffer', 'fixed'] as const;
export type Category = (typeof categories)[number];
export type CategoryOrNone = Category | null;
export type Part = { category: Category; amountMinor: number };
export type Payment = {
  id: string;
  revision: number;
  merchant: string | null;
  amountMinor: number;
  currency: 'SEK';
  occurredAt: string;
  category: CategoryOrNone;
  source: 'wallet' | 'bank' | 'manual';
  deleted: boolean;
  wasUnknown: boolean;
};
export type Entry = Payment & { confirmed: boolean; parts?: Part[] };
export type Plan = {
  total: number;
  fixed: number;
  groceries: number;
  fun: number;
  household: number;
  miscellaneous: number;
  buffer: number;
  cash?: { available: number; obligations: number; protected: number; asOf: string };
};

export class InputError extends Error {}
export function check(value: unknown, message: string): asserts value {
  if (!value) throw new InputError(message);
}
export function record(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value);
}
export function money(n: unknown): n is number {
  return typeof n === 'number' && Number.isSafeInteger(n) && Math.abs(n) <= 1_000_000_000_000;
}
export function isCategory(s: unknown): s is Category {
  return categories.some((category) => category === s);
}
export function merchantKey(s: string | null) {
  return s?.normalize('NFKC').trim().replace(/\s+/g, ' ').toLocaleUpperCase('sv-SE') || '';
}
export function timestamp(t: unknown): t is string {
  if (
    typeof t !== 'string' ||
    !/^\d{4}-\d\d-\d\dT\d\d:\d\d(?::\d\d(?:\.\d{1,9})?)?(?:Z|[+-]\d\d:\d\d)$/.test(t)
  )
    return false;
  const date = Date.parse(t.slice(0, 10));
  return (
    Number.isFinite(date) &&
    new Date(date).toISOString().startsWith(t.slice(0, 10)) &&
    Number.isFinite(Date.parse(t))
  );
}
export function validatePlan(obj: unknown): Plan {
  check(record(obj), 'Expected a budget object');
  for (const key of ['total', ...categories]) {
    const n = obj[key];
    check(money(n) && n >= 0, 'Expected non-negative öre for ' + key);
  }
  const p = obj as Plan;
  check(
    p.total > 0 && categories.reduce((n, c) => n + p[c], 0) === p.total,
    'The allocations must equal the total',
  );
  if (obj.cash != null) {
    const c = obj.cash;
    check(
      record(c) &&
        money(c.available) &&
        money(c.obligations) &&
        c.obligations >= 0 &&
        money(c.protected) &&
        c.protected >= 0 &&
        timestamp(c.asOf),
      'Invalid cash snapshot',
    );
  }
  return p;
}
export function validatePayment(v: unknown): Payment {
  check(record(v), 'Expected a transaction');
  const {
    id,
    revision,
    merchant,
    amountMinor,
    currency,
    occurredAt,
    category,
    source,
    deleted = false,
    wasUnknown = false,
  } = v;
  check(typeof id === 'string' && /^[A-Za-z0-9._-]{1,128}$/.test(id), 'Invalid transaction id');
  check(typeof revision === 'number' && Number.isSafeInteger(revision) && revision >= 1, 'Invalid revision');
  check(
    merchant === null ||
      (typeof merchant === 'string' && merchant.length <= 160 && !/[\u0000-\u001f\u007f]/.test(merchant)),
    'Invalid merchant',
  );
  check(money(amountMinor) && amountMinor !== 0 && currency === 'SEK', 'Expected signed SEK in öre');
  check(timestamp(occurredAt), 'Timestamp needs a valid date and timezone');
  check(category === null || isCategory(category), 'Invalid category');
  check(source === 'wallet' || source === 'bank' || source === 'manual', 'Invalid source');
  check(typeof deleted === 'boolean' && typeof wasUnknown === 'boolean', 'Invalid flags');
  return { id, revision, merchant, amountMinor, currency, occurredAt, category, source, deleted, wasUnknown };
}

const stockholm = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Europe/Stockholm',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
});
export const dateKey = (when: Date | string) => stockholm.format(new Date(when));
export function intervals(month: string, now: Date) {
  check(/^\d{4}-(0[1-9]|1[0-2])$/.test(month), 'Use YYYY-MM');
  const [y, m] = month.split('-').map(Number);
  const days = new Date(Date.UTC(y, m, 0)).getUTCDate();
  const today = dateKey(now);
  return month < today.slice(0, 7)
    ? 0
    : month === today.slice(0, 7)
      ? days - Number(today.slice(-2)) + 1
      : days;
}

export function summary(plan: Plan, entries: Entry[], now: Date, month = dateKey(now).slice(0, 7)) {
  const daysLeft = intervals(month, now);
  const left = {
    groceries: plan.groceries,
    fun: plan.fun,
    household: plan.household,
    miscellaneous: plan.miscellaneous,
    buffer: plan.buffer,
    fixed: plan.fixed,
  };
  let spent = 0,
    unknown = 0,
    uncategorisedCount = 0,
    pending = 0,
    count = 0;
  for (const entry of entries) {
    if (entry.deleted || !dateKey(entry.occurredAt).startsWith(month)) continue;
    count++;
    if (!entry.confirmed) pending++;
    spent += entry.amountMinor;
    if (entry.parts) {
      for (const part of entry.parts) left[part.category] -= part.amountMinor;
    } else if (entry.category) left[entry.category] -= entry.amountMinor;
    else {
      unknown += entry.amountMinor;
      uncategorisedCount++;
    }
  }
  const spentByCategory = Object.fromEntries(
    categories.map((category) => [category, plan[category] - left[category]]),
  ) as Record<Category, number>;
  // Reserve unpaid bills. An excess above the fixed reservation is real spending.
  const remaining = plan.total - spent - Math.max(0, left.fixed);
  const daily = daysLeft ? Math.floor(Math.max(0, remaining) / daysLeft) : 0;
  const weekly = daysLeft ? Math.floor((Math.max(0, remaining) * Math.min(7, daysLeft)) / daysLeft) : 0;
  const cash = plan.cash;
  // A snapshot is an available balance at its stated time. Never increase it with an unconfirmed refund.
  const since = cash
    ? entries
        .filter((e) => !e.deleted && e.amountMinor > 0 && Date.parse(e.occurredAt) > Date.parse(cash.asOf))
        .reduce((s, e) => s + e.amountMinor, 0)
    : 0;
  const cashLimit = cash ? Math.max(0, cash.available - since - cash.obligations - cash.protected) : null;
  const safe = cashLimit === null ? null : Math.max(0, Math.min(remaining, cashLimit));
  return {
    version: 1,
    month,
    currency: 'SEK',
    daysLeft,
    total: plan.total,
    reserved: plan.fixed,
    spent,
    spentByCategory,
    remaining,
    left,
    unknown,
    uncategorisedCount,
    pending,
    count,
    daily,
    weekly,
    safe,
    safeDaily: safe === null || !daysLeft ? null : Math.floor(safe / daysLeft),
    safeWeekly: safe === null || !daysLeft ? null : Math.floor((safe * Math.min(7, daysLeft)) / daysLeft),
    cashAsOf: cash?.asOf ?? null,
  };
}
