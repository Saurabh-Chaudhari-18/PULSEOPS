<#
.SYNOPSIS
  Starts everything PulseOps needs for development on Windows, in one command: the database
  container, the ML service and the web app, each in its own window. The backend runs from
  IntelliJ as before; the script tells you when it is up.

.DESCRIPTION
  DEVELOPMENT ONLY.
  - Database: starts Docker Desktop if needed, then the "pulseops-pg" container (port 5433). If the
    container does not exist yet, it is created with the development databases and role.
  - ML service: creates ml-service\.venv and installs its packages the first time, then runs it on
    port 8500 in a new window. Its shared secret is taken from $env:PULSEOPS_ML_SECRET, else from
    the PulseOpsApplication run configuration in IntelliJ (.idea\workspace.xml), else asked for.
    The secret is passed through the environment, never on a command line.
  - Web app: runs "npm install" the first time, then "npm run dev" on port 5173 in a new window,
    pointed at the backend's port.

.EXAMPLE
  .\scripts\start-dev.ps1
  .\scripts\start-dev.ps1 -BackendPort 8080
  .\scripts\start-dev.ps1 -SkipMl
  .\scripts\start-dev.ps1 -Stop
#>
param(
    [int]$BackendPort = 18080,
    [string]$Container = "pulseops-pg",
    [int]$DatabasePort = 5433,
    [switch]$SkipMl,
    [switch]$SkipWeb,
    # Stops the ML service, the web app and the database container (the backend stops in IntelliJ).
    [switch]$Stop
)
# Native commands (docker) write to stderr when they fail; with "Stop", Windows PowerShell 5.1 would
# turn that into a script error. Failures are checked through $LASTEXITCODE and thrown explicitly.
$ErrorActionPreference = "Continue"
$root = Split-Path -Parent $PSScriptRoot

function Say([string]$text) { Write-Host $text }
function Ok([string]$text) { Write-Host "  OK  $text" -ForegroundColor Green }
function Warn([string]$text) { Write-Host "  !!  $text" -ForegroundColor Yellow }

function Test-Url([string]$url) {
    try {
        $r = Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 3 -ErrorAction Stop
        return $r.StatusCode -ge 200 -and $r.StatusCode -lt 500
    } catch {
        return $false
    }
}

function Wait-Url([string]$url, [int]$seconds) {
    $deadline = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $deadline) {
        if (Test-Url $url) { return $true }
        Start-Sleep -Seconds 2
    }
    return $false
}

# A new PowerShell window running $script. Encoded, so quotes and line breaks reach it intact.
function Start-Window([string]$script) {
    $encoded = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($script))
    Start-Process powershell -ArgumentList "-NoExit", "-ExecutionPolicy", "Bypass", "-EncodedCommand", $encoded | Out-Null
}

function Stop-Port([int]$port, [string]$what) {
    $owners = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue |
        Select-Object -ExpandProperty OwningProcess -Unique
    if (-not $owners) { Say "  --  $what was not running"; return }
    foreach ($id in $owners) { Stop-Process -Id $id -Force -ErrorAction SilentlyContinue }
    Ok "$what stopped"
}

if ($Stop) {
    Say "Stopping PulseOps development services..."
    Stop-Port 8500 "ML service (port 8500)"
    Stop-Port 5173 "Web app (port 5173)"
    docker stop $Container 2>$null | Out-Null
    if ($LASTEXITCODE -eq 0) { Ok "Database container $Container stopped (its data is kept)" }
    Say "Stop the backend with the red Stop button in IntelliJ."
    exit 0
}

Say "Starting PulseOps for development in $root"
Say ""

