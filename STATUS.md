# Project status

## Working developer preview

- Android Kotlin companion with a source allowlist, offline SQLite budgets, purchase correction, merchant rules, manual refunds and a persistent sync queue.
- Laptop service with authenticated sync, aggregate dashboard, monthly allocations, statement review, export and encrypted queue backups. Optional Actual Budget mirror and ChatGPT suggestions.
- `npm --prefix laptop run lab` starts a shared, disposable browser test on loopback port 4787 with live API results. Private configuration and generated APKs stay outside Git.

## Verified

| Check | Result |
| --- | --- |
| `mvn -B -ntp -f android/pom.xml -Pandroid-compile clean test` | Compiled app and instrumentation sources against API 35. All 11 JVM tests passed, including the source filter. |
| Local Android packaging | AAPT2, D8 and apksig produced 0.2.0 app and instrumentation APKs with verified v2 and v3 signatures. Verified one launcher, unchanged permissions and the same signing certificate as 0.1.0. The old test shortcut is an alias for the main activity. |
| `mvn -o -B -ntp -f .local/qa/robo/pom.xml clean test` | A local Maven harness ran five [Robolectric tests](android/app/src/test/java/app/taptobudget) against API 35. Launch, tabs, saved state, preview, simulated callbacks, replay rejection and timeout passed. The two in-app tests left zero purchases and an empty queue. An independent Wallet fixture produced zero entries before opt-in and one queued purchase after opt-in and a replay. The Gradle target is `:app:testDebugUnitTest`. |
| `npm --prefix laptop run check` and `npm --prefix laptop test` | Strict TypeScript check and 21 tests passed. The isolated Actual import test can log a deliberately unauthenticated upload warning. |
| API lab | Two Chrome windows on the laptop saw payment, categorisation, retry and reset without reloading. A phone browser also submitted synthetic payments over private HTTPS. |
| [Notification check](android/README.md#test-capture-without-a-purchase) | The Android Settings screen now runs the check locally. Chrome is optional and can be removed from allowed sources. Browser tests verified denial handling and two successive requests, with no active notification in headless Chrome. |
| `npm --prefix laptop run test:sync` | An authenticated local Actual server accepted two equal purchases, a correction and retries. A second client verified the resulting entries. |
| Dashboard | Synthetic Chrome checks at 390 and 1,280 pixels covered unlock, month selection, spending, layout and lock. |
| Private HTTPS | Both the summary and sync routes rejected missing credentials. An Android preview paired, completed a manual sync and displayed the expected phone budget. |
| `docker compose -f infrastructure/compose.yaml config --quiet` | Configuration validated. The Node.js server was used for the live local test. |

## Still to verify

1. Verify the in-place 0.2.0 update, notification delivery and source removal on a physical phone. Run [Android instrumentation and the synthetic walkthrough](android/README.md) in an isolated emulator for reboot recovery, automatic sync, retries and opt-out. See the installation guidance for Play Protect restrictions.
2. Check Swedish Wallet and bank payloads with consent. Multiple sources can report the same purchase. Only enable one trusted payment source initially. Refunds require manual entry.
3. Validate a real bank CSV mapping against the documented interchange format. Phone budget edits do not update the laptop plan. Local splits do not yet propagate to the phone or Actual.
4. Verify live ChatGPT account eligibility and sign-in. Only mock responses have been tested. The dashboard remains usable without AI.

Cash-flow forecasting, separate debt and savings views, investments and other Life dashboard modules remain future work.
