# Tap to Budget

**Track a purchase on Android while the laptop is offline.**

Tap to Budget captures supported payment alerts, calculates monthly allowances on the phone and reconciles purchases through a private laptop service. It can mirror entries to [Actual Budget](https://github.com/actualbudget/actual).

**Developer preview.** The Android companion and laptop service have synthetic tests. Real Swedish Google Wallet notifications and on-device background sync still need verification.

| Monthly budget | Search purchases | Quick entry |
| --- | --- | --- |
| ![Budget overview](docs/screenshots/budget.png) | ![Search and review](docs/screenshots/purchases-dark.png) | ![Manual purchase](docs/screenshots/add-purchase.png) |

These Android views use synthetic purchases. On the phone, tap **+** to record a purchase, choose a category or apply an existing rule automatically. Search by merchant or category in **Purchases**. On the [desktop dashboard](docs/screenshots/dashboard-dark.png), select a category to inspect net spending, adjust the layout or preview how a purchase would affect the budget without saving it.

On Android, open **Tap to Budget → Settings → Preview sample purchase** to try categorisation without spending. **Test notification capture** checks a local Android alert and reports the result in Settings. Both checks leave the purchase history and sync queue untouched. See the [Android walkthrough](android/README.md#test-capture-without-a-purchase) for permissions and device checks.

## Test the API in a browser

With Node.js 24.12 or newer, run `npm ci` and `npm run lab` in `laptop/`. Open the [API lab](http://127.0.0.1:4787/) in two windows. Tap **Pay 75 kr** in one and watch the other update. **Assign groceries** should leave 925 SEK overall and 325 SEK for groceries. **Retry last sync** should keep the purchase count at one. The log shows the HTTP status and elapsed time for each sync and summary request on the laptop.

The lab runs the same API handlers against a separate, in-memory SQLite database with the example plan. All viewers share one demo. **Reset demo** or restarting the process clears it. The lab only accepts preset actions and has no connection to a personal budget, Actual or ChatGPT. To try it on a phone, share the loopback port privately with [Tailscale Serve](https://tailscale.com/docs/features/tailscale-serve). Keep it off the public internet. Android notification capture and offline behaviour still require a device test.

## Try it locally

Use Node.js 24.12 or newer. The example budget is synthetic. Run these commands from a fresh checkout.

```sh
cd laptop
npm ci
npm run budget -- init example.json
npm run budget -- token
npm start
```

Open [the local dashboard](http://127.0.0.1:4786). On a personal laptop, **Pair from this laptop without a token** lets you approve that browser from a second terminal. You can also enter the private pairing token for one tab or select **Remember this browser for 30 days**. **Lock** forgets that browser. See [access and revocation](docs/operations.md#remember-a-browser). Initialisation refuses to replace an existing budget.

[Android build and phone walkthrough](android/README.md) · [Pairing, budgets and recovery](docs/operations.md) · [Actual setup](docs/actual.md) · [ChatGPT setup](docs/ai.md)

## One purchase, one deduction

Suppose a shop charges **75 SEK** while the laptop is off. The phone recognises the amount, but the shop is new. The example uses synthetic figures after fixed bills have been reserved.

| Event | Overall remaining | Groceries remaining | Awaiting a category |
| --- | ---: | ---: | ---: |
| Before purchase | 1,000 SEK | 400 SEK | 0 SEK |
| Payment captured | 925 SEK | 400 SEK | 75 SEK |
| Choose Groceries on the phone | 925 SEK | 325 SEK | 0 SEK |
| Statement confirms the payment | 925 SEK | 325 SEK | 0 SEK |

Choose **Remember this merchant** to apply the same rule on the next visit, even offline. A later suggestion cannot override a manual correction.

## Design priorities

- **Offline capture.** Persist a provisional purchase, update spending allowances and survive a restart without a connection to the laptop.
- **Private reconciliation.** Match alerts to statement rows, keep distinct purchases separate and surface uncertain matches for review.
- **Local control.** Store corrections on the phone. Optional AI assistance during sync may suggest merchant aliases. Ordinary budgeting must work with AI disabled.
- **Small integration surface.** Reuse existing Android and budgeting tools. A future dashboard can consume a read-only monthly summary without direct access to the ledger.

## Project documents

- [Product scope and acceptance tests](docs/product.md)
- [Design system and visual baselines](DESIGN.md)
- [Prioritised roadmap](docs/roadmap.md)
- [Architecture and reuse decisions](docs/architecture.md)
- [Candidate comparison](docs/research.md)
- [Sync protocol](docs/sync.md)
- [Current status and next checks](STATUS.md)
- [Contributor guidance](AGENTS.md)

Keep the public repository free of personal data. Use invented merchants, fictional balances and simulated notifications in every example, issue and test.
