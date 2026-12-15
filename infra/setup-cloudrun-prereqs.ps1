<#
.SYNOPSIS
  Prepares the Cloud SQL connection, secret, service account and Artifact Registry repo for Cloud Run.

.DESCRIPTION
  Idempotent: every resource is checked before it is created, so the script is safe to re-run.
  Fails fast: any gcloud failure stops the script immediately.

  The Cloud SQL instance is created manually by the user and is never created/changed/deleted here.

  Resources (project upi-fraud-switch, region asia-south1):
    * APIs: run, sqladmin, secretmanager, artifactregistry, cloudbuild
    * Database switchdb on the existing instance switch-db
    * Database user switch_app (random 32-char password)
    * Secret Manager secret switch-db-password holding that password
    * Service account switch-api-sa with roles/cloudsql.client, roles/pubsub.publisher and
      roles/secretmanager.secretAccessor (on the one secret only)
    * Artifact Registry Docker repository switch-repo (asia-south1)

.PARAMETER RotatePassword
  Reset the switch_app password and add a new version to switch-db-password.

.EXAMPLE
  .\infra\setup-cloudrun-prereqs.ps1
  .\infra\setup-cloudrun-prereqs.ps1 -RotatePassword
#>

param(
	[switch]$RotatePassword
)

$ErrorActionPreference = 'Stop'

$ProjectId = 'upi-fraud-switch'
$Region = 'asia-south1'
$Instance = 'switch-db'
$Database = 'switchdb'
$DbUser = 'switch_app'
$SecretId = 'switch-db-password'
$ServiceAccountId = 'switch-api-sa'
$ServiceAccountEmail = "$ServiceAccountId@$ProjectId.iam.gserviceaccount.com"
$Repository = 'switch-repo'
$Apis = @(
	'run.googleapis.com',
	'sqladmin.googleapis.com',
	'secretmanager.googleapis.com',
	'artifactregistry.googleapis.com',
	'cloudbuild.googleapis.com'
)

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

# Runs a gcloud "describe"/"list" probe and returns $true when the resource exists. Routed through
# cmd.exe so gcloud's NOT_FOUND stderr is not turned into a terminating PowerShell error.
function Test-GcloudResource {
	param([string[]]$Arguments)
	$null = cmd /c "$Gcloud $($Arguments -join ' ') 2>nul"
	return ($LASTEXITCODE -eq 0)
}

