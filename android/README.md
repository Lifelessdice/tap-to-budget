# Tap to Budget for Android

This companion uses Kotlin, Android notification access, and SQLite. Set limits on the phone or sync with a private laptop budget before using capture. Purchases, edits, merchant rules and queued revisions persist locally. The monthly allowance is the amount available **after** fixed reservations. A fixed bill uses its configured reservation before its excess reduces the discretionary allowance. Daily and weekly figures spread the remaining allowance across the Stockholm calendar days left.

The standalone app follows the [Tandem review](../docs/architecture.md). Tandem has a local transaction outbox, but its reviewed version reads notification text before filtering the source, can collapse two equal purchases, and requires a connection to save rules. The companion uses platform APIs and contains no Tandem source. Runtime dependencies are Android and Kotlin. Kotlin and the Android Gradle plugin use Apache-2.0. JUnit 4 (EPL-1.0) and Robolectric's Android API artifact (AOSP, host compilation only) are build-time dependencies. The build does not vendor their source or binaries.

## Choose a test environment

For a local demonstration, open **Settings → Preview sample purchase** in Tap to Budget. It uses an isolated example with a 1,000 SEK monthly allowance, 400 SEK for Groceries and a 75 SEK purchase parsed through the Wallet parser. It does not create a purchase in your budget or make a payment.

The optional [browser API lab](../README.md#test-the-api-in-a-browser) also demonstrates budget calculations, retries and live server responses without phone permissions.

Automatic purchase capture uses Android's notification listener service. [Google Play Protect](https://developers.google.com/android/play-protect/warning-dev-guidance?hl=en) can block a downloaded APK declaring this service before the app opens, even with capture off by default. If Android blocks the installation, keep the protection enabled and stop the install. Use an isolated Android emulator for native development. A [Google Play internal test](https://support.google.com/googleplay/android-developer/answer/9845334?hl=en) is a separate distribution option for approved testers with a developer account managing the release.

## Test capture without a purchase

1. In **Settings**, explicitly grant Tap to Budget notification listener access and enable **Capture purchases from allowed sources**. Allow posting notifications when Android asks. No Chrome or self-package source allowance is needed.
2. Select **Test notification capture** in Settings. The app posts its own tagged Android alert and checks for its delivery through the listener. The test does not make a payment.
3. Check the result in Settings. Test alerts are excluded from the purchase database, sync and AI requests. If delivery fails, check Android's notification and listener permissions and capture status. Android delivery can vary by device.

This checks the app's notification path. Real Wallet and bank notifications require separate verification with consent and the appropriate source selected. The browser notification check remains available in the optional API lab.

## Build and checks

Use Gradle 8.9, JDK 17 and an Android SDK with API 35, Build Tools 34.0.0 and platform-tools for APK and device work. From the repository root:

```powershell
gradle -p android :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :core:test
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb install -r android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w app.taptobudget.test/app.taptobudget.OfflineBudgetInstrumentation
```

The instrumentation result reports whether the SQLite scenario passed and uses a disposable synthetic database. It covers duplicate insertion, reopening the database, durable rules, stale acknowledgements and suggestions, repeat confirmations, refunds and deletion.

| Host check run | Result |
| --- | --- |
| `mvn -B -ntp -f android/pom.xml clean test` | The JVM suite covers SEK parsing, package gating, an alert with no amount, stable event IDs, offline totals, fixed reservations, refunds, exact merchant keys and Stockholm boundaries. |
| `mvn -B -ntp -f android/pom.xml -Pandroid-compile clean test` | Compiles the main and instrumentation Kotlin against Android API 35 and runs the same JVM suite. API 35 reports deprecated system-bar color setters used on older Android. |

The app unit tests use [Robolectric](https://github.com/robolectric/robolectric) 4.14.1 (MIT, test only) to exercise API 35 without using a personal phone. They simulate the notification callback directly. Real system delivery and background scheduling require a device check.

Debug and instrumentation APKs were packaged locally using Maven artifacts, AAPT2, D8 and apksig. Both v2 and v3 signatures were verified. The Robolectric tests ran through a separate Maven harness because Gradle, the Android SDK and `adb` were unavailable locally. A previous build paired and synced over private HTTPS on Android. Instrumentation execution and physical update verification remain pending.

## Synthetic phone walkthrough

In the 0.3.0 navigation, use the gear to open **Settings** and the plus button to start a purchase. Enter the amount in SEK and, optionally, a merchant such as `MARKET 042`. Leave the category on **Automatic** or choose an active category. Select **Remember this merchant** explicitly if you want the choice applied to future purchases, then tap **Save purchase**. Remembering requires a merchant and a suitable category.

Open **Purchases** and search by merchant or category within the selected month. Clear the search to see every entry again. Tap a row to edit the category or amount, record a linked refund or delete the purchase. The search stays on the phone. The app follows Android's light or dark appearance.

Use the single **Tap to Budget** launcher. **Settings → Preview sample purchase** runs the isolated example locally through the Wallet parser. It starts with 1,000 SEK overall and 400 SEK for Groceries. A 75 SEK sample purchase leaves 925 SEK overall. Assigning it to Groceries leaves 325 SEK for Groceries. The preview makes no payment and does not write to the budget.

Use **Test notification capture** separately to check Android listener delivery as described above. Real purchase capture requires the user's explicit selection of a trusted source. Review the source list before enabling capture.

For a private sync test, pair to the authenticated private HTTPS host in **Settings** using a synthetic budget. Automatic sync is on after pairing. Android queues a network-constrained job for pending changes, restores scheduled jobs after reboot, and checks for confirmations and suggestions about every 15 minutes when scheduling allows. A reachable private host and any required VPN are still needed. Temporary failures use exponential backoff. HTTP 401 pauses automatic sync until you enter a new token. Candidate rules require approval and never rewrite a purchase.

With the phone offline, queue a synthetic purchase or edit in a test budget. Close the app, restart the phone, unlock it, and reconnect while the private host is available. After Android runs the job, open **Settings** and check that the queue is empty and the host has one copy of the latest revision. Repeat with **Automatic sync** switched off, verify the revision stays queued, and use **Sync now** to send it manually. Follow the [sync contract](../docs/sync.md) and [product acceptance test](../docs/product.md#first-end-to-end-test) for interrupted retries and repeated statement import.

Install updates signed with the same key in place to preserve local data. Keep Android protections enabled. If an update cannot be installed over the existing app, check the signing identity and version before proceeding. Uninstalling can erase local data.

The parser checks for a recognisable payment title and a standalone SEK amount. For an allowlisted Google Wallet package it also recognises a bare merchant and standalone amount in either field order. Ambiguous or missing amounts stay in **Needs review** until entered manually. Capture retains only the derived fields. Use the purchase's **Record refund** action for a linked refund. The listener uses notification package, key and post time to recognise repeat delivery. Multiple apps reporting a single payment, or a source changing a notification's post time, can still create separate entries.

Verify real Swedish Google Wallet and bank alert formats, sender packages, duplicate-device behavior and refund wording before relying on capture. Compare contactless, online and other transactions separately with a statement. The first sync fills missing phone budget limits. Subsequent phone edits stay local and roll forward to the next month. Split expenses, cash snapshots and encrypted backup export and restore remain outside this Android milestone.
