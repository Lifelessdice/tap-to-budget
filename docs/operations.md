# Pairing, budgets and recovery

Run the following commands from `laptop` with Node.js 24.12 or newer. Store only synthetic data in shared folders, screenshots or issues.

## Start and unlock

1. Use `npm ci` on first checkout. Copy `example.json` outside the public repository and edit the copy. All money values are integer öre. Run `npm run budget -- init <path-to-copy>` once. The command creates a random pairing token and an empty SQLite database.
2. Optionally [set up Actual](actual.md) and start it before the sync server. The local queue persists if Actual is unavailable.
3. Start the dashboard with `npm start` and open [127.0.0.1:4786](http://127.0.0.1:4786). For one-time access run `npm run budget -- token` in another private terminal in `laptop/`, then use the token to unlock this tab. It stays in memory until lock or reload. The token also authorises phone sync. Never put it in a URL.
4. Stop foreground services with Ctrl+C. Restart them after a reboot. To opt into AI, follow the [sign-in guide](ai.md). The normal start command makes no AI requests.

The default home is `.local/budget` at the project root. Set `TTB_HOME` to use a different private directory. The SQLite database, configuration and pairing secret are ordinary local files. Protect the folder with OS permissions and device encryption. Git exclusions prevent accidental staging and do not encrypt files.

## Remember a browser

Choose one of these options on a personal device. Anyone using this browser profile can view the dashboard while access lasts. Reopen the same address in the same browser profile. The local address and the private HTTPS address have separate permissions.

- **On the laptop**, open **Pair from this laptop without a token**. Run the approval command shown in that tab from a terminal at the project root. Approve only the code displayed on your own local dashboard. Select **Remember this browser for 30 days** within two minutes. Each approval works once and replaces any previous pending approval.
- **With a pairing token**, check **Remember this browser for 30 days** before unlocking. Leave it unchecked on a shared computer.

Closing the tab or restarting the service preserves remembered access for up to 30 days from pairing. Clearing site data or using a private window can end it sooner. **Lock** clears the local browser identifier and displayed figures, and requests revocation from the server. Other remembered tabs at this address lock too. If the laptop cannot confirm revocation or a device is lost, run `npm run budget -- forget-browsers` from `laptop/` to revoke all remembered sessions and pending approvals. Previously displayed data on other devices disappears when they check the server again. The phone stays paired.

## Dashboard planning

Choose **Layout** to hide or show Spending pace, Highlights and the Purchase planner. Layout preferences contain only hidden panel names. Closing the planner clears its inputs. Use **Escape** inside the layout controls to close them.

Choose a category by tapping its chart slice or activating its row with Enter or Space. Select it again to return to the total. The ring covers positive net spending. Rows show zero spending and net credits as well. When a server lacks the category breakdown, only balances appear.

After unlocking, select a budget month to view spending and category balances. **Spending pace** compares net variable spending with an even pace through today. The current-month estimate starts on day three when net variable spending is positive and assumes the same pace for the rest of the month. Past months show the closing budget and future months show the plan.

Use **Plan a purchase** to enter a hypothetical amount, such as `75,00` SEK, and optionally choose a category. The preview shows the remaining budget, category balance where selected, and daily and weekly allowances. A current-month cash snapshot also supplies cash-adjusted figures when available. The preview stays in the browser tab and is never saved or sent. Use **Clear** to reset it. Unsynced phone purchases appear only after sync.

## Connect the phone

The laptop listens on loopback only. Confirm both devices are signed into your private Tailscale network and the laptop service is running. Use [Tailscale Serve](https://tailscale.com/docs/reference/tailscale-cli/serve) for private HTTPS. Keep Funnel disabled and do not expose Actual or the sync port to the internet.

In Windows PowerShell, inspect existing routes and local listeners first.

```powershell
tailscale serve status
tailscale serve status --json
Get-NetTCPConnection -State Listen -LocalPort 9443 -ErrorAction SilentlyContinue
```

Use 9443 only if it is free in both the Serve configuration and local listeners. Otherwise choose another free HTTPS port and substitute it throughout. Create the background mapping, then inspect its private HTTPS URL.

```powershell
tailscale serve --bg --https=9443 http://127.0.0.1:4786
tailscale serve status
```

Copy the HTTPS origin for this mapping from the status output, including the port and without a path. Test without a pairing token. The expected status is 401.

```powershell
$origin = Read-Host 'Private HTTPS origin'
curl.exe -s -o NUL -w "%{http_code}`n" "$origin/v1/summary"
```

To stop only this mapping, confirm it still points to the laptop service, then run the following and check the remaining routes.

```powershell
tailscale serve --bg --https=9443 http://127.0.0.1:4786 off
tailscale serve status
```

Leave the mapping running while syncing the phone. If it was stopped for testing, recreate it after checking the port is still free.

Enter the private HTTPS origin and token in the app. Run **Sync now** first. Empty phone settings receive this month's limits. Existing phone values take precedence. Check the same totals on both devices. Only grant Android notification access after reviewing the selected sources and running the [synthetic walkthrough](../android/README.md). Android grants broad access. The app separately checks the selected package before reading notification text.

## Budget and reconciliation

- The monthly total equals the sum of fixed, groceries, fun, household, miscellaneous and buffer. The phone's spendable allowance starts at total minus fixed. The optional `cash` object has `available`, `obligations`, `protected` in öre and an `asOf` timestamp with timezone. Refresh snapshots when obligations change. No live bank balance is inferred.
- For one month, run `npm run budget -- budget 2027-01 <plan-file>`. For later months edit the private `budget.json` and restart. View a snapshot with `npm run budget -- summary 2027-01`. Keep existing phone settings consistent when changing a plan.
- Prepare a private UTF-8 semicolon CSV with a stable unique reference per bank entry. A debit is negative in the statement. Use a positive amount for a credit. This is a normalised format. Do not assume a raw bank export has the same fields.

```csv
reference;date;merchant;amount
demo-001;2027-01-19;MARKET 042;-75,00
```

Run `npm run budget -- import <statement-file>`. Only unambiguous same-date, merchant and amount matches confirm automatically. The command never adds an unmatched bank row to spending. Review unmatched records with `npm run budget -- review` in a private terminal. Add a missing purchase on the phone and sync, then repeat the import or run `npm run budget -- confirm <reference> <purchase-id>`. Reusing the same bank reference with changed values fails.

For a laptop-only split use `npm run budget -- split <purchase-id> <parts-file>` with an array such as `[{"category":"groceries","amountMinor":6500},{"category":"household","amountMinor":1000}]`. The values must total the purchase. A later phone revision replaces the split. Do not use local splits with an Actual mirror. The adapter pauses when a live split is present. After offline reconciliation, restart the service to mirror changes.

## Backup and restore

Use `npm run budget -- export <new-private-file>` for an unencrypted JSON copy of active transactions. The export is sensitive.

For an encrypted queue backup, supply a strong passphrase of at least 16 characters through `TTB_BACKUP_KEY` for this process only. Avoid entering secrets in command history. Run `npm run budget -- backup <new-private-file.ttb>`, then remove the environment variable. The backup uses scrypt and AES-256-GCM. It includes the sync database, local budget snapshots and reconciliation state. It excludes the phone, server data directory and credentials.

To test recovery, choose a new empty `TTB_HOME` and use the same key with `npm run budget -- restore <file.ttb>`. Compare the restored summary with the original. The command checks SQLite integrity, refuses an overwrite and generates a fresh pairing token. Reconnect optional services separately. Keep independent Actual backups. Unsynced phone changes are absent from laptop backups.
