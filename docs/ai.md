# Optional merchant suggestions

Finances can use an eligible ChatGPT plan to suggest categories for unfamiliar merchants. In the `laptop` directory, run `npm start -- --ai` to opt in, sign in and choose a model. While that process serves sync, it automatically sends qualifying merchant names for suggestions. The phone's budget, correction flow and local rules work without a ChatGPT session.

## What leaves the laptop

Each request contains up to 20 distinct, sanitised merchant names and the generic labels `groceries`, `fun`, `household`, `miscellaneous` and `buffer`. Only use the dedicated merchant field for entries that originally failed local recognition. A separately delimited short branch number can be dropped. Skip ambiguous inputs, raw alerts and any value whose provenance is uncertain. A string check alone cannot establish that text is a merchant name.

The request sets `store: false` and uses streaming. It provides no tools or web search and sends no transaction history, amounts, identifiers, timestamps, notes, corrections or matching traces. OAuth identifiers and credentials are used only for sign-in and service authorisation. The laptop checks the returned merchant and category against the request and only accepts a completed response. Review any suggestion before applying it. A suggestion cannot reserve a fixed expense or override a correction. [OpenAI preview limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations).

## Sign-in and plan usage

Open the terminal's sign-in link in the browser on the same laptop. Finances retains an installation-specific opaque host ID and the account's client registration in its local settings. It opens a loopback callback for each sign-in attempt and requires a model from the selected account's catalog. If sign-in, account access or inference is unavailable, sync and manual review can continue.

ChatGPT manages app usage and any credit spending. For included-plan-only use, confirm the app's credit limit in ChatGPT and leave AI off if you cannot confirm credit spending is disabled. [ChatGPT Settings → Usage](https://chatgpt.com/settings/usage) · [OpenAI usage guidance](https://developers.openai.com/siwc/ui-ux-guidelines).

Start without `--ai` to serve sync without suggestions. Ending the connected app session stops inference and attempts to revoke its refresh token. You can also disconnect the registration in ChatGPT Settings.

This adapter uses OpenAI's published dynamic registration, PKCE, OpenID Connect verification and OAuth plan usage. It uses Node's standard library and includes no DevKit source. Tokens remain in process memory. Refresh is serialised and a laptop process restart requires reauthorisation. There is no paid API key fallback. [Registration and sign-in](https://developers.openai.com/siwc/token-sharing-open-source/sign-in) · [Accounts and sessions](https://developers.openai.com/siwc/token-sharing-open-source/profiles-and-sessions) · [Models and inference](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference).

## Verification

`node --test laptop/test/ai.test.ts` uses synthetic OAuth, ID tokens, models, merchants and streamed responses. It verifies the callback, scope and ID token checks, token refresh, the request allowlist and the fallback for invalid or unavailable suggestions. Live account eligibility, browser sign-in and inference remain unverified.
