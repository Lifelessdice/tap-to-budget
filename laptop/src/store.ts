import { DatabaseSync } from 'node:sqlite';
import { parse } from 'csv-parse/sync';
import {
  check,
  dateKey,
  merchantKey,
  record,
  validatePayment,
  summary,
  validatePlan,
  isCategory,
  money,
  type Entry,
  type Plan,
  type Payment,
  type Part,
} from './budget.ts';

type Match = { reference: string; date: string; merchant: string; amountMinor: number };
type Suggestion = { merchant: string; category: string };
type Stored = { body: string; confirmed: number; parts: string | null };

function parseBank(text: string) {
  let rows: string[][];
  try {
    rows = parse(text, {
      delimiter: ';',
      bom: true,
      skip_empty_lines: true,
      trim: true,
      max_record_size: 2048,
    });
  } catch {
    throw new Error('Malformed statement');
  }
  check(
    rows.length <= 10001 && rows.shift()?.join(';') === 'reference;date;merchant;amount',
    'Expected reference;date;merchant;amount',
  );
  return rows.map(([reference, date, merchant, amount, ...rest]): Match => {
    check(
      reference &&
        reference.length <= 128 &&
        rest.length === 0 &&
        merchant &&
        merchant.length <= 160 &&
        !/[\u0000-\u001f]/.test(merchant),
      'Invalid statement row',
    );
    check(
      /^\d{4}-\d\d-\d\d$/.test(date) &&
        Number.isFinite(Date.parse(date)) &&
        new Date(date).toISOString().slice(0, 10) === date,
      'Invalid statement date',
    );
    check(/^-?\d{1,10}([.,]\d{1,2})?$/.test(amount), 'Invalid signed amount');
    const [whole, fraction = ''] = amount.replace('-', '').split(/[,.]/);
    // Statements use negative amounts for debits. Convert to the capture contract.
    const amountMinor =
      (amount.startsWith('-') ? 1 : -1) * (Number(whole) * 100 + Number(fraction.padEnd(2, '0')));
    check(money(amountMinor) && amountMinor !== 0, 'Invalid amount');
    return { reference, date, merchant, amountMinor };
  });
}

