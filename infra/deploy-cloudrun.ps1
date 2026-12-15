<#
.SYNOPSIS
  Builds the backend image with Cloud Build and deploys it to Cloud Run as a private service.

.DESCRIPTION
  Two steps, each printed before it runs, and the script stops at the first failure:

    1. Build backend/ with Cloud Build and push the image to Artifact Registry.
    2. Deploy (or update) the Cloud Run service switch-api in asia-south1.

  The service stays private: --no-allow-unauthenticated, so callers need an identity token.
  The Cloud SQL instance switch-db is only attached (--add-cloudsql-instances); it is never
  created or changed. The database password is injected from Secret Manager at run time and
  never printed or stored by this script.

.PARAMETER Tag
  Image tag to build. Defaults to the current git short SHA.

.EXAMPLE
  .\infra\deploy-cloudrun.ps1
  .\infra\deploy-cloudrun.ps1 -Tag v1
#>

param(
	[string]$Tag
)

$ErrorActionPreference = 'Stop'

$ProjectId = 'upi-fraud-switch'
$Region = 'asia-south1'
$ServiceName = 'switch-api'
$ServiceAccountEmail = "switch-api-sa@$ProjectId.iam.gserviceaccount.com"
$Repository = 'switch-repo'
$ImageRepo = "$Region-docker.pkg.dev/$ProjectId/$Repository/$ServiceName"
$CloudSqlConnectionName = "$ProjectId`:$Region`:switch-db"
$SecretId = 'switch-db-password'
$Topic = 'transaction-events'

$Gcloud = 'gcloud'

function Invoke-Step {
	param([string]$Message, [scriptblock]$Action)
	Write-Host ""
	Write-Host "==> $Message"
	& $Action
	if ($LASTEXITCODE -ne 0) {
		throw "Step failed: $Message (exit code $LASTEXITCODE)"
	}
}

if (-not $Tag) {
	$Tag = (& git rev-parse --short HEAD).Trim()
	if ($LASTEXITCODE -ne 0 -or -not $Tag) {
		throw "Could not read the git short SHA. Pass -Tag explicitly."
	}
}

$Image = "$($ImageRepo):$Tag"
Write-Host "Project $ProjectId, region $Region, service $ServiceName"
Write-Host "Image   $Image"

$RepoRoot = Split-Path -Parent $PSScriptRoot
$BackendDir = Join-Path $RepoRoot 'backend'

# 1. Build and push with Cloud Build.
# Cloud Build builds backend/Dockerfile by default and pushes the tagged image.
Invoke-Step "Building $Image with Cloud Build" {
	& $Gcloud builds submit $BackendDir --project $ProjectId --tag $Image
}

# 2. Deploy (idempotent: creates the service or rolls out a new revision).
$envs = @(
	"SPRING_PROFILES_ACTIVE=cloudrun",
	"CLOUD_SQL_CONNECTION_NAME=$CloudSqlConnectionName",
	"DB_USER=switch_app",
	"PUBSUB_PROJECT_ID=$ProjectId",
	"PUBSUB_TOPIC=$Topic",
	"SEED_DEMO_DATA=true"
) -join ','

Invoke-Step "Deploying Cloud Run service $ServiceName (private) with $Image" {
	& $Gcloud run deploy $ServiceName `
		--project $ProjectId `
		--region $Region `
		--image $Image `
		--service-account $ServiceAccountEmail `
		--no-allow-unauthenticated `
		--add-cloudsql-instances $CloudSqlConnectionName `
		--set-secrets "DB_PASSWORD=$($SecretId):latest" `
		--set-env-vars $envs `
		--memory 1Gi `
		--cpu 1 `
		--cpu-boost `
		--min-instances 0 `
		--max-instances 2 `
		--quiet
}

Invoke-Step "Reading the service URL" {
	$global:ServiceUrl = (& $Gcloud run services describe $ServiceName --project $ProjectId --region $Region --format="value(status.url)")
	if ($LASTEXITCODE -ne 0 -or -not $global:ServiceUrl) {
		throw "Could not read the URL of $ServiceName."
	}
}

Write-Host ""
Write-Host "Done."
Write-Host "  Service URL = $($ServiceUrl.Trim())"
Write-Host "  The service is private; call it with an identity token:"
Write-Host "    gcloud run services proxy $ServiceName --region $Region --project $ProjectId --port 8081"
