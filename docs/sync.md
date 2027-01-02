# Private sync v1

The authenticated, read-only `GET /v1/summary` route optionally accepts `?month=YYYY-MM`. In addition to remaining amounts, the response includes `spentByCategory` with signed integer öre per category, including fixed bills. Add all those values and `unknown` to reconcile with `spent`. Split purchases contribute their individual parts. Deleted entries are excluded. The endpoint never supplies merchant text, transaction rows or credentials. Clients can still render balances when an older server omits the breakdown.

Use HTTPS with an authenticated private host. The development server listens on loopback. Send `Authorization: Bearer <pairing token>` and `Content-Type: application/json` to `POST /v1/sync`. Use one phone per budget. Never log the token or the request. This is the private phone-to-laptop channel, separate from the optional AI request.

```json
{
  "transactions": [
    {
      "id": "synthetic-1",
      "revision": 1,
      "merchant": "MARKET 042",
      "amountMinor": 7500,
      "currency": "SEK",
      "occurredAt": "2027-01-19T17:42:00+01:00",
      "category": null,
      "source": "wallet",
      "deleted": false,
      "wasUnknown": true
    }
  ]
}
```

Send at most 100 entries, or an empty array to poll. A purchase has a positive integer amount in öre, a refund a negative amount. Use a stable opaque id of 1–128 ASCII letters, digits, dots, underscores or hyphens. Increment revision on every change including deletion. Use a timezone offset or UTC. Merchant may be null. Source is wallet, bank or manual. The optional flags deleted and wasUnknown default to false. Category is null for uncategorised, or one of groceries, fun, household, miscellaneous, buffer, fixed. Send fixed only for an already reserved expense.

A successful response has HTTP 200 and the following shape.

```json
{
  "acknowledged": [{"id":"synthetic-1","revision":1}],
  "suggestions": [{"merchant":"MARKET 042","category":"groceries"}],
  "confirmedIds": ["synthetic-1"]
}
```

Acknowledge an outbox entry only when both id and revision match. Retrying a committed revision is safe. Review suggestions before applying them. They cannot replace a user's choice. Confirmation matches a statement and never creates another purchase. Keep entries queued across restarts and failures. Back off on temporary errors. Require a new pairing token after 401.

The server also returns a `budget` object for the current Stockholm month. It contains `month` (YYYY-MM), `allowanceMinor` after fixed reservations, and `limits` keyed by category. Only missing values are filled on the phone. A new month inherits the previous allocations offline. Edits to an existing phone budget stay local, so apply the same changes to the laptop. The pairing response excludes cash snapshots.
