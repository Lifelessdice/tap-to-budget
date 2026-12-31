# Tap to Budget

**An Android purchase should update the budget before the laptop comes back online.**

Tap to Budget is a project for capturing supported contactless payment alerts, keeping monthly spending allowances on the phone and reconciling purchases with a privately hosted [Actual Budget](https://github.com/actualbudget/actual) ledger.

**Project stage** · Design and feasibility review. No installable app yet. Swedish Google Wallet alerts still need testing on a physical device.

## One purchase, one deduction

Suppose a shop charges **75 SEK** while the laptop is off. The phone recognises the amount, but the shop is new. The example uses synthetic figures after fixed bills have been reserved.

| Event | Overall remaining | Groceries remaining | Awaiting a category |
| --- | ---: | ---: | ---: |
| Before purchase | 1,000 SEK | 400 SEK | 0 SEK |
| Payment captured | 925 SEK | 400 SEK | 75 SEK |
| Choose Groceries on the phone | 925 SEK | 325 SEK | 0 SEK |
| Statement confirms the payment | 925 SEK | 325 SEK | 0 SEK |

The next visit should use the saved merchant rule, even offline. A later suggestion cannot override a manual correction.

## Design priorities

- **Offline capture.** Persist a provisional purchase, update spending allowances and survive a restart without a connection to the laptop.
- **Private reconciliation.** Match alerts to statement rows, keep distinct purchases separate and surface uncertain matches for review.
- **Local control.** Store corrections on the phone. Optional AI assistance during sync may suggest merchant aliases. Ordinary budgeting must work with AI disabled.
- **Small integration surface.** Reuse existing Android and budgeting tools. A future dashboard can consume a read-only monthly summary without direct access to the ledger.

## Project documents

- [Product scope and acceptance tests](docs/product.md)
- [Architecture and reuse decisions](docs/architecture.md)
- [Current status and next checks](STATUS.md)
- [Contributor guidance](AGENTS.md)

Keep the public repository free of personal data. Use invented merchants, fictional balances and simulated notifications in every example, issue and test.
