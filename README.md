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

## Data model

The schema is created by Flyway migrations in `backend/src/main/resources/db/migration`. Money is stored as `NUMERIC(19,2)` and mapped to `BigDecimal`.

| Table | Purpose |
| --- | --- |
| `accounts` | One row per customer account: account number, holder name, current `balance` (never negative), currency, status, and a `version` column for optimistic locking. |
| `transactions` | A money transfer between two accounts, keyed by `idempotency_key` so retries cannot double-post. Tracks status (`PENDING`/`COMPLETED`/`FAILED`) and the failure reason. |
| `ledger_entries` | Append-only double-entry ledger: one `DEBIT`/`CREDIT` row per account movement, recording the amount and `balance_after` for audit. |
