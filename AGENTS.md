# Project
Cloud-native banking transaction switch with real-time fraud flagging, built as a portfolio project.
Core flow: REST API receives a transfer -> ledger in PostgreSQL (with idempotency) -> rule-based fraud flags -> events published to Pub/Sub -> analytics in BigQuery -> Streamlit dashboard -> deployed on Google Cloud Run with GitHub Actions CI/CD.

# Tech stack
- Backend: Java 21, Spring Boot 3.x, Maven (use the ./mvnw wrapper, never a global mvn)
- Database: PostgreSQL 16 running in Docker via docker-compose; schema managed with Flyway migrations
- Tests: JUnit 5 (use Testcontainers only if needed)
- Dashboard: Python 3.12 + Streamlit, in /dashboard
- Cloud: GCP (Cloud Run, Pub/Sub, BigQuery) added later

# Working rules
- Do ONE task per prompt. Do not add features that were not requested.
- Keep the code simple and readable; add short comments explaining non-obvious decisions.
- After every change, run the relevant tests/build and show the result before committing.
- Never commit secrets, API keys, or .env files. Keep a proper .gitignore.
- Use Windows PowerShell syntax for all terminal commands.
- You may run gcloud and bq commands only for project upi-fraud-switch (region asia-south1), always passing --project explicitly, one command at a time, and only for resources listed in the current task. Never create Cloud SQL, compute VMs, GKE or any resource not named in the task. Never delete resources unless the task says so.
- Cloud deployment prerequisites (Cloud Run task only): for project upi-fraud-switch you may additionally manage the APIs run/sqladmin/secretmanager/artifactregistry/cloudbuild, the database `switchdb` and user `switch_app` on the existing (manually created) instance `switch-db`, the Secret Manager secret `switch-db-password`, the service account `switch-api-sa` with only roles/cloudsql.client, roles/pubsub.publisher and roles/secretmanager.secretAccessor, and the Artifact Registry Docker repo `switch-repo` in asia-south1. The Cloud SQL instance itself must never be created, resized, stopped or deleted. Never print, file or commit passwords; generate them in a PowerShell variable and pipe them straight to Secret Manager.
- Cloud Run deploy task only: for project upi-fraud-switch you may additionally run `gcloud builds submit`, `gcloud run deploy/describe/services proxy/logs read`, `gcloud auth print-identity-token`, and `gcloud auth configure-docker asia-south1-docker.pkg.dev` (local Docker fallback), always with `--project upi-fraud-switch`. Any IAM change must be limited to the minimum role needed, explained to the user before running, and must never be Owner, Editor or any primitive role. The Cloud Run service must stay private: never `--allow-unauthenticated`, never grant `allUsers` or `allAuthenticatedUsers`.
- You may run `git push origin main`, but only after the build/tests pass and the commit is made. Never force-push.

# Commit rules
- Commit after each completed task, using Conventional Commits (e.g. feat:, fix:, chore:, docs:, test:).
- Commit only when the build/tests pass.
- After each commit, push to origin main.

# Docs
- Keep README.md updated with how to run the project locally.
