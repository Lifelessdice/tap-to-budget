# Project status

## Working developer preview · 0.3.0

- Android has offline SQLite allowances, selected notification sources, quick entry with optional merchant rules, purchase search, corrections, refunds and a persistent sync queue.
- The private dashboard supports optional [30-day browser access](docs/operations.md#remember-a-browser), configurable panels, category drill-down, spending pace and a browser-only purchase planner. The service supports authenticated sync, monthly allocations, statement review, export and encrypted queue backups. Actual and ChatGPT are optional.
- Both interfaces follow system appearance and the [design rules](DESIGN.md). See the [roadmap](docs/roadmap.md) for planned features.
- `npm --prefix laptop run lab` starts a shared, disposable browser test on loopback port 4787 with live API results. Private configuration and generated APKs stay outside Git.

## Verified

| Check | Result |
| --- | --- |
| `mvn -B -ntp -f android/pom.xml -Pandroid-compile clean test` | Compiled app and instrumentation sources against API 35. All 11 JVM tests passed, including the source filter. |
| Local Android packaging | `.local/apk/build.ps1` used AAPT2, D8 and apksig for developer APKs. Verified v2/v3 signatures, the same signer and permissions as 0.2.0, version code 4 and one launcher. |
| `mvn -o -B -ntp -f .local/qa/robo/pom.xml clean test` | All 10 [Robolectric tests](android/app/src/test/java/app/taptobudget) passed on API 35. Coverage includes launch, navigation, entry and rollback, merchant rules, search, refunds, preview isolation, timeout and Wallet opt-in and replay. The Gradle target is `:app:testDebugUnitTest`. |
| `mvn -o -B -ntp -f .local/qa/robo/render-pom.xml test` with and without `-Drender.dark=true` | Inspected five views in both themes at 390 × 844. The private harness uses synthetic purchases, simulated permissions and dialog overlays. |
| `npm --prefix laptop run check` and `npm --prefix laptop test` | Strict TypeScript and 36 tests passed. Includes session expiry, revocation, SQLite reopen, key rotation, backup restore, scoped access, local approval, signed category reconciliation, preview math, projections and theme consistency. |
| `node .local/qa/dashboard-reopen.mjs` | Synthetic Chrome at 360 px light and 1,280 px dark passed one-time access, browser opt-in, reload, new tab, restored profile state, local approval, cross-tab lock and absence of the pairing token from browser storage. Local dashboard pairing and reload were also verified in the desktop app. A full machine reboot and remembered access through the private HTTPS proxy remain unverified. |
| API lab | Two Chrome windows on the laptop saw payment, categorisation, retry and reset without reloading. A phone browser also submitted synthetic payments over private HTTPS. |
| [Notification check](android/README.md#test-capture-without-a-purchase) | Device report confirmed delivery of the isolated 0.2.0 Android self-test. Real Wallet and bank formats remain unverified. |
| `npm --prefix laptop run test:sync` | An authenticated local Actual server accepted two equal purchases, a correction and retries. A second client verified the resulting entries. |
| `node .local/qa/outlook-browser.mjs` and `node .local/qa/verify-distribution.mjs` | Synthetic Chrome checks at 360, 390 and 1,280 px covered keyboard and touch selection, layouts, negative and empty values, month switching, cash caveats, lock and zero database writes. The authenticated running service returned reconciled category totals and rejected anonymous access. |
| Private HTTPS | Both the summary and sync routes rejected missing credentials. An Android preview paired, completed a manual sync and displayed the expected phone budget. |
| `docker compose -f infrastructure/compose.yaml config --quiet` | Configuration validated. The Node.js server was used for the live local test. |

## Still to verify

1. Verify 0.3.0 installation over 0.2.0, existing pairing, notification delivery, source removal and themes on a physical phone. Run [Android instrumentation and the synthetic walkthrough](android/README.md) in an isolated emulator for reboot recovery, automatic sync, retries and opt-out.
2. Check Swedish Wallet and bank payloads with consent. Multiple sources can report the same purchase. Only enable one trusted payment source initially. Refunds require manual entry.
3. Validate a real bank CSV mapping against the documented interchange format. Phone budget edits do not update the laptop plan. Local splits do not yet propagate to the phone or Actual.
4. Verify live ChatGPT account eligibility and sign-in. Only mock responses have been tested. The dashboard remains usable without AI.

Cash-flow forecasting, separate debt and savings views, investments and other Life dashboard modules remain future work.
