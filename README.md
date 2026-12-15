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
$env:PUBSUB_PROJECT_ID = 'upi-fraud-switch'
.\mvnw.cmd spring-boot:run
```

To see the logging publisher, start the API as usual, make a transfer of `60000.00` or more, and
look for `LoggingEventPublisher : event {...}` lines containing `TRANSACTION_COMPLETED` and
`FRAUD_FLAGGED`.

**Trade-off:** publishing after commit means an event can be lost if the application crashes
between the database commit and the publish. A transactional outbox table (an outbox row written in
the same transaction, relayed to Pub/Sub by a background worker) would close that gap and is a
possible future improvement.

## GCP setup (Pub/Sub → BigQuery)

The `gcp` profile publishes events to a Pub/Sub topic, and a BigQuery subscription writes each
message straight into a BigQuery table so events can be queried for analytics. Everything below is
created by `infra/setup-gcp.ps1`, scoped to project `upi-fraud-switch`, region `asia-south1`.

### Prerequisites

- `gcloud` installed, logged in, and `bq` on `PATH` (both ship with the Google Cloud SDK).
- Application Default Credentials for `gcloud` auth (already used to run the script).
- The signed-in account must be able to enable APIs and grant IAM roles on the project (Owner or
  equivalent).
- Billing enabled on the project.

### 1. Create the resources

From the repository root:

```powershell
.\infra\setup-gcp.ps1
```

The script is idempotent (each resource is checked before it is created, so re-running is safe) and
fails fast. It creates:

| Resource | Detail |
| --- | --- |
| APIs | enables `pubsub.googleapis.com` and `bigquery.googleapis.com` |
| Dataset | `fraud_switch` in `asia-south1` |
| Table | `fraud_switch.transaction_events`, columns matching the `TransactionEvent` JSON, partitioned by day on `occurredAt` |
| Topic | `transaction-events` |
| IAM | the Pub/Sub service agent (`service-<PROJECT_NUMBER>@gcp-sa-pubsub.iam.gserviceaccount.com`) gets `bigquery.dataEditor` and `bigquery.metadataViewer` |
| Subscription | `transaction-events-to-bq`, a BigQuery subscription with `--use-table-schema --drop-unknown-fields` |

Note: `occurredAt` is a `REQUIRED` column — BigQuery subscriptions reject a nullable `TIMESTAMP`
partition field — and the subscription is created with the `{project}:{dataset}.{table}` table
reference, which is the format `gcloud` expects.

### 2. Run the app against GCP

With the `gcp` profile the app publishes to Pub/Sub instead of logging. Start PostgreSQL as usual,
then:

```powershell
cd backend
$env:SPRING_PROFILES_ACTIVE = 'gcp'
$env:PUBSUB_PROJECT_ID = 'upi-fraud-switch'
$env:PUBSUB_TOPIC = 'transaction-events'
.\mvnw.cmd spring-boot:run
```

Database settings stay on their normal defaults (`DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`,
`DB_PASSWORD`), so it uses the local docker Postgres. Look for
`PubSubEventPublisher : Publishing events to projects/upi-fraud-switch/topics/transaction-events`
in the logs.

Send a transfer (a `60000.00` payment raises the fraud rules):

```powershell
$key = [guid]::NewGuid().ToString()
$body = @{ fromAccountNumber = 'ACC1001'; toAccountNumber = 'ACC1003'; amount = 60000.00 } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/transfers `
  -Headers @{ 'Idempotency-Key' = $key } -ContentType 'application/json' -Body $body
```

Stop the app with `Ctrl+C` so the publisher flushes its in-flight messages.

### 3. Query BigQuery

Wait ~30-60 seconds for delivery, then:

```powershell
bq query --use_legacy_sql=false --project_id=upi-fraud-switch `
  "SELECT eventType, transactionId, amount, ruleCode, severity FROM fraud_switch.transaction_events ORDER BY occurredAt DESC LIMIT 10"
