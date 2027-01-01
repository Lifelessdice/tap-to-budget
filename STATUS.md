# Project status

## Working developer preview

- Android Kotlin companion with a source allowlist, offline SQLite budgets, purchase correction, merchant rules, manual refunds and a persistent sync queue.
- Laptop service with authenticated sync, aggregate dashboard, monthly allocations, statement review, export and encrypted queue backups. Optional Actual Budget mirror and ChatGPT suggestions.
- `npm --prefix laptop run lab` starts a shared, disposable browser test on loopback port 4787 with live API results. Private configuration and generated APKs stay outside Git.

## Verified

| Check | Result |
| --- | --- |
| `mvn -B -ntp -f android/pom.xml -Pandroid-compile clean test` | Compiled app, debug fixture and instrumentation sources against API 35. All 10 JVM tests passed. |
| Local Android packaging | AAPT2, D8 and apksig produced 0.1.1 app and instrumentation APKs with verified v2 and v3 signatures. The debug launcher now has an explicit opt-in for its synthetic notification source. |
| `npm --prefix laptop run check` and `npm --prefix laptop test` | Strict TypeScript check and 17 tests passed. The isolated Actual import test can log a deliberately unauthenticated upload warning. |
| API lab | Two Chrome windows on the laptop, 390 px over private HTTPS and 1,280 px over loopback, saw payment, categorisation, retry and reset in both directions without reloading. Both API routes returned HTTP 200. Physical phone access still needs verification. |
| `npm --prefix laptop run test:sync` | An authenticated local Actual server accepted two equal purchases, a correction and retries. A second client verified the resulting entries. |
| Dashboard | Synthetic Chrome checks at 390 and 1,280 pixels covered unlock, month selection, spending, layout and lock. |
| Private HTTPS | Tailscale Serve returned the authenticated aggregate summary. Both the summary and sync routes rejected missing credentials. The checks ran from the laptop. |
| `docker compose -f infrastructure/compose.yaml config --quiet` | Configuration validated. The Node.js server was used for the live local test. |

## Still to verify

1. Play Protect blocked installation of the downloaded preview with a sensitive-access warning. Keep protection enabled. Run [Android instrumentation and the synthetic walkthrough](android/README.md) in an isolated emulator before device testing. Validate reboot recovery, allowlist, paired HTTPS, sync retries and opt-out.
2. Check Swedish Wallet and bank payloads with consent. Multiple sources can report the same purchase. Only enable one trusted payment source initially. Refunds require manual entry.
3. Validate a real bank CSV mapping against the documented interchange format. Phone budget edits do not update the laptop plan. Local splits do not yet propagate to the phone or Actual.
4. Verify live ChatGPT account eligibility and sign-in. Only mock responses have been tested. The dashboard remains usable without AI.

Cash-flow forecasting, separate debt and savings views, investments and other Life dashboard modules remain future work.
