import { spawn } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, writeFileSync, unlinkSync } from 'node:fs';
import { createServer } from 'node:net';
import { join, resolve } from 'node:path';
import { setTimeout as wait } from 'node:timers/promises';
import { check, InputError, categories } from './budget.ts';

const home = resolve(process.env.TTB_HOME || join(import.meta.dirname, '../../.local/budget'));
const path = join(home, 'actual.json');
const root = join(home, 'actual-server');
const dataDir = join(home, 'actual-cache');
const port = Number(process.env.TTB_ACTUAL_PORT ?? 5006);
const serverURL = 'http://127.0.0.1:' + port;
const command = process.argv[2] ?? 'serve';

async function initialise(password: string) {
  const resp = await fetch(serverURL + '/account/bootstrap', {
    method: 'POST',
    redirect: 'error',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ password }),
  });
  check(resp.status === 200, 'Could not initialise a fresh server');
  const api = await import('@actual-app/api');
  await api.init({ dataDir, serverURL, password, verbose: false });
  try {
    await api.runImport('Tap to Budget', async () => {});
    const accountId = await api.createAccount({ name: 'Phone payments' });
    const group_id = await api.createCategoryGroup({ name: 'Phone categories' });
    const categoryIds: Record<string, string> = {};
    for (const name of categories)
      categoryIds[name] = await api.createCategory({ name: name[0].toUpperCase() + name.slice(1), group_id });
    await api.sync();
    const syncId = (await api.getBudgets()).find((b) => b.groupId)?.groupId;
    check(syncId, 'Budget did not synchronise');
    const config = JSON.stringify({ dataDir, serverURL, password, accountId, syncId, categoryIds }, null, 2);
    writeFileSync(path, config, { flag: 'wx', mode: 0o600 });
  } finally {
    await api.shutdown();
  }
}

async function main() {
  check(Number.isInteger(port) && port > 1023 && port < 65536, 'Invalid local port');
  check(existsSync(join(home, 'queue.sqlite')), 'Initialise the private budget first');
  if (command === 'password') {
    check(process.stdout.isTTY, 'Show the password in a private interactive terminal only');
    console.log(JSON.parse(readFileSync(path, 'utf8')).password);
    return;
  }
  check(command === 'serve' || command === 'init', 'Expected init, serve or password');
  const first = command === 'init';
  if (first) check(![path, root, dataDir].some(existsSync), 'Will not replace an existing installation');
  else
    check(
      existsSync(path) && existsSync(root) && JSON.parse(readFileSync(path, 'utf8')).serverURL === serverURL,
      'Check local Actual configuration and port',
    );
  const probe = createServer();
  await new Promise<void>((ok, fail) => {
    probe.once('error', fail);
    probe.listen(port, '127.0.0.1', () => probe.close(() => ok()));
  });
  if (first) {
    mkdirSync(root, { mode: 0o700 });
    mkdirSync(dataDir, { mode: 0o700 });
  }
  const script = join(import.meta.dirname, '../node_modules/@actual-app/sync-server/build/app.js');
  const env: NodeJS.ProcessEnv = { ...process.env };
  for (const name in env) if (/^(ACTUAL_|TTB_)/i.test(name)) delete env[name];
  Object.assign(env, { ACTUAL_HOSTNAME: '127.0.0.1', ACTUAL_PORT: String(port), ACTUAL_DATA_DIR: root });
  const child = spawn(process.execPath, [script], { cwd: root, env, stdio: 'ignore', windowsHide: true });
  let exited = false;
  const ended = new Promise<void>((ok) =>
    child.on('exit', () => {
      exited = true;
      ok();
    }),
  );
  const stop = () => {
    child.kill();
  };
  process.once('SIGINT', stop);
  process.once('SIGTERM', stop);
  try {
    let ready = false;
    for (let i = 0; i < 80 && !exited; i++) {
      await wait(150);
      try {
        const response = await fetch(serverURL + '/account/needs-bootstrap', {
          redirect: 'error',
          signal: AbortSignal.timeout(1000),
        });
        if (response.ok) {
          ready = true;
          break;
        }
      } catch {}
    }
    check(ready && !exited, 'Could not start Actual on loopback');
    if (first) {
      const password = randomBytes(32).toString('base64url');
      writeFileSync(join(root, 'initial-secret'), password, { mode: 0o600, flag: 'wx' });
      await initialise(password);
      unlinkSync(join(root, 'initial-secret'));
      console.log('Created an empty Actual budget and dedicated payment account.');
    } else {
      console.log('Actual is running at ' + serverURL);
      await ended;
    }
  } finally {
    if (!exited) {
      child.kill();
      await ended;
    }
  }
}
main().catch((e) => {
  console.error(
    e instanceof InputError ? e.message : 'Check local Actual installation, permissions and port.',
  );
  process.exitCode = 1;
});