# 1. Database --------------------------------------------------------------------------------
Say "1/4 Database"
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    throw "Docker is not installed or not on PATH. Install Docker Desktop, then run this script again."
}
docker info 2>$null | Out-Null
if ($LASTEXITCODE -ne 0) {
    $desktop = Join-Path $env:ProgramFiles "Docker\Docker\Docker Desktop.exe"
    if (-not (Test-Path $desktop)) { throw "Docker is not running. Start Docker Desktop, then run this script again." }
    Say "  ..  starting Docker Desktop (this can take a minute)"
    Start-Process $desktop | Out-Null
    $deadline = (Get-Date).AddSeconds(150)
    do {
        Start-Sleep -Seconds 3
        docker info 2>$null | Out-Null
    } while ($LASTEXITCODE -ne 0 -and (Get-Date) -lt $deadline)
    if ($LASTEXITCODE -ne 0) { throw "Docker Desktop did not start in time. Open it, wait for 'Engine running', and run this again." }
}
$exists = docker ps -a --filter "name=^/$Container$" --format "{{.Names}}"
if (-not $exists) {
    Say "  ..  creating the $Container container on port $DatabasePort (first time only)"
    docker run -d --name $Container -e POSTGRES_PASSWORD=postgres -p "${DatabasePort}:5432" postgres:16-alpine | Out-Null
    $created = $true
} else {
    docker start $Container | Out-Null
    $created = $false
}
$deadline = (Get-Date).AddSeconds(60)
do {
    Start-Sleep -Seconds 1
    docker exec $Container pg_isready -U postgres 2>$null | Out-Null
} while ($LASTEXITCODE -ne 0 -and (Get-Date) -lt $deadline)
if ($LASTEXITCODE -ne 0) { throw "The database did not become ready. See: docker logs $Container" }
if ($created) {
    docker exec $Container psql -U postgres -c "CREATE ROLE pulseops_app LOGIN PASSWORD 'dev_only_password'" `
        -c "CREATE DATABASE pulseops_dev OWNER pulseops_app" -c "CREATE DATABASE pulseops_it OWNER pulseops_app" | Out-Null
}
Ok "PostgreSQL ready on localhost:$DatabasePort"

# 2. ML service ------------------------------------------------------------------------------
Say "2/4 ML service"
if ($SkipMl) {
    Say "  --  skipped (-SkipMl): anomaly detection, incidents and replay need it"
} elseif (Test-Url "http://localhost:8500/health") {
    Ok "already running on port 8500"
} else {
    $secret = $env:PULSEOPS_ML_SECRET
    if (-not $secret) {
        $workspace = Join-Path $root ".idea\workspace.xml"
        if (Test-Path $workspace) {
            try {
                [xml]$ws = Get-Content $workspace -Raw -ErrorAction Stop
                $node = $ws.SelectNodes("//env[@name='PULSEOPS_ML_SECRET']") | Select-Object -First 1
                if ($node) { $secret = $node.GetAttribute("value") }
            } catch {
                $secret = $null
            }
        }
    }
    if (-not $secret) {
        $secure = Read-Host "PULSEOPS_ML_SECRET (the same value as the backend's)" -AsSecureString
        $secret = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
    }
    $hadSecret = [bool]$env:PULSEOPS_ML_SECRET
    $env:PULSEOPS_ML_SECRET = $secret          # inherited by the new window, never on its command line
    $ml = Join-Path $root "ml-service"
    $command = @"
`$Host.UI.RawUI.WindowTitle = 'PulseOps ML service (port 8500)'
Set-Location '$ml'
`$python = if (Get-Command python -ErrorAction SilentlyContinue) { 'python' } else { 'py' }
if (-not (Test-Path .venv)) { Write-Host 'Creating .venv (first time only)...'; & `$python -m venv .venv }
. .\.venv\Scripts\Activate.ps1
# Packages are installed again only when the requirements change (after pulling new code).
`$wanted = (Get-FileHash requirements.txt).Hash + (Get-FileHash requirements-dev.txt).Hash
if ((Get-Content .venv\.pulseops-installed -ErrorAction SilentlyContinue) -ne `$wanted) {
  Write-Host 'Installing packages...'
  pip install -r requirements-dev.txt
  if (`$LASTEXITCODE -eq 0) { Set-Content .venv\.pulseops-installed `$wanted }
}
uvicorn --factory app.main:create_app --host 127.0.0.1 --port 8500
"@
    Start-Window $command
    if (-not $hadSecret) { Remove-Item Env:PULSEOPS_ML_SECRET }
    Say "  ..  started in a new window"
}

# 3. Web app ---------------------------------------------------------------------------------
Say "3/4 Web app"
if ($SkipWeb) {
    Say "  --  skipped (-SkipWeb)"
} elseif (Test-Url "http://localhost:5173") {
    Ok "already running on port 5173"
} else {
    $frontend = Join-Path $root "frontend"
    $command = @"
`$Host.UI.RawUI.WindowTitle = 'PulseOps web app (port 5173)'
Set-Location '$frontend'
# Packages are installed again only when package-lock.json changes (after pulling new code).
`$wanted = (Get-FileHash package-lock.json).Hash
if (-not (Test-Path node_modules) -or (Get-Content node_modules\.pulseops-installed -ErrorAction SilentlyContinue) -ne `$wanted) {
  Write-Host 'Installing packages...'
  npm install
  if (`$LASTEXITCODE -eq 0) { Set-Content node_modules\.pulseops-installed `$wanted }
}
`$env:PULSEOPS_BACKEND_URL = 'http://localhost:$BackendPort'
npm run dev
"@
    Start-Window $command
    Say "  ..  started in a new window"
}

# 4. Backend ---------------------------------------------------------------------------------
Say "4/4 Backend"
$backend = "http://localhost:$BackendPort/actuator/health"
if (Test-Url $backend) {
    Ok "already running on port $BackendPort"
} else {
    Say "  ->  Start it in IntelliJ now: choose PulseOpsApplication and press Run (Shift+F10)."
    Say "      Waiting up to 3 minutes for it..."
    if (Wait-Url $backend 180) { Ok "running on port $BackendPort" } else { Warn "not up yet: check IntelliJ's Run window" }
}

# Summary ------------------------------------------------------------------------------------
Say ""
if (-not $SkipMl) {
    if (Wait-Url "http://localhost:8500/health" 120) { Ok "ML service on http://localhost:8500" }
    else { Warn "ML service not answering yet: look at its window (the first start installs packages)" }
}
if (-not $SkipWeb) {
    if (Wait-Url "http://localhost:5173" 120) { Ok "Web app on http://localhost:5173" }
    else { Warn "Web app not answering yet: look at its window (the first start runs npm install)" }
}
Say ""
Say "Open http://localhost:5173 and sign in. Demo data:"
Say "  python scripts\demo_data.py --url http://localhost:$BackendPort                    # live incidents, 30 minutes"
Say "  python scripts\demo_data.py --url http://localhost:$BackendPort --past-incidents   # at once, then use Replay"
Say "Stop everything later with: .\scripts\start-dev.ps1 -Stop"
