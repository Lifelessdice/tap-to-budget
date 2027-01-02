# Finance roadmap

This is a planned backlog. [Product scope](product.md), [architecture](architecture.md) and [status](../STATUS.md) define current behaviour and evidence. Keep capture and budgeting usable offline, with private sync and explicit consent. No new accounts, credentials or integrations are planned here.

## Starting point

The current direction includes manual categories and merchant rules, local search, system themes, monthly planning, spending pace and a net category chart. Verify each against the checks in STATUS before expanding scope.

## Priorities and acceptance

1. **Device and sync reliability.** Verify installation updates, notification permissions, selected-source delivery, reboot and interrupted sync on a consenting device. Compare synthetic or consented transactions with a statement. Demonstrate retry without duplicates and recovery from an encrypted backup. Preserve a compatible rollback and document data compatibility before release.
2. **Ledger parity.** Define ownership and revision handling for splits, corrections, refunds and deletions across phone and laptop. Test a split that sums to the original amount, a conflicting edit and repeated sync. Preserve totals and manual choices through retries and restore.
3. **Accounts and savings goals.** First map account ownership, transfers, protected savings and goal balances using synthetic examples. Test that transfers do not count as spending or income and goal allocations cannot double-count available cash. Defer account connections.
4. **Recurring commitments.** Plan editable schedules and distinguish expected bills from paid entries. Test month boundaries, skipped occurrences and matching a payment without reserving or deducting twice.
5. **Cash-flow forecasts.** Model dated expected inflows and commitments separately from observed balances. Show snapshot age and uncertainty. Test a low-cash interval despite positive monthly budget headroom.
6. **Historical analytics.** Define comparable periods and net spending treatment before adding charts. Test refunds, missing months and category changes against ledger totals.
7. **Dashboard preferences and keyboard access.** Extend the existing show and hide options with user-defined panel order. Test keyboard reordering, focus restoration, readable themes and saved preferences stored locally without financial data.
8. **Offline web access.** Evaluate an installable web app only after defining a privacy-safe cache policy. Cache static assets only by default, keep tokens and financial responses out of persistent caches, and test lock, logout and offline behaviour before enabling it.

## Discovery and boundaries

Use synthetic walkthroughs to check whether users can find spending, purchases, plans and settings. Validate labels and navigation before adding screens. Record trade-offs and measured results in STATUS or a decision document. AI remains optional and opt-in under the architecture's restricted request boundary. Forecasts and future features remain proposals until implemented and tested.
