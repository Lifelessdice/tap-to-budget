import type * as Actual from '@actual-app/api';

export interface ActualEntry {
  id: string;
  revision: number;
  merchant: string | null;
  amountMinor: number;
  occurredAt: string;
  category: string | null;
  deleted: boolean;
  confirmed: boolean;
}

export interface ActualConfig {
  dataDir: string;
  serverURL: string;
  password: string;
  syncId: string;
  accountId: string;
  categoryIds?: Record<string, string>;
}

type ActualApi = Pick<
  typeof Actual,
  | 'getAccounts'
  | 'getCategories'
  | 'getPayees'
  | 'createPayee'
  | 'aqlQuery'
  | 'q'
  | 'addTransactions'
  | 'updateTransaction'
  | 'deleteTransaction'
>;

interface TransactionFields {
  amount: number;
  date: string;
  cleared: boolean;
  category: string | null;
  payee: string | null;
  imported_payee: string | null;
}

interface ActualTransaction extends TransactionFields {
  id: string;
  account: string;
  is_parent: boolean;
  is_child: boolean;
  transfer_id: string | null;
}

const stockholmDate = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Europe/Stockholm',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
});

// The upstream API holds a single open budget per process.
let previousPush: Promise<void> = Promise.resolve();

export function pushToActual(entries: ActualEntry[], config: ActualConfig): Promise<void> {
  if (entries.length === 0) return Promise.resolve();

  const push = previousPush.then(async () => {
    const api = await import('@actual-app/api');
    await api.init({
      dataDir: config.dataDir,
      serverURL: config.serverURL,
      password: config.password,
      verbose: false,
    });
    try {
      await api.downloadBudget(config.syncId);
      await api.sync();
      await applyActualEntries(entries, config, api);
      await api.sync();
    } finally {
      await api.shutdown();
    }
  });
  previousPush = push.catch(() => {});
  return push;
}

export async function applyActualEntries(
  entries: ActualEntry[],
  config: Pick<ActualConfig, 'accountId' | 'categoryIds'>,
  api: ActualApi,
): Promise<void> {
  if (entries.length === 0) return;

  const latest = new Map<string, ActualEntry>();
  for (const entry of entries) {
    const previous = latest.get(entry.id);
    if (
      !previous ||
      entry.revision > previous.revision ||
      (entry.revision === previous.revision && entry.confirmed)
    ) {
      latest.set(entry.id, entry);
    }
  }

  const accounts = await api.getAccounts();
  const account = accounts.find((candidate) => candidate.id === config.accountId);
  if (!account || account.closed || account.offbudget) {
    throw new Error('Actual requires an open on-budget account.');
  }

  const categoryFor = (name: string | null): string | null => {
    if (name && config.categoryIds && Object.hasOwn(config.categoryIds, name)) {
      return config.categoryIds[name] ?? null;
    }
    return null;
  };
  const rows = [...latest.values()].map((entry) => ({ entry, category: categoryFor(entry.category) }));
  if (rows.some(({ entry, category }) => !entry.deleted && category !== null)) {
    const categories = await api.getCategories();
    const categoryIds = new Set(
      categories.filter((category) => !category.is_income).map((category) => category.id),
    );
    if (
      rows.some(({ entry, category }) => !entry.deleted && category !== null && !categoryIds.has(category))
    ) {
      throw new Error('Actual category mapping must refer to visible spending categories.');
    }
  }

  const payees = rows.some(({ entry }) => !entry.deleted && entry.merchant) ? await api.getPayees() : [];
  const payeeIds = new Map(
    payees.filter((payee) => !payee.transfer_acct).map((payee) => [payee.name.toLowerCase(), payee.id]),
  );
  const read = async (id: string): Promise<ActualTransaction | undefined> => {
    const query = api.q('transactions').filter({ id }).options({ splits: 'all' }).select('*');
    const { data } = (await api.aqlQuery(query)) as { data: ActualTransaction[] };
    const transaction = data[0];
    if (
      transaction &&
      (transaction.account !== account.id ||
        transaction.is_parent ||
        transaction.is_child ||
        transaction.transfer_id)
    ) {
      throw new Error('Actual transaction conflicts with the selected account or uses a split or transfer.');
    }
    return transaction;
  };

  for (const { entry, category } of rows) {
    const id = `tap-to-budget:${entry.id}`;
    let transaction = await read(id);
    if (entry.deleted) {
      if (transaction) await api.deleteTransaction(id);
      continue;
    }

    const merchant = entry.merchant?.trim() || null;
    let payee: string | null = null;
    if (merchant) {
      const key = merchant.toLowerCase();
      payee = payeeIds.get(key) ?? (await api.createPayee({ name: merchant }));
      payeeIds.set(key, payee);
    }

    const fields: TransactionFields = {
      amount: -entry.amountMinor,
      category,
      cleared: entry.confirmed,
      date: stockholmDate.format(new Date(entry.occurredAt)),
      imported_payee: merchant,
      payee,
    };

    if (!transaction) {
      // Actual 26.12.0 preserves an explicit id and lets us revive our own tombstones.
      const addition = { ...fields, id, imported_id: id, tombstone: false };
      await api.addTransactions(account.id, [addition] as Parameters<typeof api.addTransactions>[1]);
      transaction = await read(id);
      if (!transaction) throw new Error('Actual transaction was not stored at its expected ID.');
    }

    if (
      Object.entries(fields).some(([key, value]) => transaction[key as keyof TransactionFields] !== value)
    ) {
      // The upstream declarations omit nulls that the API accepts to clear existing fields.
      await api.updateTransaction(id, fields as Parameters<typeof api.updateTransaction>[1]);
    }
  }
}
