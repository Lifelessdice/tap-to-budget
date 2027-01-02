# Architecture and reuse decisions

**Developer preview.** The [candidate review](research.md) identified gaps in source filtering, equal-value purchases and offline rule creation. The Android implementation uses Kotlin, platform views, JobScheduler and SQLite. A loopback Node.js service records each phone revision in SQLite and reconciles statement rows. A dedicated Actual account can mirror that state. The phone owns its edits, so avoid changing mirrored transactions directly in Actual.

```mermaid
flowchart LR
    A[Selected payment alerts] --> B[Android capture and local rules]
    B --> C[Offline budget and review]
    C <-->|Private sync| D[Laptop sync queue]
    D --> I[Actual Budget]
    E[Bank CSV] --> D
    D <--> F[Local matching process]
    F -->|Unknown merchant names and category labels| G[Optional ChatGPT suggestions]
    G -->|Candidate aliases| F
    D -.->|Aggregate summary| H[Future dashboard]
```

## Component choices

| Responsibility | First candidate | Decision test |
| --- | --- | --- |
| Android | Kotlin and Android SQLite | Check real payment notifications, restart recovery and private sync. |
| Budget and reconciliation | [Actual Budget](https://github.com/actualbudget/actual) and its existing dashboard | Demonstrate that pending purchases reduce the total, including uncategorised ones. Verify CSV matching independently of retry protection. |
| Private hosting | [Actual Docker Compose](https://github.com/actualbudget/actual/blob/master/packages/sync-server/docker-compose.yml) and [Tailscale Serve](https://tailscale.com/docs/solutions/host-private-server-docker) | Bind the service to loopback with authenticated private access. Check restore and network isolation. Consider [ScaleTail](https://github.com/tailscale-dev/ScaleTail/tree/main/services/actual-budget) if a separate network container is needed. |
| Matching during sync | TypeScript, a supported Node.js release and [Actual's API](https://actualbudget.org/docs/api/reference/) | Use one ledger. Verify rule updates, disconnected retries and correction precedence. |
| Optional assistance | [Sign in with ChatGPT](https://developers.openai.com/siwc/token-sharing-open-source) for eligible local apps | Confirm account eligibility with synthetic data. Disable paid fallbacks. A failed request leaves the purchase available for manual review. |

## Why a small Android companion

Tandem's [notification path](https://github.com/Nischay-Pro/tandem/blob/main/mobile/composeApp/src/commonMain/kotlin/app/tandemforactual/ui/core/automation/NotificationCapture.kt) can create an entry before a category is available. Its duplicate heuristic can suppress a legitimate second payment. The companion enforces the allowlist before reading text, recognises a replay by the Android event identity and stores a rule immediately on the phone.

Use a stable identity for retrying the same event. Treat a second notification or a CSV row as separate evidence until matched. Equal amounts alone cannot distinguish two purchases. A fixed bill uses its existing reservation. A refund reverses only its matched amount.

## Learning after a correction

1. Apply the user's choice on the phone immediately. Keep a private record of whether the name was missing, no rule matched or multiple rules disagreed.
2. At sync, collect distinct merchant names that originally failed recognition, including purchases since corrected. Remove identifiers. Skip entries without a trustworthy merchant name.
3. If enabled, send only those names and available category labels to ChatGPT. Keep user choices, matching traces, transaction records, timestamps, amounts and notes local. Do not grant tools or web search.
4. Compare a new branch suffix with previous choices locally. Conflicting examples suppress that suggestion. ChatGPT suggests a category for a sanitised name, while the laptop handles comparison with prior corrections. Send exact candidate matches back to Android for review. This is rule learning. No model is trained on transaction history.

## Integration boundary

Remembered browsers receive read-only access to `GET /v1/dashboard/summary`. Pairing uses the existing bearer or a one-use, two-minute local CLI approval of a browser-generated fingerprint. A successful exchange at `POST /v1/dashboard/session` issues a 30-day Secure, HttpOnly, SameSite=Strict cookie scoped to `/v1/dashboard`. The browser also sends a random, origin-specific identifier in a header because [cookies can be shared across ports](https://www.rfc-editor.org/rfc/rfc6265#section-8.5). Both values are required. See [OWASP session guidance](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html) and [cookie attributes](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie).

SQLite settings hold an expiry and a keyed digest bound to host, identifier, session secret and current pairing key. Dashboard sessions cannot submit transactions or access the bearer-only summary. Lock deletes local access and sends `DELETE /v1/dashboard/session`. Key rotation invalidates prior sessions and backup restoration removes browser approvals and sessions. No pairing token or budget figures are written to web storage.

Reserve a versioned, authenticated, read-only monthly summary for a future dashboard. Include month, currency, budget remaining, spending, category totals, uncategorised count and last successful sync. Exclude merchant names, raw entries, credentials and account identifiers. The dashboard may be unavailable without interrupting capture.

## Reuse policy

Use documented interfaces where possible. Before incorporating upstream code, check the exact revision and licence, record attribution and preserve notices. Tandem uses AGPL-3.0. The [ChatGPT DevKit licence](https://github.com/openai/sign-in-with-chatgpt-devkit/blob/main/LICENSE) restricts reuse to noncommercial purposes. Use the published sign-in protocol as the reference. No upstream source is included in this initial design.