# Cryptographically random alphanumeric password (no characters that need shell/SQL quoting).
function New-RandomPassword {
	$charset = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789'
	$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
	try {
		$bytes = New-Object byte[] 32
		$rng.GetBytes($bytes)
		# Rejection-free mapping is fine here: 256 % 62 skew is negligible for 32 chars.
		-join ($bytes | ForEach-Object { $charset[$_ % $charset.Length] })
	}
	finally {
		$rng.Dispose()
	}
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
Invoke-Step "Enabling APIs $($Apis -join ', ')" {
	& $Gcloud services enable @Apis --project $ProjectId
}

# b. The Cloud SQL instance must already exist. Never create it.
Invoke-Step "Verifying Cloud SQL instance $Instance exists" {
	$global:CloudSqlConnectionName = (& $Gcloud sql instances describe $Instance --project $ProjectId --format="value(connectionName)")
	if ($LASTEXITCODE -ne 0 -or -not $global:CloudSqlConnectionName) {
		throw "Cloud SQL instance $Instance was not found in $ProjectId. Create it manually first; this script never creates instances."
	}
	$global:CloudSqlConnectionName = $global:CloudSqlConnectionName.Trim()
}
Write-Host "==> Connection name: $CloudSqlConnectionName"

# c. Database.
if (Test-GcloudResource @('sql', 'databases', 'describe', $Database, '--instance', $Instance, '--project', $ProjectId)) {
	Write-Host "==> Database $Database already exists, skipping"
}
else {
	Invoke-Step "Creating database $Database on $Instance" {
		& $Gcloud sql databases create $Database --instance $Instance --project $ProjectId
	}
}

# d. Database user + secret. The password is generated in memory and written to Secret Manager
#    through a temp file that is deleted immediately (gcloud.cmd on Windows hangs on stdin pipes).
#    It is never echoed or logged.
$userExists = Test-GcloudResource @('sql', 'users', 'list', '--instance', $Instance, '--project', $ProjectId, '--format', '"value(name)"', '--filter', '"name=$DbUser"')
$secretExists = Test-GcloudResource @('secrets', 'describe', $SecretId, '--project', $ProjectId)

if ($userExists -and -not $RotatePassword) {
	Write-Host "==> Database user $DbUser already exists, skipping (use -RotatePassword to reset)"
	if (-not $secretExists) {
		throw "User $DbUser exists but secret $SecretId is missing. Re-run with -RotatePassword to set a new password."
	}
}
else {
	$password = New-RandomPassword
	try {
		if ($userExists) {
			Invoke-Step "Resetting password for database user $DbUser" {
				& $Gcloud sql users set-password $DbUser --instance $Instance --project $ProjectId --password $password
			}
		}
		else {
			Invoke-Step "Creating database user $DbUser" {
				& $Gcloud sql users create $DbUser --instance $Instance --project $ProjectId --password $password
			}
		}

		$passwordFile = Join-Path ([System.IO.Path]::GetTempPath()) ("switch-db-password-$(New-Guid).tmp")
		[System.IO.File]::WriteAllText($passwordFile, $password, (New-Object System.Text.UTF8Encoding($false)))
		try {
			if ($secretExists) {
				Invoke-Step "Adding new version to secret $SecretId" {
					& $Gcloud secrets versions add $SecretId --project $ProjectId --data-file=$passwordFile
				}
			}
			else {
				Invoke-Step "Creating secret $SecretId with the generated password" {
					& $Gcloud secrets create $SecretId --project $ProjectId --replication-policy=automatic --data-file=$passwordFile
				}
			}
		}
		finally {
			Remove-Item -LiteralPath $passwordFile -Force -ErrorAction SilentlyContinue
		}
	}
	finally {
		$password = $null
		[System.GC]::Collect()
	}
}

# e. Service account with only the three roles it needs.
if (Test-GcloudResource @('iam', 'service-accounts', 'describe', $ServiceAccountEmail, '--project', $ProjectId)) {
	Write-Host "==> Service account $ServiceAccountEmail already exists, skipping"
}
else {
	Invoke-Step "Creating service account $ServiceAccountEmail" {
		& $Gcloud iam service-accounts create $ServiceAccountId `
			--project $ProjectId `
			--display-name "switch-api Cloud Run runtime"
	}
}

# cloudsql.client and pubsub.publisher are project-level; adding an existing binding is a no-op.
Invoke-Step "Granting roles/cloudsql.client to $ServiceAccountEmail" {
	& $Gcloud projects add-iam-policy-binding $ProjectId `
		--project $ProjectId `
		--member "serviceAccount:$ServiceAccountEmail" `
		--role "roles/cloudsql.client" `
		--condition=None `
		--format=none
}
Invoke-Step "Granting roles/pubsub.publisher to $ServiceAccountEmail" {
	& $Gcloud projects add-iam-policy-binding $ProjectId `
		--project $ProjectId `
		--member "serviceAccount:$ServiceAccountEmail" `
		--role "roles/pubsub.publisher" `
		--condition=None `
		--format=none
}

# secretAccessor is scoped to the single secret, not the whole project.
$secretAccessorMember = "serviceAccount:$ServiceAccountEmail"
$existingBindings = (& $Gcloud secrets get-iam-policy $SecretId --project $ProjectId --format=json) | ConvertFrom-Json
$hasSecretAccessor = $false
foreach ($binding in $existingBindings.bindings) {
	if ($binding.role -eq 'roles/secretmanager.secretAccessor' -and $binding.members -contains $secretAccessorMember) {
		$hasSecretAccessor = $true
	}
}
if ($hasSecretAccessor) {
	Write-Host "==> $ServiceAccountEmail already has roles/secretmanager.secretAccessor on $SecretId, skipping"
}
else {
	Invoke-Step "Granting roles/secretmanager.secretAccessor to $ServiceAccountEmail on secret $SecretId" {
		& $Gcloud secrets add-iam-policy-binding $SecretId `
			--project $ProjectId `
			--member $secretAccessorMember `
			--role "roles/secretmanager.secretAccessor"
	}
}

# f. Artifact Registry Docker repository.
if (Test-GcloudResource @('artifacts', 'repositories', 'describe', $Repository, '--location', $Region, '--project', $ProjectId)) {
	Write-Host "==> Repository $Repository already exists, skipping"
}
else {
	Invoke-Step "Creating Artifact Registry repository $Repository in $Region" {
		& $Gcloud artifacts repositories create $Repository `
			--project $ProjectId `
			--location $Region `
			--repository-format docker `
			--description "switch-api container images"
	}
}

Write-Host ""
Write-Host "Done."
Write-Host "  CLOUD_SQL_CONNECTION_NAME = $CloudSqlConnectionName"
Write-Host "  DB_USER                   = $DbUser"
Write-Host "  DB_PASSWORD               = Secret Manager secret '$SecretId' (value never printed)"
Write-Host "  image repo                = $Region-docker.pkg.dev/$ProjectId/$Repository"