```

A successful run shows a `TRANSACTION_COMPLETED` row plus a `FRAUD_FLAGGED` row per raised flag (for
the example above: `HIGH_AMOUNT` / `HIGH` and `NEW_PAYEE_LARGE_AMOUNT` / `MEDIUM`), all with the
same `transactionId`.

If nothing arrives, inspect the subscription in the console or with
`gcloud pubsub subscriptions describe transaction-events-to-bq --project upi-fraud-switch`; a
`_SUBSCRIPTION_ERROR` / BigQuery error in its dead-letter metrics explains a rejected write (for
example a schema mismatch).

### 4. Tear down after the demo

> **Warning:** `infra/teardown-gcp.ps1` deletes the subscription, topic, table and dataset (and the
> Cloud Run prerequisites listed above, but never the Cloud SQL instance). It prompts you to type
> the project ID before deleting anything. Run it when you are done with the
> demo to avoid leaving resources (and BigQuery storage cost) behind:
>
> ```powershell
> .\infra\teardown-gcp.ps1
> ```

## Cloud deployment prerequisites

The backend runs on Cloud Run against Cloud SQL (PostgreSQL) and publishes to the Pub/Sub topic
created above. This section prepares the database, secret, service account and image repository.
It does **not** deploy anything yet. Everything is scoped to project `upi-fraud-switch`, region
`asia-south1`.

### 1. Create the Cloud SQL instance manually

The Cloud SQL instance is created by hand once (outside the scripts) and is never created, resized,
stopped or deleted by them. In the console (or with `gcloud sql instances create`, PostgreSQL 16,
region `asia-south1`), create an instance named `switch-db`. Its connection name must be:

```
upi-fraud-switch:asia-south1:switch-db
```

### 2. Run the setup script

From the repository root:

```powershell
.\infra\setup-cloudrun-prereqs.ps1
```

The script is idempotent (every resource is checked before it is created, so re-running is safe) and
fails fast. It creates:

| Resource | Detail |
| --- | --- |
| APIs | enables `run`, `sqladmin`, `secretmanager`, `artifactregistry` and `cloudbuild` |
| Database | `switchdb` on the existing instance `switch-db` |
| Database user | `switch_app` with a randomly generated 32-character password |
| Secret | `switch-db-password` (Secret Manager) holding that password; the value is generated in memory and piped straight to Secret Manager, never printed, logged or written to disk |
| Service account | `switch-api-sa` with only `roles/cloudsql.client`, `roles/pubsub.publisher` (project) and `roles/secretmanager.secretAccessor` (on `switch-db-password` only) |
| Artifact Registry | Docker repository `switch-repo` in `asia-south1` |

If `switch_app` already exists the password is left alone. Pass `-RotatePassword` to reset it and add
a new secret version:

```powershell
.\infra\setup-cloudrun-prereqs.ps1 -RotatePassword
```

`infra/teardown-gcp.ps1` also deletes everything this script creates (repository, service account,
secret, database user, database) after the usual confirmation; it never touches the Cloud SQL
instance.

### 3. The `cloudrun` profile

`backend/src/main/resources/application-cloudrun.yml` connects over the Cloud SQL socket factory
(`com.google.cloud.sql:postgres-socket-factory`) and groups in the `gcp` profile, so events are
published to Pub/Sub exactly as with `gcp` (no duplicated publisher code). Flyway runs its migrations
on startup as usual.

| Environment variable | Purpose |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | `cloudrun` |
| `CLOUD_SQL_CONNECTION_NAME` | `upi-fraud-switch:asia-south1:switch-db` (printed by the script) |
| `DB_USER` | `switch_app` |
| `DB_PASSWORD` | the `switch-db-password` secret value (injected from Secret Manager; never bake it into an image) |
| `PUBSUB_PROJECT_ID` | `upi-fraud-switch` (the `gcp` publisher needs it) |
| `SEED_DEMO_DATA` | optional, default `false`. Set to `true` to insert the 5 demo accounts when the `accounts` table is empty |

The `dev` seeder never runs in the `cloudrun` profile; demo data for the cloud is opt-in only via
`SEED_DEMO_DATA=true`.

## Cloud Run deployment

`infra/deploy-cloudrun.ps1` builds the image with Cloud Build, pushes it to Artifact Registry and
deploys the **private** Cloud Run service `switch-api` in `asia-south1`.

### 1. Deploy

From the repository root:

```powershell
.\infra\deploy-cloudrun.ps1
```

The image tag defaults to the current git short SHA (`.\infra\deploy-cloudrun.ps1 -Tag v1` to
override). The script prints each step, stops at the first failure and prints the service URL.
The service is deployed with `--no-allow-unauthenticated`, the `switch-api-sa` service account,
the Cloud SQL instance attached, `DB_PASSWORD` injected from the `switch-db-password` secret, and
the `cloudrun` profile with `SEED_DEMO_DATA=true`.

Cloud Build uses the default compute service account. If the build fails with
`storage.objects.get` or `artifactregistry.repositories.uploadArtifacts` denied, grant that service
account the minimum role at the narrowest scope:

```powershell
gcloud storage buckets add-iam-policy-binding gs://upi-fraud-switch_cloudbuild `
  --project upi-fraud-switch `
  --member="serviceAccount:180347749111-compute@developer.gserviceaccount.com" `
  --role="roles/storage.objectViewer"
