# Tap to Budget

**Track a purchase on Android while the laptop is offline.**

Tap to Budget captures supported payment alerts, calculates monthly allowances on the phone and reconciles purchases through a private laptop service. It can mirror entries to [Actual Budget](https://github.com/actualbudget/actual).

**Developer preview.** The Android companion and laptop service have synthetic tests. Real Swedish Google Wallet notifications and on-device background sync still need verification.

## Try it locally

Use Node.js 24.12 or newer. The example budget is synthetic. Run these commands from a fresh checkout.

```sh
cd laptop
npm ci
npm run budget -- init example.json
npm run budget -- token
npm start
```

Open [the local dashboard](http://127.0.0.1:4786) and enter the token from the private terminal. Keep it secret. Initialisation refuses to replace an existing budget.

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
- [Architecture and reuse decisions](docs/architecture.md)
- [Candidate comparison](docs/research.md)
- [Sync protocol](docs/sync.md)
- [Current status and next checks](STATUS.md)
- [Contributor guidance](AGENTS.md)

Keep the public repository free of personal data. Use invented merchants, fictional balances and simulated notifications in every example, issue and test.
