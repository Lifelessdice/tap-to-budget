# Tap to Budget for Android

This companion uses Kotlin, Android notification access, and SQLite. Set limits on the phone or sync with a private laptop budget before using capture. Purchases, edits, merchant rules and queued revisions persist locally. The monthly allowance is the amount available **after** fixed reservations. A fixed bill uses its configured reservation before its excess reduces the discretionary allowance. Daily and weekly figures spread the remaining allowance across the Stockholm calendar days left.

The standalone app follows the [Tandem review](../docs/architecture.md). Tandem has a local transaction outbox, but its reviewed version reads notification text before filtering the source, can collapse two equal purchases, and requires a connection to save rules. The companion uses platform APIs and contains no Tandem source. Runtime dependencies are Android and Kotlin. Kotlin and the Android Gradle plugin use Apache-2.0. JUnit 4 (EPL-1.0) and Robolectric's Android API artifact (AOSP, host compilation only) are build-time dependencies. The build does not vendor their source or binaries.

## Choose a test environment

For budget calculations, retries and live server responses, start with the [browser API lab](../README.md#test-the-api-in-a-browser). It needs no phone permissions.

Automatic purchase capture uses Android's notification listener service. [Google Play Protect](https://developers.google.com/android/play-protect/warning-dev-guidance?hl=en) can block a downloaded APK declaring this service before the app opens, even with capture off by default. If Android blocks the installation, keep the protection enabled and stop the install. Use an isolated Android emulator for native development. A [Google Play internal test](https://support.google.com/googleplay/android-developer/answer/9845334?hl=en) is a separate distribution option for approved testers with a developer account managing the release.

## Test capture without a purchase

Open the [API lab](../README.md#test-the-api-in-a-browser) over private HTTPS in a regular Chrome tab on Android. Follow **Test Android notification capture without spending**. This optional check uses a local [browser notification](https://developer.mozilla.org/en-US/docs/Web/API/ServiceWorkerRegistration/showNotification) because Android reports the app that posted it. It tests the generic capture path. A Wallet transaction still requires separate verification.

1. Leave Chrome off the allowed sources list. Open **Test without spending** in Chrome. The separate **Tap to Budget test alert** launcher posts an amount-bearing fixture and should be left closed. Tap **Send test alert** in Chrome, allow site notifications if prompted and swipe down to check for **TEST MARKET**. If missing, check Android's notification settings for Chrome and [the site's permission](https://support.google.com/chrome/answer/3220216?hl=en&co=GENIE.Platform%3DAndroid).
2. Once you see the alert, dismiss it. In the main **Tap to Budget** app, enable **Capture purchases from allowed sources**. Only if comfortable allowing all Chrome alerts to be checked briefly, choose **Choose installed app → Chrome → Allow**. In Chrome tap **Send again**. Immediately use **Remove source** under Chrome in Tap to Budget, even if capture failed. You can revoke the site's permission in Chrome afterwards.
3. Check **Purchases → Needs review** for **TEST MARKET** and **Amount needs review**. Leave the amount empty. The phone excludes entries without an amount from spending and the sync queue. Use **Delete purchase → Delete** to clear the review item.

## Build and checks

Use Gradle 8.9, JDK 17 and an Android SDK with API 35, Build Tools 34.0.0 and platform-tools for APK and device work. From the repository root:

```powershell
gradle -p android :app:assembleDebug :app:assembleDebugAndroidTest :core:test
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb install -r android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w app.taptobudget.test/app.taptobudget.OfflineBudgetInstrumentation
```

The instrumentation result reports whether the SQLite scenario passed and uses a disposable synthetic database. It covers duplicate insertion, reopening the database, durable rules, stale acknowledgements and suggestions, repeat confirmations, refunds and deletion.

| Host check run | Result |
| --- | --- |
| `mvn -B -ntp -f android/pom.xml clean test` | The JVM suite covers SEK parsing, package gating, an alert with no amount, stable event IDs, offline totals, fixed reservations, refunds, exact merchant keys and Stockholm boundaries. |
| `mvn -B -ntp -f android/pom.xml -Pandroid-compile clean test` | Compiles the main, debug and instrumentation Kotlin against Android API 35 and runs the same JVM suite. API 35 reports deprecated system-bar color setters used on older Android. |

Debug and instrumentation APKs were packaged locally using Maven artifacts, AAPT2, D8 and apksig. Both v2 and v3 signatures were verified. Instrumentation execution remains pending. Gradle, the Android SDK and `adb` were unavailable in the checked environments. Host compilation exercises the Android types. Android runtime permissions, Keystore, on-device SQLite and the live phone-to-laptop HTTPS exchange still need runtime checks.

## Synthetic phone walkthrough

Use an isolated test profile and a synthetic laptop budget for this walkthrough. Test alerts create regular entries. For personal setup, skip the test launcher, pair first and run **Sync now** to fill missing limits. Keep the debug fixture package out of the allowlist when recording real expenses.

1. In **Budget**, set monthly allowance to 1,000 SEK and Groceries to 400 SEK.
2. In **Settings**, grant Android notification access for Tap to Budget and enable capture. Enable review reminders if you want Android to show the prompt. Dismissing it leaves the purchase under **Needs review**.
3. With the laptop disconnected, open the separate **Tap to Budget test alert** launcher. Check **Allow synthetic alerts from app.taptobudget**, then select **Post synthetic 75 SEK purchase**. Android 13 and later may ask for permission to post. The fixture sends `Kortköp: MARKET 042` with `75,00 kr`. Confirm one purchase, 925 SEK overall and 75 SEK awaiting a category.
4. Restart the phone. In **Purchases**, choose Groceries and select **Remember this merchant for future purchases**. Confirm 925 SEK overall and 325 SEK for Groceries. Leave the checkbox clear for a one-off edit.
5. Post a second fixture purchase. Confirm two purchases, 850 SEK overall and 250 SEK for Groceries. Clear **Allow synthetic alerts from app.taptobudget** to stop further capture from this source. Delete the existing test entries in **Purchases**.
6. Pair to the authenticated private HTTPS host in **Settings**. Automatic sync is on after pairing. Android queues a network-constrained job for pending changes, restores scheduled jobs after reboot, and checks for confirmations and suggestions about every 15 minutes when scheduling allows. A reachable private host and any required VPN are still needed. Temporary failures use exponential backoff. HTTP 401 pauses automatic sync until you enter a new token. Candidate rules require approval and never rewrite a purchase.
7. With the phone offline, queue a synthetic purchase or edit. Close the app, restart the phone, unlock it, and reconnect while the private host is available. After Android runs the job, open **Settings** and check that the queue is empty and the host has one copy of the latest revision. Repeat with **Sync automatically when connected** cleared, verify the revision stays queued, and use **Sync now** to send it manually. Follow the [sync contract](../docs/sync.md) and [product acceptance test](../docs/product.md#first-end-to-end-test) for interrupted retries and repeated statement import.

The parser checks for a recognisable payment title and a standalone SEK amount. For an allowlisted Google Wallet package it also recognises a bare merchant and standalone amount in either field order. Ambiguous or missing amounts stay in **Needs review** until entered manually. Capture retains only the derived fields. Use the purchase's **Record refund** action for a linked refund. The listener uses notification package, key and post time to recognise repeat delivery. Multiple apps reporting a single payment, or a source changing a notification's post time, can still create separate entries.

Verify real Swedish Google Wallet and bank alert formats, sender packages, duplicate-device behavior and refund wording before relying on capture. Compare contactless, online and other transactions separately with a statement. The first sync fills missing phone budget limits. Subsequent phone edits stay local and roll forward to the next month. Split expenses, cash snapshots and encrypted backup export and restore remain outside this Android milestone.
