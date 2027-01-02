# Tap to Budget design system

This file governs every Android and dashboard change. It works alongside [product scope](docs/product.md), [architecture](docs/architecture.md) and [privacy rules](AGENTS.md). Record any intentional change here in the same pull request as its implementation and tests.

## The first question

**How much can I still spend this month?** Lead with the selected month and **Left to spend**. Put daily and seven-day allowances together. Show incomplete purchases before routine details. Keep cash availability, monthly budget and estimated spending distinct.

| Budget | Purchases | Manual entry |
| --- | --- | --- |
| ![Monthly allowance and category limits](docs/screenshots/budget.png) | ![Search and review in dark appearance](docs/screenshots/purchases-dark.png) | ![Purchase form and category picker](docs/screenshots/add-purchase.png) |

[Desktop in dark appearance](docs/screenshots/dashboard-dark.png) · [Desktop in light appearance](docs/screenshots/dashboard-light.png) · [Narrow web layout](docs/screenshots/dashboard-mobile.png). All examples use synthetic data. Android examples render app views on API 35. The examples demonstrate different budgets.

[Dark budget](docs/screenshots/budget-dark.png) · [Light purchase history](docs/screenshots/purchases.png) · [Settings with simulated notification access](docs/screenshots/settings-dark.png)

[Browser pairing on a narrow screen](docs/screenshots/pair-light.png) · [Desktop pairing in dark mode](docs/screenshots/pair-dark.png)

## Required behaviour

1. Use integer öre for calculations and the Stockholm calendar for dates. Display Swedish grouping, a decimal comma, two decimal places and the currency, for example **1 234,50 kr**. Keep minus signs visible. Use tabular figures and right-align comparable values.
2. A purchase with a known amount reduces the overall allowance immediately. Categorising it moves the amount within the breakdown. Never deduct it a second time. A missing amount stays in review. A fixed bill consumes its reservation first.
3. Explain which month, source and basis a figure uses. Label estimates, stale data and unavailable cash. An absent snapshot must never appear as zero cash. Keep the phone usable while disconnected. Show sync recency on the dashboard.
4. Preserve human decisions. Saving a category once and remembering a specific merchant are separate choices. State the effect before deleting. Testing capture and previewing a hypothetical purchase must leave the ledger untouched.
5. Show only working destinations. Place planned capabilities in the [roadmap](docs/roadmap.md). A mock account, trend, income, sync status or transaction must never appear in a live view.

## Layout and interaction

- **Android** uses a single column with an inset-aware bottom dock. Budget and Purchases flank a central add action. The gear opens Settings. Back returns to the previous destination. Keep native actions at least 48 dp high. Use a labelled search field, review group, categorised list and tappable details. Put rare or destructive actions in details.
- **Desktop** uses a centered working area up to 1,040 px. Pair budget with spending pace and planning with category analysis. A Layout control can hide optional panels. Retain the core budget, cash caveats, sync status and lock. Store only panel identifiers as display preferences.
- **Browser access** defaults to one tab. Show the 30-day duration, shared-profile warning and effect of Lock before the user opts in. Keep the laptop approval command collapsed on local connections and omit it on remote connections. A remembered browser opens the summary directly. Never display financial data while authentication is pending.
- **Narrow web** stacks the panels at 720 px and below. Keep control labels visible and targets at least 44 CSS px. Reflow at 360 px. Never clip monetary values. Preserve keyboard focus after refresh and on closing a panel.
- **Grouping** uses a 4-unit spacing rhythm with 8–12 units between related controls and 16–24 between sections. Use one surface for related rows, restrained dividers, 12–14 unit control radii and 18–22 unit panel radii. Use thin, consistent line icons. Keep category names beside the icons.
- **Type** uses the platform sans-serif family with tabular numerals. Use 36–54 for the primary amount, 20–24 for section titles, 15–17 for rows and 13–15 for supporting text, in sp on Android and CSS px on web. Allow text scaling and local reductions for long numbers. Avoid decorative type and all-caps action labels.

## Shared color tokens

Follow the system appearance on both platforms. Use the named roles in [Android](android/app/src/main/kotlin/app/taptobudget/MainActivity.kt) and [CSS](laptop/public/style.css). New shared colors require a role, a light and dark pair and a contrast check.

| Role | Light | Dark | Use |
| --- | --- | --- | --- |
| Canvas | `#F5F7F3` | `#101311` | Window background |
| Surface | `#FFFFFF` | `#191E1B` | Groups and dialogs |
| Raised | `#F0F4F0` | `#252E28` | Nested controls and selection |
| Line | `#E2E8E3` | `#35423A` | Row separators |
| Ink | `#0C2C22` | `#F2F5F0` | Headings and values |
| Muted | `#41534E` | `#B7C5BB` | Dates and explanations |
| Accent | `#125D31` | `#C6F36B` | Active navigation and controls |
| Hero | `#09462F` | `#163F30` | Remaining allowance with white text |
| Lime | `#B3F640` | `#C6F36B` | Progress and primary action with dark ink |

Use a warm review highlight and explicit text for warnings. Never rely on color alone. Keep normal text contrast at least 4.5 to 1, clear focus outlines and a labelled alternative to every icon-only action. Give immediate press or selection feedback. Any nonessential motion must respect reduced-motion preferences.

## Chart rules

Show a chart only if its values answer a question. Use the same category key across the interface. The display label for `miscellaneous` is **Other**. A progress meter encodes remaining allowance. It saturates at the bounds while the signed numerical amount remains visible.

The spending ring includes only categories with positive net spend after refunds, including uncategorised purchases. Net credits and zeros remain selectable in the list. Label that basis near the ring. All signed category totals plus uncategorised spending must reconcile with the ledger. Support touch and keyboard selection, an empty state and an honest fallback when an older server omits the breakdown.

## Reference boundaries

[Copilot Money](https://copilot.money/) informs the hierarchy and category drill-down. Linear informs density, Stripe informs readable comparisons, Monarch informs planning, Revolut informs quick entry and Apple Health informs progressive disclosure. [Cashew](https://github.com/jameskokoska/Cashew) is a secondary mobile reference. Draw original controls and icons. Product scope, financial accuracy and privacy take precedence over examples.

The private workspace may contain `.local/design-references/` with mobile and desktop layouts, Copilot examples, a comparison sheet and an allowance control. Use those captures only for visual review. Never publish them, private links, account details or live budgets. The synthetic screenshots above are the portable baseline for a fresh checkout.

## Required checks before merging

- Run `npm --prefix laptop run check` and `npm --prefix laptop test`. [Design tests](laptop/test/design.test.mjs) compare nine shared roles across platforms and check six text/background pairs in both modes. A failed comparison blocks a UI change.
- Run the applicable [Android checks](android/README.md#build-and-checks). Exercise entry, saved rules, search, clearing a filter, review and notification opt-in. Check invalid input and verify counts and balances before and after.
- Review light and dark screenshots with synthetic data on a narrow phone and a desktop. Check amount wrapping, long labels, empty and over-budget states, focus, touch targets and access to lower rows. Refresh affected baselines alongside the change. Record checks and remaining physical-device work in [STATUS.md](STATUS.md).
- If the design changes, update the rule, implementation, screenshot and matching check together. A visual reference cannot grant access, change an integration or authorize a new data flow.
