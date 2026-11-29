# UPI Fraud Switch

[![CI](https://github.com/shherlocked/upi-fraud-switch/actions/workflows/ci.yml/badge.svg)](https://github.com/shherlocked/upi-fraud-switch/actions/workflows/ci.yml)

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

## Fraud rules

Every `COMPLETED` transfer is evaluated by a set of rule-based checks in the same database
transaction. Flags are **advisory only**: they never block, delay or fail a transfer. A rule that
throws is logged and skipped, the other rules still run, and the transfer is unaffected. `FAILED`
transfers are never evaluated.

| Rule code | Triggers when | Severity | Property |
| --- | --- | --- | --- |
| `HIGH_AMOUNT` | amount `>=` threshold (default `50000.00`) | `HIGH` | `fraud.high-amount.threshold` |
| `RAPID_REPEAT` | sender has `>=` N completed transfers (including this one) within the last M seconds (defaults `N=5`, `M=120`) | `MEDIUM` | `fraud.rapid-repeat.max-transfers`, `fraud.rapid-repeat.window-seconds` |
| `NEW_PAYEE_LARGE_AMOUNT` | sender has never completed a transfer to this receiver before, and amount `>=` threshold (default `10000.00`) | `MEDIUM` | `fraud.new-payee-large-amount.threshold` |

A single transfer can raise several flags (for example, a large first payment to a new payee).

All thresholds are bound from `application.yml` (see `fraud:` there); `fraud.enabled: false`
turns the engine off entirely. Each flag's `reason` is a human-readable sentence with the numbers
involved, e.g. `Transfer amount 60000.00 meets or exceeds high-value threshold 50000.00`.

### `GET /api/fraud-flags` and `GET /api/transactions/{id}/flags`

`GET /api/fraud-flags` returns the 50 most recent flags, newest first, optionally filtered by
severity with `?severity=HIGH` (or `LOW`, `MEDIUM`; any other value is a `400`).
`GET /api/transactions/{id}/flags` returns the flags for one transaction (`404` if the transaction
does not exist). Neither endpoint exposes entities.

```powershell
Invoke-RestMethod -Uri http://localhost:8080/api/fraud-flags
Invoke-RestMethod -Uri 'http://localhost:8080/api/fraud-flags?severity=HIGH'
Invoke-RestMethod -Uri "http://localhost:8080/api/transactions/$transactionId/flags"
```

Example response element:

```json
{
  "id": "6d0b08a6-0531-42a5-b588-175a061420cc",
  "transactionId": "ff7e879a-e350-45ca-a2a6-7d1e0358424b",
  "ruleCode": "HIGH_AMOUNT",
  "severity": "HIGH",
  "reason": "Transfer amount 60000.00 meets or exceeds high-value threshold 50000.00",
  "createdAt": "2026-11-29T08:09:37.411559Z",
  "fromAccountNumber": "ACC1003",
  "toAccountNumber": "ACC1001",
  "amount": 60000.00
}
```

### Adding a new rule

1. Create a class in `com.upiswitch.switchapi.fraud` annotated with `@Component` that implements
   `FraudRule` (return `Optional.of(new FraudFlagResult(ruleCode, severity, reason))` to flag,
   `Optional.empty()` otherwise).
2. If it needs thresholds, add fields to `FraudProperties` under a new nested group and the matching
   `fraud.*` keys in `application.yml`.
3. Done: `FraudEvaluationService` receives `List<FraudRule>` by injection, so the new bean is picked
   up automatically. Add a plain JUnit unit test for the new rule.


## Events

Every committed transfer outcome and every stored fraud flag is published as a flat JSON event for
downstream analytics (Pub/Sub -> BigQuery) or logging. Events are raised as Spring application
events inside the transfer transaction and published by a listener bound with
`@TransactionalEventListener(phase = AFTER_COMMIT)`, so:

- events are published only for work that actually committed (a rolled-back transfer emits nothing);
- an idempotent replay emits nothing, because no new work happened;
- a publisher failure is logged and swallowed: it can never fail, block or roll back a transfer.

### Event types

| `eventType` | Emitted when |
| --- | --- |
| `TRANSACTION_COMPLETED` | A transfer completed and committed. |
| `TRANSACTION_FAILED` | A transfer failed with insufficient funds (the `FAILED` transaction record is committed). |
| `FRAUD_FLAGGED` | Once per stored fraud flag (`ruleCode`, `severity`, `reason` filled in). |

### JSON fields

The event is flat (no nested objects) so it can be loaded straight into a BigQuery table. `amount`
is a plain decimal number, never scientific notation.

```json
{
  "eventId": "03d7eb6a-614c-4d5f-8c5f-4c50dedbdd5a",
  "eventType": "TRANSACTION_COMPLETED",
  "occurredAt": "2026-11-29T08:31:56.3058636Z",
  "transactionId": "0781abaa-3bd9-41df-8c0f-90ecaea31128",
  "fromAccountNumber": "ACC1004",
  "toAccountNumber": "ACC1001",
  "amount": 60000.00,
  "status": "COMPLETED",
  "failureReason": null,
  "ruleCode": null,
  "severity": null,
  "reason": null
}
```

| Field | Type | Notes |
| --- | --- | --- |
| `eventId` | string (UUID) | Unique id of this event. |
| `eventType` | string | `TRANSACTION_COMPLETED`, `TRANSACTION_FAILED` or `FRAUD_FLAGGED`. |
| `occurredAt` | string | ISO-8601 UTC timestamp. |
| `transactionId` | string (UUID) | The transaction the event belongs to. |
| `fromAccountNumber` / `toAccountNumber` | string | Sender and receiver account numbers. |
| `amount` | number | Plain decimal, e.g. `60000.00`. |
| `status` | string | `COMPLETED` or `FAILED`. |
| `failureReason` | string / null | e.g. `INSUFFICIENT_FUNDS` on a failed transfer. |
| `ruleCode` | string / null | Fraud flags only, e.g. `HIGH_AMOUNT`. |
| `severity` | string / null | Fraud flags only, e.g. `HIGH`. |
| `reason` | string / null | Fraud flags only, human-readable reason. |

### Publisher profiles

| Profile | Publisher | Behaviour |
| --- | --- | --- |
| default (no `gcp`) | `LoggingEventPublisher` | Writes each event as one line of JSON at `INFO` (logger `LoggingEventPublisher`, message prefix `event `). No GCP credentials needed. |
| `gcp` | `PubSubEventPublisher` | Publishes the JSON to a Pub/Sub topic asynchronously, with the event type as a `eventType` message attribute. Failures are logged, never thrown. Uses the plain `google-cloud-pubsub` client (versioned by the Google libraries BOM), not `spring-cloud-gcp`. |

### Configuration

| Property | Environment variable | Default |
| --- | --- | --- |
| `pubsub.project-id` | `PUBSUB_PROJECT_ID` (falls back to `GOOGLE_CLOUD_PROJECT`) | empty; required by the `gcp` profile |
| `pubsub.topic` | `PUBSUB_TOPIC` | `transaction-events` |

Start with Pub/Sub publishing instead of logging:

```powershell
$env:SPRING_PROFILES_ACTIVE = 'gcp'
$env:PUBSUB_PROJECT_ID = 'my-gcp-project'
.\mvnw.cmd spring-boot:run
```

To see the logging publisher, start the API as usual, make a transfer of `60000.00` or more, and
look for `LoggingEventPublisher : event {...}` lines containing `TRANSACTION_COMPLETED` and
`FRAUD_FLAGGED`.

**Trade-off:** publishing after commit means an event can be lost if the application crashes
between the database commit and the publish. A transactional outbox table (an outbox row written in
the same transaction, relayed to Pub/Sub by a background worker) would close that gap and is a
possible future improvement.

## Dashboard

A Streamlit dashboard in `dashboard/` reads from the running API (transactions, fraud flags,
accounts) and can send test transfers.

> Do not activate the venv. On Windows PowerShell, call `.\.venv\Scripts\python.exe` directly
> for every command.

### 1. Create the venv and install requirements

```powershell
cd dashboard
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
```

### 2. Start the backend

In a separate terminal, from the repository root, start PostgreSQL and the API as described
above (`docker compose up -d`, then `cd backend` and `.\mvnw.cmd spring-boot:run`).

### 3. Start the dashboard

```powershell
cd dashboard
.\.venv\Scripts\python.exe -m streamlit run app.py
```

Open http://localhost:8501. The API base URL is read from the `API_BASE_URL` environment
variable and defaults to `http://localhost:8080`:

```powershell
$env:API_BASE_URL = 'http://localhost:8080'
```

### 4. Run the dashboard tests

Tests use mocked HTTP and need no running backend:

```powershell
cd dashboard
.\.venv\Scripts\python.exe -m pytest
```

## Docker

The backend image is a multi-stage build (`backend/Dockerfile`): a Temurin 21 JDK stage packages the
jar with the Maven wrapper, and a Temurin 21 JRE stage runs it as a non-root user on port 8080.

```powershell
docker build -t switch-api:local backend
```

Run it against the docker-compose database. The app reads `DB_HOST`, `DB_PORT`, `DB_NAME`,
`DB_USER` and `DB_PASSWORD` from the environment, and listens on `PORT` (default `8080`):

```powershell
docker run -d --name switch-api -p 8080:8080 `
  -e DB_HOST=host.docker.internal -e DB_PORT=5432 `
  -e DB_NAME=switchdb -e DB_USER=switch -e DB_PASSWORD=switch_dev_pw `
  switch-api:local
Invoke-WebRequest -Uri http://localhost:8080/actuator/health -UseBasicParsing
docker logs -f switch-api
docker rm -f switch-api
```

On a Linux host, use `--add-host=host.docker.internal:host-gateway` in place of the Docker Desktop
hostname. The image contains no secrets; pass all configuration at run time.

## Data model

The schema is created by Flyway migrations in `backend/src/main/resources/db/migration`. Money is stored as `NUMERIC(19,2)` and mapped to `BigDecimal`.

| Table | Purpose |
| --- | --- |
| `accounts` | One row per customer account: account number, holder name, current `balance` (never negative), currency, status, and a `version` column for optimistic locking. |
| `transactions` | A money transfer between two accounts, keyed by `idempotency_key` so retries cannot double-post. Tracks status (`PENDING`/`COMPLETED`/`FAILED`) and the failure reason. |
| `ledger_entries` | Append-only double-entry ledger: one `DEBIT`/`CREDIT` row per account movement, recording the amount and `balance_after` for audit. |
| `fraud_flags` | Flags raised by the fraud engine for a transaction (`rule_code`, `severity`, `reason`, `created_at`). Advisory only; never changes balances or transfer status. |