gcloud artifacts repositories add-iam-policy-binding switch-repo `
  --location asia-south1 --project upi-fraud-switch `
  --member="serviceAccount:180347749111-compute@developer.gserviceaccount.com" `
  --role="roles/artifactregistry.writer"
```

### 2. Call the private service

The service rejects every request without a Google identity token (`403` without one, `401` for a
bad one). Call it with an identity token; never print the token:

```powershell
$base = (gcloud run services describe switch-api --region asia-south1 --project upi-fraud-switch --format="value(status.url)").Trim()
$token = (gcloud auth print-identity-token --project upi-fraud-switch).Trim()
$headers = @{ Authorization = "Bearer $token" }

Invoke-RestMethod -Uri "$base/actuator/health" -Headers $headers
Invoke-RestMethod -Uri "$base/api/accounts" -Headers $headers

$headers['Idempotency-Key'] = [guid]::NewGuid().ToString()
$body = @{ fromAccountNumber = 'ACC1003'; toAccountNumber = 'ACC1001'; amount = 5000.00 } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri "$base/api/transfers" -Headers $headers -ContentType 'application/json' -Body $body

$headers['Idempotency-Key'] = [guid]::NewGuid().ToString()
$body = @{ fromAccountNumber = 'ACC1001'; toAccountNumber = 'ACC1003'; amount = 60000.00 } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri "$base/api/transfers" -Headers $headers -ContentType 'application/json' -Body $body
Invoke-RestMethod -Uri "$base/api/fraud-flags" -Headers $headers
```

The seed sets `ACC1001` to `50000.00`, so a `60000.00` payment from it fails with
`INSUFFICIENT_FUNDS` until it is topped up first (the `5000.00` transfer above does that). Events
are published to Pub/Sub as usual; check BigQuery after ~30-60 seconds with the query from the
GCP setup section.

### 3. Dashboard against Cloud Run

The service is private, so the dashboard sends your Google identity token itself through the
`API_BEARER_TOKEN` environment variable. From the `dashboard` directory:

```powershell
$env:API_BASE_URL = "https://switch-api-jhugctca6q-el.a.run.app"
$env:API_BEARER_TOKEN = (gcloud auth print-identity-token)
.\.venv\Scripts\python.exe -m streamlit run app.py
```

The token is read on every request, so a refreshed token is picked up without restarting, and it is
never logged or shown. It expires after about an hour: when the dashboard reports `401/403`, run the
`$env:API_BEARER_TOKEN = (gcloud auth print-identity-token)` line again and refresh the page.

`gcloud run services proxy switch-api --region asia-south1 --project upi-fraud-switch --port 8081`
(plus `$env:API_BASE_URL = 'http://localhost:8081'`) is an alternative that injects the token for
you, but it may be blocked on Windows machines with application-control policies.

### 4. Delete the Cloud Run resources

`infra/teardown-gcp.ps1` also deletes the `switch-api` service and its pushed images (after the
usual typed confirmation) before removing the repository, secret and service account.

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