export class Store {
  db: DatabaseSync;
  constructor(path: string) {
    this.db = new DatabaseSync(path);
    this.db.exec('PRAGMA busy_timeout=5000; PRAGMA foreign_keys=ON; PRAGMA secure_delete=ON;');
    const version = this.db.prepare('PRAGMA user_version').get()!.user_version;
    check(version === 0 || version === 1, 'Unsupported database version');
    if (version === 0)
      this.db.exec(
        'BEGIN IMMEDIATE;' +
          'CREATE TABLE events(id TEXT PRIMARY KEY, body TEXT NOT NULL, parts TEXT);' +
          'CREATE TABLE statement(reference TEXT PRIMARY KEY, body TEXT NOT NULL, event TEXT UNIQUE REFERENCES events(id));' +
          'CREATE TABLE settings(key TEXT PRIMARY KEY, value TEXT NOT NULL);' +
          'CREATE TABLE hints(merchant TEXT PRIMARY KEY, category TEXT NOT NULL);' +
          'CREATE TABLE budgets(month TEXT PRIMARY KEY, body TEXT NOT NULL);' +
          'PRAGMA user_version=1; COMMIT;',
      );
  }
  close() {
    this.db.close();
  }
  atomic<T>(fn: () => T): T {
    this.db.exec('BEGIN IMMEDIATE');
    try {
      const result = fn();
      this.db.exec('COMMIT');
      return result;
    } catch (err) {
      this.db.exec('ROLLBACK');
      throw err;
    }
  }
  entries(): Entry[] {
    const rows = this.db
      .prepare(
        'SELECT e.body, e.parts, s.reference IS NOT NULL AS confirmed FROM events e LEFT JOIN statement s ON s.event=e.id ORDER BY e.id',
      )
      .all();
    return rows.map((row) => {
      const { body, confirmed, parts } = row as Stored;
      return {
        ...JSON.parse(body),
        confirmed: Boolean(confirmed),
        ...(parts ? { parts: JSON.parse(parts) } : {}),
      };
    });
  }
  month(plan: Plan, now = new Date(), key = dateKey(now).slice(0, 7)) {
    const entries = this.entries();
    const saved = this.db.prepare('SELECT body FROM budgets WHERE month=?').get(key);
    const snapshot: Plan = saved ? validatePlan(JSON.parse(String(saved.body))) : plan;
    const last = this.db.prepare("SELECT value FROM settings WHERE key='sync'").get();
    return {
      ...summary(snapshot, entries, now, key),
      lastSync: last?.value ?? null,
      reviewCount: Number(
        this.db.prepare('SELECT count(*) AS n FROM statement WHERE event IS NULL').get()!.n,
      ),
    };
  }
  setBudget(month: string, plan: Plan) {
    check(/^\d{4}-(0[1-9]|1[0-2])$/.test(month), 'Use YYYY-MM');
    this.db
      .prepare('INSERT OR REPLACE INTO budgets VALUES (?,?)')
      .run(month, JSON.stringify(validatePlan(plan)));
  }
  // A snapshot freezes allocations for this period, leaving later corrections possible.
  remember(month: string, plan: Plan) {
    this.db.prepare('INSERT OR IGNORE INTO budgets VALUES (?,?)').run(month, JSON.stringify(plan));
  }
  sync(payload: unknown, plan: Plan, now = new Date()) {
    check(
      record(payload) && Array.isArray(payload.transactions) && payload.transactions.length <= 100,
      'Expected up to 100 entries',
    );
    const batch: Payment[] = payload.transactions.map(validatePayment);
    check(new Set(batch.map((t) => t.id)).size === batch.length, 'Repeated id in one request');
    return this.atomic(() => {
      const current = this.db.prepare('SELECT body FROM events WHERE id=?');
      const save = this.db.prepare(
        'INSERT INTO events(id,body) VALUES (?,?) ON CONFLICT(id) DO UPDATE SET body=excluded.body,parts=NULL',
      );
      const link = this.db.prepare('SELECT body FROM statement WHERE event=?');
      const unlink = this.db.prepare('UPDATE statement SET event=NULL WHERE event=?');
      const acknowledged = [];
      for (const tx of batch) {
        const row = current.get(tx.id);
        const old: Payment | undefined = row ? JSON.parse(String(row.body)) : undefined;
        const body = JSON.stringify(tx);
        if (old && tx.revision === old.revision)
          check(row!.body === body, 'Conflicting transaction revision');
        if (!old || tx.revision > old.revision) {
          if (
            old &&
            (tx.deleted ||
              old.amountMinor !== tx.amountMinor ||
              old.occurredAt !== tx.occurredAt ||
              old.merchant !== tx.merchant) &&
            link.get(tx.id)
          )
            unlink.run(tx.id);
          save.run(tx.id, body);
          this.remember(dateKey(tx.occurredAt).slice(0, 7), plan);
        }
        acknowledged.push({ id: tx.id, revision: Math.max(old?.revision ?? 0, tx.revision) });
      }
      this.db.prepare("INSERT OR REPLACE INTO settings VALUES ('sync',?)").run(now.toISOString());
      const confirmedIds = this.db
        .prepare('SELECT event FROM statement WHERE event IS NOT NULL')
        .all()
        .map((r) => String(r.event));
      const suggestions = this.db
        .prepare('SELECT merchant,category FROM hints ORDER BY merchant LIMIT 100')
        .all();
      const month = dateKey(now).slice(0, 7);
      this.remember(month, plan);
      const stored = this.db.prepare('SELECT body FROM budgets WHERE month=?').get(month)!;
      const { total, fixed, groceries, fun, household, miscellaneous, buffer } = validatePlan(
        JSON.parse(String(stored.body)),
      );
      // No account or cash snapshot data belongs in this response.
      const budget = {
        month,
        allowanceMinor: total - fixed,
        limits: { groceries, fun, household, miscellaneous, buffer, fixed },
      };
      return { acknowledged, confirmedIds, suggestions, budget };
    });
  }
  split(id: string, parts: Part[]) {
    this.atomic(() => {
      const tx = this.entries().find((e) => e.id === id && !e.deleted);
      check(tx && Array.isArray(parts) && parts.length >= 2 && parts.length <= 20, 'Invalid split');
      check(
        parts.every(
          (p) =>
            p &&
            isCategory(p.category) &&
            money(p.amountMinor) &&
            Math.sign(p.amountMinor) === Math.sign(tx.amountMinor),
        ) && parts.reduce((n, p) => n + p.amountMinor, 0) === tx.amountMinor,
        'Split must equal transaction amount',
      );
      this.db.prepare('UPDATE events SET parts=? WHERE id=?').run(JSON.stringify(parts), id);
    });
  }
  unknownNames(): string[] {
    const hints = this.db.prepare('SELECT merchant FROM hints').all();
    const known = new Set(hints.map((h) => merchantKey(String(h.merchant))));
    return [
      ...new Set(
        this.entries()
          .filter(
            (e) =>
              !e.deleted &&
              e.source !== 'manual' &&
              e.wasUnknown &&
              e.merchant &&
              !known.has(merchantKey(e.merchant)),
          )
          .map((e) => e.merchant!),
      ),
    ];
  }
  saveHints(items: Suggestion[]) {
    return this.atomic(() => {
      const insert = this.db.prepare('INSERT OR REPLACE INTO hints VALUES (?,?)');
      const allowed = new Set(this.unknownNames());
      let count = 0;
      for (const i of items)
        if (allowed.has(i.merchant) && isCategory(i.category) && i.category !== 'fixed') {
          insert.run(i.merchant, i.category);
          count++;
        }
      return count;
    });
  }
  review() {
    return this.db
      .prepare('SELECT body FROM statement WHERE event IS NULL')
      .all()
      .map((r) => JSON.parse(String(r.body)) as Match);
  }
  confirm(reference: string, id: string) {
    const tx = this.entries().find((t) => t.id === id && !t.confirmed && !t.deleted);
    const row = this.review().find((s) => s.reference === reference);
    check(row && tx && row.amountMinor === tx.amountMinor, 'Select unmatched entries with the same amount');
    this.db.prepare('UPDATE statement SET event=? WHERE reference=? AND event IS NULL').run(id, reference);
  }
  importStatement(csv: string) {
    const bank = parseBank(csv);
    return this.atomic(() => {
      const get = this.db.prepare('SELECT body FROM statement WHERE reference=?');
      const insert = this.db.prepare('INSERT INTO statement(reference,body) VALUES (?,?)');
      let added = 0,
        matched = 0;
      for (const row of bank) {
        const previous = get.get(row.reference);
        const encoded = JSON.stringify(row);
        if (previous) check(previous.body === encoded, 'Statement reference has conflicting values');
        else {
          insert.run(row.reference, encoded);
          added++;
        }
      }
      // Exact, one-to-one matching only. No accidental merges of equal coffee purchases.
      const key = (date: string, amount: number, name: string | null) =>
        JSON.stringify([date, amount, merchantKey(name)]);
      const candidates = new Map<string, string[]>();
      for (const tx of this.entries())
        if (!tx.confirmed && !tx.deleted && tx.merchant) {
          const k = key(dateKey(tx.occurredAt), tx.amountMinor, tx.merchant);
          if (!candidates.has(k)) candidates.set(k, []);
          candidates.get(k)!.push(tx.id);
        }
      const waiting = this.review();
      const counts = new Map<string, number>();
      for (const row of waiting) {
        const k = key(row.date, row.amountMinor, row.merchant);
        counts.set(k, (counts.get(k) ?? 0) + 1);
      }
      const assign = this.db.prepare('UPDATE statement SET event=? WHERE reference=?');
      for (const row of waiting) {
        const k = key(row.date, row.amountMinor, row.merchant);
        const ids = candidates.get(k);
        if (ids?.length === 1 && counts.get(k) === 1) {
          assign.run(ids[0], row.reference);
          matched++;
        }
      }
      return { added, matched, review: waiting.length - matched };
    });
  }
}
