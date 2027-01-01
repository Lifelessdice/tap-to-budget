import { sanitizeMerchant, suggest, connectChatGPT } from './ai.ts';
import { readFileSync, writeFileSync, existsSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import { createInterface } from 'node:readline/promises';
import { join } from 'node:path';
import type { Store } from './store.ts';
import { check, merchantKey } from './budget.ts';

export async function signIn(folder: string) {
  const hostFile = join(folder, 'host-id');
  if (!existsSync(hostFile)) writeFileSync(hostFile, 'urn:uuid:' + randomUUID(), { flag: 'wx', mode: 0o600 });
  const sessionFile = join(folder, 'registration.json');
  const session = await connectChatGPT({
    hostId: readFileSync(hostFile, 'utf8').trim(),
    registration: existsSync(sessionFile) ? JSON.parse(readFileSync(sessionFile, 'utf8')) : undefined,
    openBrowser(url) {
      console.log('Open this sign-in link privately on this laptop. Do not share it.\n' + url);
    },
  });
  writeFileSync(sessionFile, JSON.stringify(session.registration), { mode: 0o600 });
  const models = await session.models();
  const prompt = createInterface({ input: process.stdin, output: process.stdout });
  try {
    console.log('Available models:', models.map((m) => m.slug).join(', '));
    const selected = (
      await prompt.question(
        'Check the app usage cap is below 100% to exclude credits. Enter the included model slug to enable suggestions: ',
      )
    ).trim();
    check(
      models.some((m) => m.slug === selected),
      'Choose an available model',
    );
    return {
      invoke: async (names: string[]) => suggest(names, await session.accessToken(), selected),
      disconnect: session.disconnect,
    };
  } finally {
    prompt.close();
  }
}

export type Matcher = (names: string[]) => Promise<{ merchant: string; category: string }[]>;
// Look for branch suffixes locally. Expose only exact candidate names to the phone.
// A correction can be a one-off choice, so never promote these to active rules.
export function diagnose(store: Store) {
  const entries = store.entries().filter((e) => !e.deleted && e.source !== 'manual' && e.amountMinor > 0);
  const result = [];
  for (const original of store.unknownNames()) {
    const name = sanitizeMerchant(original);
    if (!name) continue;
    const same = entries.filter(
      (e) => e.merchant && merchantKey(sanitizeMerchant(e.merchant)) === merchantKey(name),
    );
    const choices = new Set(same.map((e) => e.category).filter((c) => c !== null));
    const exact = same.some((e) => merchantKey(e.merchant) === merchantKey(original) && e.category !== null);
    const reason =
      choices.size > 1
        ? 'conflicting choices'
        : exact
          ? 'user classified'
          : choices.size
            ? 'different branch suffix'
            : 'no local match';
    const category = choices.size === 1 ? [...choices][0] : null;
    result.push({ merchant: original, name, reason, category });
  }
  return result;
}
export function localHints(store: Store) {
  return store.saveHints(
    diagnose(store).flatMap((d) =>
      d.reason === 'different branch suffix' && d.category && d.category !== 'fixed'
        ? [{ merchant: d.merchant, category: d.category }]
        : [],
    ),
  );
}
export async function match(store: Store, invoke: Matcher) {
  const byName = new Map<string, string | null>();
  const diagnostics = diagnose(store);
  for (const { merchant: original, name, reason } of diagnostics) {
    if (reason === 'conflicting choices') continue;
    const key = merchantKey(name);
    // Never infer one rule for different descriptors collapsed by sanitisation.
    byName.set(key, byName.has(key) ? null : original);
  }
  const names = [...byName]
    .filter(([, original]) => original !== null)
    .map(([name]) => name)
    .slice(0, 20);
  if (!names.length) return 0;
  const hints = await invoke(names);
  return store.saveHints(
    hints.flatMap(({ merchant, category }) => {
      const original = byName.get(merchantKey(merchant));
      const local = diagnostics.find((d) => d.merchant === original);
      if (local?.category === 'fixed') return [];
      return original && names.includes(merchantKey(merchant))
        ? [{ merchant: original, category: local?.category ?? category }]
        : [];
    }),
  );
}

export function worker(store: Store, folder: string, ai?: Matcher) {
  let active = false,
    dirty = false;
  let cooldown = 0;
  const config = join(folder, 'actual.json');
  async function drain() {
    if (active) return;
    active = true;
    try {
      while (dirty) {
        dirty = false;
        localHints(store);
        if (ai && Date.now() >= cooldown) {
          cooldown = Date.now() + 60_000;
          try {
            await match(store, ai);
          } catch {
            console.warn('AI unavailable. Manual review remains available.');
          }
        }
        if (existsSync(config)) {
          try {
            const entries = store.entries();
            check(!entries.some((e) => !e.deleted && e.parts), 'Review local splits before Actual export');
            const { pushToActual } = await import('./actual.ts');
            await pushToActual(entries, JSON.parse(readFileSync(config, 'utf8').replace(/^\uFEFF/, '')));
          } catch {
            console.warn(
              'Actual sync incomplete. Check private configuration and local splits. Retry with push.',
            );
          }
        }
      }
    } finally {
      active = false;
    }
  }
  return () => {
    dirty = true;
    void drain().catch(() => console.warn('Matching unavailable. Check local storage.'));
  };
}
