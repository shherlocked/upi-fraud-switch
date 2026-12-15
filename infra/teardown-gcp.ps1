<#
.SYNOPSIS
  Deletes the GCP resources created by setup-gcp.ps1.

.DESCRIPTION
  Prompts for the project ID before deleting anything. Only the resources created by
  setup-gcp.ps1 are removed: the subscription, topic, table, dataset, and the dataset IAM
  bindings granted to the Pub/Sub service agent.
#>

$ErrorActionPreference = 'Stop'

$ProjectId = 'upi-fraud-switch'
$Dataset = 'fraud_switch'
$Table = 'transaction_events'
$Topic = 'transaction-events'
$Subscription = 'transaction-events-to-bq'

$answer = Read-Host "This deletes the Pub/Sub subscription/topic and the $Dataset dataset in $ProjectId. Type the project ID to continue"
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

Write-Host ""
Write-Host "Teardown complete."
