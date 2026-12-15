# UPI Fraud Switch

[![CI](https://github.com/shherlocked/upi-fraud-switch/actions/workflows/ci.yml/badge.svg)](https://github.com/shherlocked/upi-fraud-switch/actions/workflows/ci.yml)

A cloud-native banking transaction switch: a transfer API with a double-entry ledger, rule-based
fraud flagging, an event stream into BigQuery, and a dashboard, deployed on Google Cloud.

## Overview

This project simulates the core of a UPI-style switch: receive a money transfer, settle it atomically
in PostgreSQL with a double-entry ledger, flag suspicious activity in real time, and publish events
for analytics. It was built as a portfolio project to practise the parts that are hard to get right in
payments - idempotency, concurrency and money conservation - and to run the result on real GCP
infrastructure. Everything here is small enough to read end to end, but the design choices mirror what
production switches care about.

## Screenshots

Transactions view, newest first:

![Dashboard - transactions](docs/images/dashboard-transactions.png)

Fraud flags with severity filter:

![Dashboard - fraud flags](docs/images/dashboard-flags.png)

Events landed in BigQuery:

![BigQuery - events](docs/images/bigquery-events.png)

Private Cloud Run service:

![Cloud Run service](docs/images/cloudrun-service.png)

GitHub Actions CI run:

![GitHub Actions](docs/images/github-actions.png)

## Architecture

```mermaid
flowchart LR
    Client["Client / PowerShell"] --> API
    Dash["Streamlit dashboard"] -- "API_BASE_URL + identity token" --> API
    GHA["GitHub Actions"] -- "build + tests + docker build" --> Repo["This repository"]

    subgraph CloudRun["Cloud Run (asia-south1)"]
        API["Spring Boot API\nswitch-api (private)"]
    end

    SM["Secret Manager\nswitch-db-password"] -- "injected DB_PASSWORD" --> API
    API -- "JDBC via Cloud SQL socket" --> SQL[("Cloud SQL\nPostgreSQL 16")]
    API -- "AFTER_COMMIT events" --> Topic["Pub/Sub topic\ntransaction-events"]
    Topic --> Sub["BigQuery subscription\ntransaction-events-to-bq"]
    Sub --> BQ[("BigQuery\nfraud_switch.transaction_events")]
```

**Request flow for one transfer (`POST /api/transfers`):**

1. The `Idempotency-Key` header is checked against `transactions.idempotency_key`. A known key with
   the same details returns the original result (`200`); the same key with different details is
   rejected (`409`).
2. The sender and receiver accounts are locked with `PESSIMISTIC_WRITE`, always in sorted account
   order, inside one database transaction.
3. The sender balance is checked. Insufficient funds store a `FAILED` transaction and return `422`
   without touching balances or ledger rows.
4. On success the balances are updated and two `ledger_entries` rows are written (`DEBIT` for the
   sender, `CREDIT` for the receiver), each with `balance_after`.
5. The fraud rules run in the same transaction and store any flags. Flags are advisory only.
6. The transaction commits. Only after the commit does a `@TransactionalEventListener(AFTER_COMMIT)`
   listener publish `TRANSACTION_COMPLETED` / `FRAUD_FLAGGED` events to Pub/Sub.

## Key design decisions

- **Double-entry ledger.** Every movement writes a `DEBIT` and a matching `CREDIT` row, so account
  balances can always be reconciled from history rather than trusted blindly. Ledger rows are
  append-only and record `balance_after` for audit.
- **Idempotency keys.** A client retry can never move money twice, because the key is unique in the
  database and a duplicate is either replayed or rejected as a conflict. This matters most when a
  network failure leaves the client unsure whether the first call succeeded.
- **Ordered pessimistic locking.** The two accounts are locked in sorted order, so two opposite
  transfers between the same accounts cannot acquire rows in reverse and deadlock each other.
- **Fraud flags never block transfers.** The fraud engine is advisory: a failure in a rule is logged
  and skipped, and the same transfer can raise several flags. This keeps the money path independent of
  the fraud logic.
- **Events published after commit.** Publishing only after the database commit guarantees that no
  event is emitted for a rolled-back transfer. The trade-off is that a crash between commit and publish
  loses the event; a transactional outbox would close that gap and is listed as future work.
- **Private Cloud Run service.** The service is deployed with `--no-allow-unauthenticated`. Callers
  must present a Google identity token, so IAM is the only door.
- **Least-privilege service account.** `switch-api-sa` has only `roles/cloudsql.client`,
  `roles/pubsub.publisher`, and `secretmanager.secretAccessor` scoped to the single secret.
- **Flyway migrations.** The schema is owned by versioned SQL migrations and Hibernate only validates
  it, so the database state is reproducible and changes are reviewable.

## Tech stack

| Layer | Technology |
| --- | --- |
| Backend | Java 21, Spring Boot 3, Spring Data JPA, Maven wrapper |
| Database | PostgreSQL 16 (Docker locally, Cloud SQL in the cloud), Flyway |
| Messaging | Google Cloud Pub/Sub (plain `google-cloud-pubsub` client) |
| Analytics | BigQuery, with a BigQuery subscription writing raw events |
| Dashboard | Python 3.12, Streamlit |
| Container | Multi-stage Docker build (Temurin 21 JDK/JRE, non-root user) |
| CI | GitHub Actions (backend, dashboard, Docker build jobs) |
| Hosting | Google Cloud Run, Artifact Registry, Cloud Build, Secret Manager |

## Fraud rules

Rules run inside the transfer transaction. A single transfer can raise more than one flag.

| Rule code | Triggers when | Default threshold | Severity | Property |
| --- | --- | --- | --- | --- |
| `HIGH_AMOUNT` | Amount is at or above the threshold | `50000.00` | `HIGH` | `fraud.high-amount.threshold` |
| `RAPID_REPEAT` | Sender has at least N completed transfers in the window, including this one | `N=5`, `M=120` seconds | `MEDIUM` | `fraud.rapid-repeat.max-transfers`, `.window-seconds` |
| `NEW_PAYEE_LARGE_AMOUNT` | First-ever transfer to this payee, at or above the threshold | `10000.00` | `MEDIUM` | `fraud.new-payee-large-amount.threshold` |

Thresholds live in `backend/src/main/resources/application.yml`; `fraud.enabled: false` turns the engine
off.

## API reference

| Method | Path | Purpose |
| --- | --- | --- |
| `POST` | `/api/transfers` | Make a transfer (requires `Idempotency-Key`) |
| `GET` | `/api/accounts` | List accounts |
| `GET` | `/api/accounts/{accountNumber}` | One account (`404` if unknown) |
| `GET` | `/api/transactions` | 50 most recent transactions |
| `GET` | `/api/transactions/{id}` | One transaction (`404` if unknown) |
| `GET` | `/api/transactions/{id}/flags` | Flags for one transaction |
| `GET` | `/api/fraud-flags` | 50 most recent flags, optional `?severity=HIGH` |
| `GET` | `/actuator/health` | Health check |

Make a transfer:

```powershell
$key = [guid]::NewGuid().ToString()
$body = @{ fromAccountNumber = 'ACC1001'; toAccountNumber = 'ACC1002'; amount = 500.00 } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/transfers `
  -Headers @{ 'Idempotency-Key' = $key } -ContentType 'application/json' -Body $body
```

Example response:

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

Read endpoints:

```powershell
Invoke-RestMethod -Uri http://localhost:8080/api/transactions
Invoke-RestMethod -Uri 'http://localhost:8080/api/fraud-flags?severity=HIGH'
Invoke-RestMethod -Uri "http://localhost:8080/api/transactions/$transactionId/flags"
```

Status codes for `POST /api/transfers`:

| Status | Meaning |
| --- | --- |
| `201` | New transfer completed. |
| `200` | Idempotent replay: same key, same details, original result returned. |
| `400` | Validation error, missing/blank `Idempotency-Key`, or same sender and receiver. |
| `404` | Sender or receiver account does not exist. |
| `409` | `Idempotency-Key` already used for a different transfer. |
| `422` | Insufficient funds (or an inactive account). A `FAILED` transaction is stored; no balances change. |

Errors use a consistent JSON body (`error`, `message`, `timestamp`), never a stack trace.

## Run locally

**Prerequisites:** JDK 21, Docker Desktop, Python 3.12 (`py -3.12`).

### 1. Start PostgreSQL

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
Invoke-RestMethod -Uri http://localhost:8080/actuator/health
```

The `dev` profile (default) seeds five accounts (`ACC1001` to `ACC1005`) when the `accounts` table is
empty. Stop with `Ctrl+C`.

### 4. Start the dashboard

```powershell
cd dashboard
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe -m streamlit run app.py
```

Open http://localhost:8501. The backend URL comes from `API_BASE_URL` (default `http://localhost:8080`).
The dashboard has its own tests (`pytest`) that use mocked HTTP and need no running backend.

## Cloud deployment

Deployment is manual: run `infra/deploy-cloudrun.ps1`. GitHub Actions only builds, tests and builds the
Docker image; it does not deploy. Everything is scoped to project `upi-fraud-switch`, region
`asia-south1`.

**Prerequisites:** `gcloud` logged in to a billing-enabled project, `bq` on `PATH`, and a Cloud SQL
PostgreSQL 16 instance named `switch-db` created manually (the scripts never create or delete it).

### Setup, in order

```powershell
.\infra\setup-gcp.ps1               # Pub/Sub topic, BigQuery dataset/table, subscription, IAM
.\infra\setup-cloudrun-prereqs.ps1  # APIs, database, user, secret, service account, Artifact Registry
```

Both scripts are idempotent and fail fast. The database password is generated in memory and written
straight to Secret Manager, never printed or stored on disk.

### Deploy

```powershell
.\infra\deploy-cloudrun.ps1
```

This builds the image with Cloud Build, pushes it to Artifact Registry (tagged with the git short SHA)
and deploys the private service `switch-api`. The `cloudrun` profile connects over the Cloud SQL socket
factory, reads the password from Secret Manager, and also activates the `gcp` profile for Pub/Sub.

### Call the private service

The service returns `403` without a Google identity token and `401` with a bad one.

```powershell
$base = (gcloud run services describe switch-api --region asia-south1 --project upi-fraud-switch --format="value(status.url)").Trim()
$token = (gcloud auth print-identity-token --project upi-fraud-switch).Trim()
$headers = @{ Authorization = "Bearer $token" }

Invoke-RestMethod -Uri "$base/api/accounts" -Headers $headers
```

### Run the dashboard against it

```powershell
$env:API_BASE_URL = $base
$env:API_BEARER_TOKEN = (gcloud auth print-identity-token)
.\.venv\Scripts\python.exe -m streamlit run app.py
```

The token expires after about an hour; refresh `API_BEARER_TOKEN` when the dashboard reports `401/403`.

### Tear down

```powershell
.\infra\teardown-gcp.ps1
```

> **Cost warning:** run this after every demo. It deletes the Cloud Run service and images, the
> Artifact Registry repository, service account, secret, database and user, and the Pub/Sub and
> BigQuery resources. It asks you to type the project ID first and never touches the Cloud SQL
> instance.

## Testing

The backend tests use JUnit 5 with JPA and MockMvc. They cover:

- the transfer API (validation, idempotent replay, `409` conflicts, insufficient funds, unknown
  accounts);
- a concurrency test that fires 20 parallel transfers of `100.00` from an account holding `1000.00`
  and asserts exactly 10 succeed, 10 fail with `422`, and the total money is conserved;
- the fraud rules and flag endpoints;
- events: post-commit publishing, nothing emitted on replay, and a throwing publisher that cannot
  fail a transfer;
- accounts, ledger persistence and Pub/Sub profile wiring.

The dashboard tests mock HTTP and cover the API client, including bearer-token handling.

```powershell
cd backend
.\mvnw.cmd test

cd ..\dashboard
.\.venv\Scripts\python.exe -m pytest
```

## Known limitations and future work

- **No authentication inside the API.** Access control relies entirely on Cloud Run IAM. Running it
  somewhere public would need application-level auth.
- **Rule-based fraud only.** There is no model or scoring; thresholds are fixed in configuration.
- **No transactional outbox.** Publishing after commit can lose an event if the process crashes in
  between.
- **Scripted deployment.** Deployment is a manual PowerShell script, not automated by CI.
- **Free-trial Cloud SQL instance.** The database instance is small and manually managed.
- **Possible next step:** an "explain flag" feature using Gemini to turn a flag's reason into plain
  language.

## Cost note

All cloud resources are created only for demos and torn down afterwards with
`infra/teardown-gcp.ps1`. A demo walkthrough video would go here.

<!-- add demo video link here -->
