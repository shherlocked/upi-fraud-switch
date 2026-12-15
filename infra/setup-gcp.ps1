<#
.SYNOPSIS
  Creates the GCP resources for the Pub/Sub -> BigQuery event pipeline.

.DESCRIPTION
  Idempotent: every resource is checked before it is created, so the script is safe to re-run.
  Fails fast: any gcloud/bq failure stops the script immediately.

  Resources (project upi-fraud-switch):
    * APIs: pubsub.googleapis.com, bigquery.googleapis.com
    * BigQuery dataset fraud_switch (asia-south1)
    * BigQuery table fraud_switch.transaction_events (partitioned by day on occurredAt)
    * Pub/Sub topic transaction-events
    * Dataset IAM for the Pub/Sub service agent (bigquery.dataEditor, bigquery.metadataViewer)
    * BigQuery subscription transaction-events-to-bq
#>

$ErrorActionPreference = 'Stop'

$ProjectId = 'upi-fraud-switch'
$Region = 'asia-south1'
$Dataset = 'fraud_switch'
$Table = 'transaction_events'
$Topic = 'transaction-events'
$Subscription = 'transaction-events-to-bq'

# --project is passed explicitly on every gcloud/bq call; never touch another project.
$Gcloud = 'gcloud'
$Bq = 'bq'

function Invoke-Step {
	param([string]$Message, [scriptblock]$Action)
	Write-Host ""
	Write-Host "==> $Message"
	& $Action
	if ($LASTEXITCODE -ne 0) {
		throw "Step failed: $Message (exit code $LASTEXITCODE)"
	}
}

function Test-BqResource {
	param([string]$Resource)
	$null = cmd /c "bq show --project_id=$ProjectId --format=json $Resource 2>nul"
	return ($LASTEXITCODE -eq 0)
}

# Runs a gcloud "describe" probe and returns $true when the resource exists. Routed through
# cmd.exe so gcloud's NOT_FOUND stderr is not turned into a terminating PowerShell error.
function Test-GcloudResource {
	param([string[]]$Arguments)
	$null = cmd /c "$Gcloud $($Arguments -join ' ') 2>nul"
	return ($LASTEXITCODE -eq 0)
}

if (-not (Get-Command $Gcloud -ErrorAction SilentlyContinue)) {
	throw "gcloud was not found on PATH."
}

$ProjectNumber = (& $Gcloud projects describe $ProjectId --project $ProjectId --format="value(projectNumber)")
if ($LASTEXITCODE -ne 0 -or -not $ProjectNumber) {
	throw "Could not read the project number for $ProjectId."
}
$ProjectNumber = $ProjectNumber.Trim()
Write-Host "Project $ProjectId (number $ProjectNumber), region $Region"

# a. Enable the APIs. Enabling an already-enabled API is a no-op, so this is idempotent.
Invoke-Step "Enabling APIs pubsub.googleapis.com and bigquery.googleapis.com" {
	& $Gcloud services enable pubsub.googleapis.com bigquery.googleapis.com --project $ProjectId
}

# b. BigQuery dataset.
if (Test-BqResource $Dataset) {
	Write-Host "==> Dataset $Dataset already exists, skipping"
}
else {
	Invoke-Step "Creating dataset $Dataset in $Region" {
		& $Bq --project_id=$ProjectId mk --location=$Region --dataset $Dataset
	}
}

# c. Table matching the TransactionEvent JSON fields. Nullable columns match the nullable record
# fields (failureReason, ruleCode, severity, reason). occurredAt is REQUIRED: BigQuery subscriptions
# with --use-table-schema reject a nullable TIMESTAMP partition field. Partitioned by day on occurredAt.
$schemaFile = Join-Path $PSScriptRoot 'transaction_events.schema.json'

$global:LASTEXITCODE = 0
$tableExists = Test-BqResource "$Dataset.$Table"
if ($tableExists) {
	Write-Host "==> Table $Dataset.$Table already exists, skipping"
}
else {
	Invoke-Step "Creating table $Dataset.$Table (partitioned by day on occurredAt)" {
		& $Bq --project_id=$ProjectId mk `
			--table `
			--schema $schemaFile `
			--time_partitioning_field occurredAt `
			--time_partitioning_type DAY `
			"$Dataset.$Table"
	}
}

# d. Pub/Sub topic.
if (Test-GcloudResource @('pubsub', 'topics', 'describe', $Topic, '--project', $ProjectId)) {
	Write-Host "==> Topic $Topic already exists, skipping"
}
else {
	Invoke-Step "Creating topic $Topic" {
		& $Gcloud pubsub topics create $Topic --project $ProjectId
	}
}

# e. Pub/Sub service agent needs BigQuery data + metadata access to write via a BQ subscription.
#    This also creates the service agent if it does not exist yet.
$ServiceAgent = "service-$ProjectNumber@gcp-sa-pubsub.iam.gserviceaccount.com"
Invoke-Step "Granting bigquery.dataEditor to $ServiceAgent on $Dataset" {
	& $Gcloud projects add-iam-policy-binding $ProjectId `
		--project $ProjectId `
		--member "serviceAccount:$ServiceAgent" `
		--role "roles/bigquery.dataEditor" `
		--condition=None `
		--format=none
}
Invoke-Step "Granting bigquery.metadataViewer to $ServiceAgent on $Dataset" {
	& $Gcloud projects add-iam-policy-binding $ProjectId `
		--project $ProjectId `
		--member "serviceAccount:$ServiceAgent" `
		--role "roles/bigquery.metadataViewer" `
		--condition=None `
		--format=none
}

# f. BigQuery subscription writing the raw message JSON into the table. gcloud requires the
#    "{project}:{dataset}.{table}" table reference format (not a projects/... resource path).
if (Test-GcloudResource @('pubsub', 'subscriptions', 'describe', $Subscription, '--project', $ProjectId)) {
	Write-Host "==> Subscription $Subscription already exists, skipping"
}
else {
	Invoke-Step "Creating BigQuery subscription $Subscription on $Topic" {
		& $Gcloud pubsub subscriptions create $Subscription `
			--project $ProjectId `
			--topic $Topic `
			--bigquery-table "${ProjectId}:${Dataset}.${Table}" `
			--use-table-schema `
			--drop-unknown-fields
	}
}

Write-Host ""
Write-Host "Done. Topic $Topic -> table $ProjectId`:$Dataset.$Table via subscription $Subscription."
