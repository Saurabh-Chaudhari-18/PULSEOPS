<#
.SYNOPSIS
  Creates deployment/.env from .env.example with four new cryptographically random secrets.
  Never overwrites an existing .env. The secrets are written only to the file, never printed.

.EXAMPLE
  ./init-env.ps1              # email verification on (needs smtp.env)
  ./init-env.ps1 -NoEmail     # private install without SMTP
#>
param([switch]$NoEmail)
$ErrorActionPreference = "Stop"
$here = $PSScriptRoot
$target = Join-Path $here ".env"
if (Test-Path $target) { throw ".env already exists in $here - delete it first if you really want new secrets (existing data needs the old database password)." }

function New-Secret {
    $bytes = New-Object byte[] 48
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    [Convert]::ToBase64String($bytes)
}

$secrets = @("POSTGRES_SUPERUSER_PASSWORD", "PULSEOPS_DB_PASSWORD", "PULSEOPS_JWT_SECRET", "PULSEOPS_ML_SECRET")
$lines = foreach ($line in Get-Content (Join-Path $here ".env.example")) {
    $name = ($line -split "=", 2)[0]
    if ($secrets -contains $name -and $line -eq "$name=") { "$name=$(New-Secret)" }
    elseif ($NoEmail -and $name -eq "PULSEOPS_REQUIRE_EMAIL_VERIFICATION") { "PULSEOPS_REQUIRE_EMAIL_VERIFICATION=false" }
    else { $line }
}
# UTF-8 without BOM and LF endings, which Docker Compose reads reliably.
[IO.File]::WriteAllText($target, (($lines -join "`n") + "`n"))
Write-Host "Created $target with new random secrets."
if ($NoEmail) { Write-Host "Email verification is OFF (no SMTP)." } else { Write-Host "Email verification is ON: copy smtp.env.example to smtp.env and fill it in." }
