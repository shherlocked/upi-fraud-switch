# UPI Fraud Switch

Cloud-native banking transaction switch with real-time fraud flagging.

## Run locally

### 1. Start PostgreSQL

Copy the example environment file and start the database container:

```powershell
Copy-Item .env.example .env
docker compose up -d
docker compose ps
```

`docker compose ps` should show the `postgres` service as `healthy`.

### 2. Run the tests

```powershell
cd backend
.\mvnw.cmd clean test
```

### 3. Start the API

```powershell
.\mvnw.cmd spring-boot:run
```

Then check the health endpoint:

```powershell
Invoke-WebRequest -Uri http://localhost:8080/actuator/health -UseBasicParsing
```

It should return `{"status":"UP"}`. Stop the app with `Ctrl+C`.

### Seeded data and accounts API

The `dev` profile (the default) seeds 5 sample accounts (`ACC1001`-`ACC1005`) on first startup if the `accounts` table is empty.

```powershell
Invoke-WebRequest -Uri http://localhost:8080/api/accounts -UseBasicParsing
Invoke-WebRequest -Uri http://localhost:8080/api/accounts/ACC1001 -UseBasicParsing
```

`GET /api/accounts/{accountNumber}` returns `404` with a JSON error body for unknown accounts.

## Transfer API

### `POST /api/transfers`

Moves money between two accounts atomically: one `transactions` row plus two `ledger_entries`
rows (`DEBIT` for the sender, `CREDIT` for the receiver). Accounts are locked with
`PESSIMISTIC_WRITE` in a consistent (sorted) order, so concurrent transfers cannot overdraw
an account or deadlock.

**Required header:** `Idempotency-Key` (non-blank string). Retrying with the same key never
moves money twice. Reusing a key with different transfer details is rejected with `409`.

Request body:

```json
{
  "fromAccountNumber": "ACC1001",
  "toAccountNumber": "ACC1002",
  "amount": 500.00
}
```

Example:

```powershell
$key = [guid]::NewGuid().ToString()
$body = @{ fromAccountNumber = 'ACC1001'; toAccountNumber = 'ACC1002'; amount = 500.00 } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/transfers `
  -Headers @{ 'Idempotency-Key' = $key } -ContentType 'application/json' -Body $body
```

Response body (same shape for every outcome):

```json
{
  "transactionId": "e92e3ac7-bdf6-4fea-9e4a-fad43569c2b4",
  "status": "COMPLETED",
  "fromAccountNumber": "ACC1001",
  "toAccountNumber": "ACC1002",
  "amount": 500.00,
  "failureReason": null,
  "createdAt": "2026-11-29T07:48:40.523364Z"
}
```

| Status | Meaning |
| --- | --- |
| `201` | New transfer completed. |
| `200` | Idempotent replay: same key and same details, original result returned. |
| `400` | Validation error, missing/blank `Idempotency-Key`, or same sender and receiver. |
| `404` | Sender or receiver account does not exist. |
| `409` | `Idempotency-Key` already used for a different transfer. |
| `422` | Insufficient funds. The transfer is stored with `status: FAILED` and `failureReason: INSUFFICIENT_FUNDS`; no balances or ledger rows change. |

Errors use a consistent JSON body (no stack traces):

```json
{ "error": "Conflict", "message": "Idempotency-Key was already used for a different transfer request", "timestamp": "2026-11-29T07:48:40Z" }
```

### `GET /api/transactions` and `GET /api/transactions/{id}`

`GET /api/transactions` returns the 50 most recent transactions, newest first.
`GET /api/transactions/{id}` returns a single transaction (`404` if unknown).

## Data model

The schema is created by Flyway migrations in `backend/src/main/resources/db/migration`. Money is stored as `NUMERIC(19,2)` and mapped to `BigDecimal`.

| Table | Purpose |
| --- | --- |
| `accounts` | One row per customer account: account number, holder name, current `balance` (never negative), currency, status, and a `version` column for optimistic locking. |
| `transactions` | A money transfer between two accounts, keyed by `idempotency_key` so retries cannot double-post. Tracks status (`PENDING`/`COMPLETED`/`FAILED`) and the failure reason. |
| `ledger_entries` | Append-only double-entry ledger: one `DEBIT`/`CREDIT` row per account movement, recording the amount and `balance_after` for audit. |
