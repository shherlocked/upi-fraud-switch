<#
.SYNOPSIS
  Deletes the GCP resources created by setup-gcp.ps1.

.DESCRIPTION
  Prompts for the project ID before deleting anything. Only the resources created by
  setup-gcp.ps1, setup-cloudrun-prereqs.ps1 and deploy-cloudrun.ps1 are removed: the
  subscription, topic, table, dataset, the dataset IAM bindings granted to the Pub/Sub service
  agent, the Cloud Run service switch-api and its pushed images, and the Cloud Run
  prerequisites (database user, database, secret, service account, Artifact Registry repo).
  The Cloud SQL instance switch-db is created manually and is NEVER deleted here.
#>

$ErrorActionPreference = 'Stop'

$ProjectId = 'upi-fraud-switch'
$Region = 'asia-south1'
$Dataset = 'fraud_switch'
$Table = 'transaction_events'
$Topic = 'transaction-events'
$Subscription = 'transaction-events-to-bq'
$Instance = 'switch-db'
$Database = 'switchdb'
$DbUser = 'switch_app'
$SecretId = 'switch-db-password'
$ServiceAccountEmail = "switch-api-sa@$ProjectId.iam.gserviceaccount.com"
$Repository = 'switch-repo'
$RunService = 'switch-api'

$answer = Read-Host "This deletes the Pub/Sub subscription/topic, the $Dataset dataset, the Cloud Run service $RunService and its images, the Cloud SQL database/user and Cloud Run prerequisites (secret, service account, Artifact Registry repo) in $ProjectId. It never deletes the $Instance Cloud SQL instance. Type the project ID to continue"
if ($answer -ne $ProjectId) {
	Write-Host "Confirmation did not match. Nothing was deleted."
	exit 1
}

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

$subExists = (& $Gcloud pubsub subscriptions describe $Subscription --project $ProjectId 2>$null)
if ($LASTEXITCODE -eq 0) {
	Invoke-Step "Deleting subscription $Subscription" {
		& $Gcloud pubsub subscriptions delete $Subscription --project $ProjectId --quiet
	}
}
else {
	Write-Host "==> Subscription $Subscription not found, skipping"
}

$topicExists = (& $Gcloud pubsub topics describe $Topic --project $ProjectId 2>$null)
if ($LASTEXITCODE -eq 0) {
	Invoke-Step "Deleting topic $Topic" {
		& $Gcloud pubsub topics delete $Topic --project $ProjectId --quiet
	}
}
else {
	Write-Host "==> Topic $Topic not found, skipping"
}

$tableExists = (& $Bq show --project_id=$ProjectId --format=json "$Dataset.$Table" 2>$null)
if ($tableExists) {
	Invoke-Step "Deleting table $Dataset.$Table" {
		& $Bq --project_id=$ProjectId rm --table --force "$Dataset.$Table"
	}
}
else {
	Write-Host "==> Table $Dataset.$Table not found, skipping"
}

$datasetExists = (& $Bq show --project_id=$ProjectId --format=json $Dataset 2>$null)
if ($datasetExists) {
	Invoke-Step "Deleting dataset $Dataset" {
		& $Bq --project_id=$ProjectId rm --dataset --force $Dataset
	}
}
else {
	Write-Host "==> Dataset $Dataset not found, skipping"
}

# --- Cloud Run service and its images (deploy-cloudrun.ps1) ---
# Deleted first: the service references the image repo, secret and service account below.

if ((& $Gcloud run services describe $RunService --region $Region --project $ProjectId 2>$null)) {
	Invoke-Step "Deleting Cloud Run service $RunService" {
		& $Gcloud run services delete $RunService --region $Region --project $ProjectId --quiet
	}
}
else {
	Write-Host "==> Cloud Run service $RunService not found, skipping"
}

$imageDigests = @(& $Gcloud artifacts docker images list "$Region-docker.pkg.dev/$ProjectId/$Repository/$RunService" --project $ProjectId --include-tags --format="value(version)" 2>$null | Where-Object { $_ })
if ($imageDigests.Count -gt 0) {
	Invoke-Step "Deleting $($imageDigests.Count) pushed image(s) of $RunService from $Repository" {
		foreach ($digest in $imageDigests) {
			& $Gcloud artifacts docker images delete $digest --project $ProjectId --delete-tags --quiet
			if ($LASTEXITCODE -ne 0) {
				throw "Failed to delete image $digest"
			}
		}
	}
}
else {
	Write-Host "==> No pushed images of $RunService found, skipping"
}

# --- Cloud Run prerequisites (setup-cloudrun-prereqs.ps1) ---
# The Cloud SQL instance itself is never touched.

if ((& $Gcloud artifacts repositories describe $Repository --location $Region --project $ProjectId 2>$null)) {
	Invoke-Step "Deleting Artifact Registry repository $Repository" {
		& $Gcloud artifacts repositories delete $Repository --location $Region --project $ProjectId --quiet
	}
}
else {
	Write-Host "==> Repository $Repository not found, skipping"
}

if ((& $Gcloud iam service-accounts describe $ServiceAccountEmail --project $ProjectId 2>$null)) {
	Invoke-Step "Deleting service account $ServiceAccountEmail" {
		& $Gcloud iam service-accounts delete $ServiceAccountEmail --project $ProjectId --quiet
	}
}
else {
	Write-Host "==> Service account $ServiceAccountEmail not found, skipping"
}

if ((& $Gcloud secrets describe $SecretId --project $ProjectId 2>$null)) {
	Invoke-Step "Deleting secret $SecretId" {
		& $Gcloud secrets delete $SecretId --project $ProjectId --quiet
	}
}
else {
	Write-Host "==> Secret $SecretId not found, skipping"
}

if ((& $Gcloud sql users list --instance $Instance --project $ProjectId --format="value(name)" --filter="name=$DbUser" 2>$null)) {
	Invoke-Step "Deleting database user $DbUser on $Instance" {
		& $Gcloud sql users delete $DbUser --instance $Instance --project $ProjectId --quiet
	}
}
else {
	Write-Host "==> Database user $DbUser not found, skipping"
}

if ((& $Gcloud sql databases describe $Database --instance $Instance --project $ProjectId 2>$null)) {
	Invoke-Step "Deleting database $Database on $Instance" {
		& $Gcloud sql databases delete $Database --instance $Instance --project $ProjectId --quiet
	}
}
else {
	Write-Host "==> Database $Database not found, skipping"
}

Write-Host ""
Write-Host "Teardown complete."
