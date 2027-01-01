# Reuse comparison

Ranked for the first release. Evidence is from upstream documentation and source review. None of these options has passed the Swedish device test.

| Rank | Candidate | Evidence and decision |
| --- | --- | --- |
| 1 | Small Kotlin companion + [Actual](https://github.com/actualbudget/actual) | Actual is MIT and provides a documented API. The companion keeps capture and pending edits on the phone. The host tests and synthetic Actual round trip pass. Device checks remain open. |
| 2 | [Tandem](https://github.com/Nischay-Pro/tandem) | AGPL-3.0, revision `125925e` reviewed 31 December 2026. Existing Kotlin client is useful reference, but its notification path reads text before the source allowlist, deduplicates equal events within 15 minutes and requires a server for rules. These conflict with the offline acceptance test. |
| 3 | [Actual Tap](https://github.com/MattFaz/actualtap) | GPL-3.0 server bridges mobile submissions into Actual. Useful API reference, but requires a running service and its documented deployment can require internet exposure. Keep services private. |
| 4 | [spend-ingest-pipeline](https://github.com/willhawe/spend-ingest-pipeline) | MIT. Android notification queue and GBP parsing are useful references. Its React/Supabase stack adds another ledger and service dependency. Swedish formats and offline correction behaviour remain unverified. |
| 5 | [Leftovers](https://github.com/saisaharsh3/Leftovers) | MIT, Android and [F-Droid](https://f-droid.org/en/packages/com.leftovers.app/). Local budgeting and daily allowance are close to the desired view. Optional email/SMS detection is not evidence of Swedish Wallet NFC capture. Review optional network and AI features before reuse. |
| 6 | [Tally](https://github.com/jshmartin/tally-android) | Android notification capture and category budgets are relevant. This is distinct from the [MIT F-Droid Tally](https://f-droid.org/en/packages/app.tally.expenses/), which supports offline manual tracking. License and Swedish capture for the first project require further verification. |
| 7 | [ArcTrackr](https://github.com/SubhashRelangi/ArcTrackr) | MIT Kotlin/Compose local vault with SMS and UPI notification parsing. UPI is a different payment flow from Swedish Google Wallet NFC. Swedish capture and maintenance continuity remain unverified. |
| 8 | [Cashew](https://github.com/jameskokoska/Cashew) | Flutter budget app with transaction deep links and CSV support in [release notes](https://github.com/jameskokoska/Cashew/releases). Public repository history does not establish the licence of current distributed code. Verify terms before copying. |
| 9 | [Firefly III](https://github.com/firefly-iii/firefly-iii) | AGPL-3.0 self-hosted ledger with REST API and rules. A credible alternative to Actual, but adds migration work and does not provide the required phone capture path. Its [scope](https://github.com/firefly-iii/docs/blob/main/docs/docs/explanation/more-information/what-its-not.md) excludes financial planning. |
| 10 | [Maybe](https://github.com/maybe-finance/maybe) and [Ghostfolio](https://github.com/ghostfolio/ghostfolio) | Maybe is archived, with its final release documented in [releases](https://github.com/maybe-finance/maybe/releases). Ghostfolio is AGPL-3.0 and focuses on investment portfolios. Neither establishes the needed offline capture and budget workflow. |

## Android alternatives

The [F-Droid Tally](https://f-droid.org/en/packages/app.tally.expenses/) and [Leftovers](https://f-droid.org/en/packages/com.leftovers.app/) listings document local operation. [Tallybook](https://github.com/herrerad85/Tallybook), a GPL-3.0-or-later MoneyWallet fork, offers offline tracking and optional private WebDAV backup. Evaluate automation interfaces before adopting another complete ledger. No Swedish NFC capture has been verified for these alternatives.

Google Wallet purchase notifications and Indian UPI alerts have different sources and formats. Confirm the actual posting package and readable fields on the target phone after independent synthetic tests. Retain CSV reconciliation regardless of notification coverage.

Before copying any code, pin the revision, inspect its licence and bundled notices, and record attribution. Prefer documented APIs. No upstream code has been incorporated here.
