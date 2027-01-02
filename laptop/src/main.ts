import { randomBytes, randomUUID } from 'node:crypto';
import { backup } from 'node:sqlite';
import { mkdirSync, existsSync, readFileSync, writeFileSync, rmSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { check, dateKey, validatePlan, InputError } from './budget.ts';
import { Store } from './store.ts';
import { seal, restore } from './backup.ts';
import { createSyncServer } from './server.ts';
import { approveBrowser, forgetDashboards } from './dashboard-sessions.ts';
import { diagnose, signIn, worker } from './worker.ts';

const home = resolve(process.env.TTB_HOME || join(import.meta.dirname, '../../.local/budget'));
const dbPath = join(home, 'queue.sqlite');
const tokenPath = join(home, 'pairing-token');
const planPath = join(home, 'budget.json');
const [, , command = 'help', ...args] = process.argv;
const read = (p: string) => readFileSync(p, 'utf8').replace(/^\uFEFF/, '');
const planFrom = (p: string) => validatePlan(JSON.parse(read(p)));
const create = (p: string, data: Buffer | string) => writeFileSync(p, data, { flag: 'wx', mode: 0o600 });

async function main() {
  if (command === 'help') {
    console.log(
      'init <budget.json> | token | approve-browser <code> | forget-browsers | serve [--ai] | summary [YYYY-MM] | budget <YYYY-MM> <file> | import <csv> | review | confirm <reference> <id> | split <id> <parts.json> | push | export <file> | backup <file> | restore <file>',
    );
    return;
  }
  if (command === 'init') {
    check(args[0], 'Specify a local budget file');
    const plan = planFrom(args[0]);
    mkdirSync(home, { recursive: true, mode: 0o700 });
    check(![tokenPath, planPath, dbPath].some(existsSync), 'Already initialised. Use a separate TTB_HOME.');
    create(planPath, JSON.stringify(plan, null, 2));
    create(tokenPath, randomBytes(32).toString('hex'));
    const store = new Store(dbPath);
    store.remember(dateKey(new Date()).slice(0, 7), plan);
    store.close();
    console.log('Created a private budget with no purchases. Use token in a private terminal to pair.');
    return;
  }
  if (command === 'restore') {
    check(args[0], 'Specify an encrypted backup');
    mkdirSync(home, { recursive: true, mode: 0o700 });
    check(![tokenPath, planPath, dbPath].some(existsSync), 'Use a new empty TTB_HOME to restore');
    restore(args[0], dbPath, process.env.TTB_BACKUP_KEY ?? '');
    const store = new Store(dbPath);
    try {
      const row = store.db.prepare('SELECT body FROM budgets ORDER BY month DESC LIMIT 1').get();
      check(row, 'No budget in backup');
      create(planPath, JSON.stringify(validatePlan(JSON.parse(String(row.body))), null, 2));
      create(tokenPath, randomBytes(32).toString('hex'));
    } finally {
      store.close();
    }
    console.log(
      'Restored the local queue and budget snapshots. Pair again and reconnect optional integrations.',
    );
    return;
  }
  check(existsSync(dbPath) && existsSync(planPath), 'Initialise a budget first');
  if (command === 'token') {
    check(process.stdout.isTTY, 'Show the pairing token only in a private interactive terminal');
    console.log(read(tokenPath).trim());
    return;
  }
  const plan = planFrom(planPath);
  const store = new Store(dbPath);
  let serving = false;
  try {
    switch (command) {
      case 'serve': {
        let session: Awaited<ReturnType<typeof signIn>> | undefined;
        if (args.includes('--ai')) {
          try {
            session = await signIn(home);
          } catch {
            console.warn('Sign-in unavailable. Continuing with local rules and private sync only.');
          }
        }
        const ai = session?.invoke;
        const run = worker(store, home, ai);
        const server = createSyncServer(store, plan, read(tokenPath).trim(), run);
        const port = Number(process.env.TTB_PORT ?? 4786);
        check(Number.isInteger(port) && port > 1023 && port < 65536, 'Invalid port');
        await new Promise<void>((ok, fail) => {
          server.once('error', fail);
          server.listen(port, '127.0.0.1', ok);
        });
        serving = true;
        console.log('Tap to Budget on http://127.0.0.1:' + port + ' · AI ' + (ai ? 'enabled' : 'off'));
        run();
        const interval = setInterval(() => {
          if (store.unknownNames().length && ai) run();
        }, 15 * 60_000);
        interval.unref();
        const stop = () => {
          clearInterval(interval);
          server.close(async () => {
            if (session) await session.disconnect().catch(() => false);
            store.close();
            process.exit(0);
          });
        };
        process.once('SIGINT', stop);
        process.once('SIGTERM', stop);
        break;
      }
      case 'approve-browser':
        approveBrowser(store, args[0]);
        console.log('Approved one local dashboard. Finish pairing in the requesting tab within two minutes.');
        break;
      case 'forget-browsers':
        forgetDashboards(store);
        console.log('Remembered dashboard sessions revoked. Phone pairing unchanged.');
        break;
      case 'summary':
        console.log(JSON.stringify(store.month(plan, new Date(), args[0]), null, 2));
        break;
      case 'budget':
        store.setBudget(args[0], planFrom(args[1]));
        break;
      case 'import':
        console.log(store.importStatement(read(args[0])));
        break;
      case 'review': {
        check(process.stdout.isTTY, 'Use a private interactive terminal');
        console.table(store.review());
        console.table(diagnose(store).map(({ merchant, reason }) => ({ merchant, reason })));
        console.table(
          store
            .entries()
            .filter((e) => !e.deleted && !e.confirmed)
            .map(({ id, merchant, occurredAt, amountMinor }) => ({ id, merchant, occurredAt, amountMinor })),
        );
        break;
      }
      case 'confirm':
        store.confirm(args[0], args[1]);
        break;
      case 'split':
        store.split(args[0], JSON.parse(read(args[1])));
        break;
      case 'push': {
        const entries = store.entries();
        check(!entries.some((e) => !e.deleted && e.parts), 'Review local splits before pushing to Actual');
        const { pushToActual } = await import('./actual.ts');
        await pushToActual(entries, JSON.parse(read(join(home, 'actual.json'))));
        console.log('Actual sync completed');
        break;
      }
      case 'export':
        create(
          args[0],
          JSON.stringify(
            store.entries().filter((e) => !e.deleted),
            null,
            2,
          ),
        );
        break;
      case 'backup': {
        check(args[0], 'Specify a new backup file');
        const temp = join(home, randomUUID() + '.sqlite');
        try {
          await backup(store.db, temp);
          create(args[0], seal(readFileSync(temp), process.env.TTB_BACKUP_KEY ?? ''));
        } finally {
          rmSync(temp, { force: true });
        }
        break;
      }
      default:
        throw new InputError('Unknown command. Run help for available commands.');
    }
  } finally {
    if (!serving) store.close();
  }
}
main().catch((e) => {
  console.error(
    e instanceof InputError
      ? e.message
      : 'Operation failed. Check local configuration, files, permissions and service availability.',
  );
  process.exitCode = 1;
});
