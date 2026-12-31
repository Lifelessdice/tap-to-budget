# Product scope and acceptance tests

The first release should answer “How much can I still spend?” after a purchase, without requiring manual entry, a live bank connection or an always-on laptop.

## First end-to-end test

1. Start with the synthetic budget in the [README](../README.md#one-purchase-one-deduction). Disconnect the laptop. Deliver an allowed test notification showing `MARKET 042` and `75,00 kr`.
2. Expect one pending purchase of 7,500 öre. The overall allowance falls to 925 SEK. Show a category prompt that can be dismissed and reopened from the phone.
3. Restart the phone. Assign Groceries from the pending list. Only the category balance and the amount awaiting classification change.
4. Record a genuine second purchase for the same amount at the same merchant. Apply the saved rule offline. Expect two purchases, 850 SEK overall and 250 SEK left for groceries.
5. Reconnect. Interrupt sync after the server accepts an entry, then retry. Import the matching statement twice. Expect exactly two confirmed purchases and unchanged totals.
6. Replay an old suggestion that contradicts a manual edit. The edit wins. A missing merchant or an ambiguous match must never create a catch-all rule.

## Release checks

| Area | Required behaviour |
| --- | --- |
| Capture | Explicit Android permission. Filter by selected source before reading text. Ignore unrelated alerts. Review incomplete payments without inventing an amount. |
| Money | Parse Swedish and English SEK formats into integer minor units. Keep currency explicit. Use Europe/Stockholm calendar boundaries. |
| Budget | Editable monthly categories, fixed reservations, shared discretionary spending, daily and weekly allowances, overspending indicators and monthly snapshots. Separate cash paid up front from the monthly allocation. |
| Cash | Distinguish budget headroom from available cash. Account for unpaid commitments and protected savings. Show the age of cash data. Keep transfers, borrowing, earnings and grants distinct. |
| Corrections | Support on-phone categorisation, one-off overrides, editable merchant rules, split expenses, deletion and refunds. Reassigning a category never adds a second purchase. |
| Recovery | Persist pending work through restarts. Show sync status. Handle duplicate notifications and repeated CSV imports. Demonstrate export and restoration from an encrypted backup. |
| Privacy | Test the outgoing AI request against a strict field allowlist. Continue normally if access expires or usage is exhausted. Keep private records off public services. |

## Device validation

Complete independent research, development and simulation before requesting a phone test. Verify which Android app actually posts an alert, which fields are readable, how refunds appear and whether two apps report the same purchase. Compare results with a statement. Record coverage separately for contactless, online and other payment types.

Google Wallet NFC and Google Pay UPI use different payment flows. A successful UPI example cannot establish Swedish NFC coverage. [Google Wallet Help](https://support.google.com/wallet/answer/12059878?hl=en) describes optional purchase notifications. Retain CSV reconciliation even when the capture tests pass.

## Later work

Keep the finance module usable on its own. A separate dashboard may combine its summary with other personal systems. External accounts, calendar changes and unrelated integrations are outside this release.
