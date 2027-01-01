# Optional Actual Budget mirror

The laptop can mirror its reconciled ledger to one on-budget Actual account. Start with a dedicated synthetic budget and account. The phone and laptop keep working with Actual disabled.

## Local Node.js setup

After initialising the laptop budget, run `npm run actual -- init` from `laptop` once. This creates an empty, dedicated account and category group in a new Actual instance using the pinned upstream server package. It generates a local password. No bank connection is made and no starting balance is assumed.

Run `npm run actual -- password` in a private terminal to retrieve the password. Use `npm run actual` to start the server on [127.0.0.1:5006](http://127.0.0.1:5006). Run `npm start` in a second terminal. Both processes are foreground services. For a different port, set `TTB_ACTUAL_PORT` consistently at setup and launch.

The generated `actual.json` contains the server password and a private cache path. Restrict the budget folder to your Windows account. The server data directory, credentials and sync queue stay on the laptop. Avoid mixing unrelated transactions into the mirrored account.

## Alternative Docker setup

Use this option with a separate budget home if you have already set up the Node.js instance. Only one server may use the same port.

1. From the repository root, run `docker compose -f infrastructure/compose.yaml up -d` with Docker running. Open [the local Actual web app](http://localhost:5006), set a server password and create a budget and an open on-budget account. The Compose file uses a named volume for `/data` and publishes port 5006 on IPv4 loopback. `docker compose -f infrastructure/compose.yaml down` stops the service and keeps the volume. Keep backups of the budget in private encrypted storage.
2. In Actual, copy the budget's Sync ID from Advanced Settings. Open the account and copy its ID from the end of the account URL. To map categories, use the IDs returned by Actual's `getCategories()` API for your budget. [Actual API reference](https://actualbudget.org/docs/api/reference/)
3. Save `actual.json` in the laptop's private `TTB_HOME` directory, which defaults to `.local/budget` at the repository root. Replace the example values with your private configuration. Use a private absolute path for `dataDir`, since it holds a cached copy of the budget, and restrict access to the directory and configuration file to your local user.

```json
{
  "dataDir": "C:/example/private/actual-cache",
  "serverURL": "http://127.0.0.1:5006",
  "password": "<Actual server password>",
  "syncId": "<budget Sync ID>",
  "accountId": "<on-budget account ID>",
  "categoryIds": { "groceries": "<Actual category ID>" }
}
```

`categoryIds` is optional. Categories with no mapping appear uncategorised in Actual. When present, each mapped category must be a visible spending category. The adapter supports the Actual server password. Support for a separate end-to-end encryption passphrase would require an additional configuration field.

From `laptop`, run `npm run budget -- push` to mirror the current local ledger. When `actual.json` is present, `npm run start` also mirrors on startup and after phone sync. Use one process with this cache at a time and stop the laptop server before running a manual push. Delete the private configuration file to disable mirroring. For remote access, keep the service bound to loopback and use an authenticated private HTTPS endpoint.

## What gets mirrored

- A purchase becomes an Actual outflow in öre on its Stockholm calendar date. A refund reverses the sign. Statement confirmation marks the existing row cleared. Merchant and category corrections update the same row. A deletion removes that row on the next successful push.
- Each capture ID owns one namespaced Actual row ID. Two equal purchases with distinct capture IDs remain separate. The laptop owns the fields it mirrors. Apply budget corrections and reconcile statement files on the laptop so a replay uses its latest snapshot. Use an Actual account without rules that generate splits or transfers for mirror entries. An active split in the laptop ledger blocks the push until reviewed.
- After an interruption, rerun the push with the current laptop ledger. A committed transaction with the same row ID is read and updated in place. The sync step runs before and after the writes.

## Reuse and verification

The adapter uses the published MIT-licensed `@actual-app/api` 26.12.0 package and the official Actual Docker image pinned to the 26.12.0 multi-platform digest. The adapter relies on this version preserving the supplied ID in `addTransactions`. The repository includes no copied Actual source. [Actual repository and licence](https://github.com/actualbudget/actual/tree/v26.12.0) · [Actual Docker reference](https://actualbudget.org/docs/install/docker/)

`node --test test/actual.test.ts` from `laptop` exercises a simulated failure after a committed write and a synthetic local budget through the real API. The real API test covers duplicate replay, two equal purchases, in-place corrections, clearing a category and payee, statement confirmation and repeated deletion. `docker compose -f infrastructure/compose.yaml config` verifies the Compose definition. Startup, authenticated sync to the container and recovery from server-volume backup still need a running Docker daemon and a synthetic budget.
