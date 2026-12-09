<#
.SYNOPSIS
    Starts all Trade Advice Matcher services (MySQL/Redis/Keycloak infra, Core API, AI Workers with Ollama, Ops Workbench, and optional C:\Users\naini\flowable Designer).
#>
[CmdletBinding()]
param(
    [switch]$UseMySQL = $true,
    [switch]$StartInfra = $true,
    [switch]$LocalDev = $false,
    [switch]$IncludeFlowableDesigner = $false,
    [int]$CoreApiPort = 8080,
    [int]$AiWorkersPort = 8090,
    [int]$WorkbenchPort = 3000,
    [int]$FlowableEnginePort = 8082,
    [int]$FlowableDesignerPort = 3001,
    [string]$OllamaBaseUrl = 'http://127.0.0.1:11434',
    [string]$OllamaModel = 'qwen3.5:4b'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path -Parent $PSScriptRoot
$LogsDir = Join-Path $RepoRoot 'logs'
$PidFile = Join-Path $RepoRoot '.pids.json'

if (-not (Test-Path $LogsDir)) {
    New-Item -ItemType Directory -Path $LogsDir -Force | Out-Null
}

Write-Host '=== Checking prerequisites ===' -ForegroundColor Cyan

# 1. Check Ollama
$ollamaReady = $false
try {
    $tags = Invoke-RestMethod -Uri "$OllamaBaseUrl/api/tags" -TimeoutSec 3
    $models = @($tags.models | ForEach-Object { $_.name })
    $ollamaReady = $true
    Write-Host ("Ollama ({0}): RUNNING - models: {1}" -f $OllamaBaseUrl, ($models -join ', ')) -ForegroundColor Green
    if ($models -notcontains $OllamaModel) {
        Write-Host "WARNING: Requested Ollama model '$OllamaModel' not found. Run: ollama pull $OllamaModel" -ForegroundColor Yellow
    }
} catch {
    Write-Host "WARNING: Ollama not reachable at $OllamaBaseUrl. Start Ollama or pull '$OllamaModel'." -ForegroundColor Yellow
}

# 2. Optionally start Docker Compose infra (MySQL/Postgres + Redis + MinIO + Keycloak)
$hasDocker = [bool](Get-Command 'docker' -ErrorAction SilentlyContinue)
if (-not $LocalDev -and $StartInfra -and $hasDocker) {
    $composeBase = Join-Path $RepoRoot 'infra\docker-compose.yml'
    if ($UseMySQL) {
        $composeMysql = Join-Path $RepoRoot 'infra\docker-compose.mysql.yml'
        Write-Host 'Starting Docker infra (MySQL 8.4, Redis, MinIO, Keycloak)...' -ForegroundColor Cyan
        & docker compose -f $composeBase -f $composeMysql up -d mysql redis minio keycloak
    } else {
        Write-Host 'Starting Docker infra (PostgreSQL 16, Redis, MinIO, Keycloak)...' -ForegroundColor Cyan
        & docker compose -f $composeBase up -d postgres redis minio keycloak
    }
} elseif (-not $LocalDev) {
    $dbPort = if ($UseMySQL) { 3306 } else { 5432 }
    $dbUp = [bool](Get-NetTCPConnection -LocalPort $dbPort -State Listen -ErrorAction SilentlyContinue)
    $kcUp = [bool](Get-NetTCPConnection -LocalPort 8180 -State Listen -ErrorAction SilentlyContinue)
    if (-not $dbUp -or -not $kcUp) {
        $LocalDev = $true
        Write-Host 'local dev mode (SQLite DB + standalone Flowable + dev auth bypass).' -ForegroundColor Yellow
    } else {
        Write-Host 'Using locally running DB and Keycloak.' -ForegroundColor Green
    }
}

$pids = @{}

# 3. Optional C:\Users\naini\flowable standalone Engine + Designer on non-conflicting ports
if ($IncludeFlowableDesigner) {
    $flowableStart = 'C:\Users\naini\flowable\start.ps1'
    if (Test-Path $flowableStart) {
        Write-Host "Starting C:\Users\naini\flowable on Engine:$FlowableEnginePort, Designer:$FlowableDesignerPort..." -ForegroundColor Cyan
        & $flowableStart -EnginePort $FlowableEnginePort -DesignerPort $FlowableDesignerPort
    } else {
        Write-Host "WARNING: $flowableStart not found; skipping standalone Flowable Designer." -ForegroundColor Yellow
    }
}

# 4. Start Standalone Flowable Engine (port 8082, H2 DB)
$flowableDir = Join-Path $RepoRoot 'services\flowable-engine'
$flowableDataDir = Join-Path $flowableDir 'data'
if (-not (Test-Path $flowableDataDir)) { New-Item -ItemType Directory -Path $flowableDataDir -Force | Out-Null }
$flowableOut = Join-Path $LogsDir 'flowable-engine.out.log'
$flowableErr = Join-Path $LogsDir 'flowable-engine.err.log'

$env:INTERNAL_SERVICE_TOKEN = if ($env:INTERNAL_SERVICE_TOKEN) { $env:INTERNAL_SERVICE_TOKEN } else { 'dev-internal-mtls-token' }
$env:CORE_API_BASE_URL = "http://127.0.0.1:$CoreApiPort"

Write-Host "Starting standalone flowable-engine on port $FlowableEnginePort..." -ForegroundColor Cyan
$flowableProc = Start-Process -FilePath 'mvn' `
    -ArgumentList @('spring-boot:run', "-Dspring-boot.run.arguments=--server.port=$FlowableEnginePort") `
    -WorkingDirectory $flowableDir `
    -RedirectStandardOutput $flowableOut `
    -RedirectStandardError $flowableErr `
    -PassThru `
    -WindowStyle Hidden
$pids['flowableEnginePid'] = $flowableProc.Id

# 5. Start Core API (Spring Boot + SQLite in dev)
$coreApiDir = Join-Path $RepoRoot 'services\core-api'
$coreDataDir = Join-Path $coreApiDir 'data'
if (-not (Test-Path $coreDataDir)) { New-Item -ItemType Directory -Path $coreDataDir -Force | Out-Null }
$coreOut = Join-Path $LogsDir 'core-api.out.log'
$coreErr = Join-Path $LogsDir 'core-api.err.log'

$env:SERVER_PORT = "$CoreApiPort"
$env:FLOWABLE_REST_URL = "http://127.0.0.1:$FlowableEnginePort/flowable-rest/process-api"
if ($LocalDev) {
    $env:SPRING_PROFILES_ACTIVE = 'dev'
} elseif ($UseMySQL) {
    $env:SPRING_PROFILES_ACTIVE = 'mysql'
    $env:DB_PASSWORD = if ($env:DB_PASSWORD) { $env:DB_PASSWORD } else { 'dev_only_mysql_password' }
    $env:SPRING_DATASOURCE_USERNAME = if ($env:SPRING_DATASOURCE_USERNAME) { $env:SPRING_DATASOURCE_USERNAME } else { 'trade_app' }
} else {
    $env:SPRING_PROFILES_ACTIVE = 'default'
    $env:DB_PASSWORD = if ($env:DB_PASSWORD) { $env:DB_PASSWORD } else { 'dev_only_pg_password' }
}
$env:SPRING_DATA_REDIS_PASSWORD = if ($env:SPRING_DATA_REDIS_PASSWORD) { $env:SPRING_DATA_REDIS_PASSWORD } else { 'dev_only_redis_password' }

Write-Host "Starting core-api on port $CoreApiPort (profile=$($env:SPRING_PROFILES_ACTIVE))..." -ForegroundColor Cyan
$coreProc = Start-Process -FilePath 'mvn' `
    -ArgumentList @('spring-boot:run', "-Dspring-boot.run.arguments=--server.port=$CoreApiPort") `
    -WorkingDirectory $coreApiDir `
    -RedirectStandardOutput $coreOut `
    -RedirectStandardError $coreErr `
    -PassThru `
    -WindowStyle Hidden
$pids['coreApiPid'] = $coreProc.Id

# 5. Start AI Workers (FastAPI + FlowableWorkerPoller + Ollama)
$workersDir = Join-Path $RepoRoot 'services\ai-workers'
$workersPy = Join-Path $workersDir '.venv\Scripts\python.exe'
if (-not (Test-Path $workersPy)) {
    $workersPy = 'python'
}
$workersOut = Join-Path $LogsDir 'ai-workers.out.log'
$workersErr = Join-Path $LogsDir 'ai-workers.err.log'

$env:CORE_API_BASE_URL = "http://127.0.0.1:$CoreApiPort"
$env:FLOWABLE_BASE_URL = "http://127.0.0.1:$FlowableEnginePort/flowable-rest"
$env:PII_VAULT_KEY = if ($env:PII_VAULT_KEY) { $env:PII_VAULT_KEY } else { 'dev-ephemeral-vault-key-32bytes!' }
$env:LLM_PROVIDER = 'ollama'
$env:OLLAMA_BASE_URL = $OllamaBaseUrl
$env:OLLAMA_MODEL = $OllamaModel

Write-Host "Starting ai-workers on port $AiWorkersPort (Ollama=$OllamaModel)..." -ForegroundColor Cyan
$workersProc = Start-Process -FilePath $workersPy `
    -ArgumentList @('-m', 'uvicorn', 'app.main:app', '--host', '127.0.0.1', '--port', "$AiWorkersPort") `
    -WorkingDirectory $workersDir `
    -RedirectStandardOutput $workersOut `
    -RedirectStandardError $workersErr `
    -PassThru `
    -WindowStyle Hidden
$pids['aiWorkersPid'] = $workersProc.Id

# 6. Start Ops Workbench (Next.js) if node_modules exists
$workbenchDir = Join-Path $RepoRoot 'apps\ops-workbench'
$workbenchModules = Join-Path $workbenchDir 'node_modules'
$workbenchOut = Join-Path $LogsDir 'ops-workbench.out.log'
$workbenchErr = Join-Path $LogsDir 'ops-workbench.err.log'

if (Test-Path $workbenchModules) {
    $env:CORE_API_BASE_URL = "http://127.0.0.1:$CoreApiPort"
    $env:KEYCLOAK_ISSUER_URL = if ($env:KEYCLOAK_ISSUER_URL) { $env:KEYCLOAK_ISSUER_URL } else { 'http://127.0.0.1:8180/realms/trade-matcher' }
    $env:KEYCLOAK_PUBLIC_ISSUER_URL = if ($env:KEYCLOAK_PUBLIC_ISSUER_URL) { $env:KEYCLOAK_PUBLIC_ISSUER_URL } else { 'http://localhost:8180/realms/trade-matcher' }
    $env:WORKBENCH_BASE_URL = "http://localhost:$WorkbenchPort"
    $env:WORKBENCH_SESSION_SECRET = if ($env:WORKBENCH_SESSION_SECRET) { $env:WORKBENCH_SESSION_SECRET } else { 'dev-session-secret-32-bytes-minimum!' }
    if ($LocalDev) {
        $env:WORKBENCH_DEV_AUTH_BYPASS = 'true'
    } else {
        Remove-Item Env:WORKBENCH_DEV_AUTH_BYPASS -ErrorAction SilentlyContinue
    }

    Write-Host "Starting ops-workbench on port $WorkbenchPort..." -ForegroundColor Cyan
    $wbProc = Start-Process -FilePath 'npm.cmd' `
        -ArgumentList @('run', 'dev', '--', '-p', "$WorkbenchPort") `
        -WorkingDirectory $workbenchDir `
        -RedirectStandardOutput $workbenchOut `
        -RedirectStandardError $workbenchErr `
        -PassThru `
        -WindowStyle Hidden
    $pids['workbenchPid'] = $wbProc.Id
} else {
    Write-Host "Skipping ops-workbench: node_modules not found in $workbenchDir (run 'npm install' there first)." -ForegroundColor Yellow
}

$pids | ConvertTo-Json | Set-Content -Path $PidFile -Encoding UTF8

function Wait-ServiceReady {
    param(
        [string]$Name,
        [string]$Url,
        [System.Diagnostics.Process]$Process,
        [string]$LogPath,
        [int]$MaxAttempts = 45,
        [int]$IntervalSeconds = 2
    )
    for ($i = 0; $i -lt $MaxAttempts; $i++) {
        if ($Process -and $Process.HasExited) {
            Write-Host "$Name exited prematurely with code $($Process.ExitCode). Check $LogPath" -ForegroundColor Red
            return $false
        }
        try {
            $res = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 2 -ErrorAction Stop
            if ($res.StatusCode -ge 200 -and $res.StatusCode -lt 400) {
                return $true
            }
        } catch {
            Start-Sleep -Seconds $IntervalSeconds
        }
    }
    return $false
}

Write-Host ''
Write-Host 'Waiting for services to become ready...' -ForegroundColor Yellow

$flowableReady = Wait-ServiceReady -Name 'Flowable Engine' -Url "http://127.0.0.1:$FlowableEnginePort/flowable-rest/actuator/health" -Process $flowableProc -LogPath $flowableOut -MaxAttempts 45 -IntervalSeconds 2
$coreReady     = Wait-ServiceReady -Name 'Core API'        -Url "http://127.0.0.1:$CoreApiPort/actuator/health"                         -Process $coreProc     -LogPath $coreOut     -MaxAttempts 45 -IntervalSeconds 2
$workersReady  = Wait-ServiceReady -Name 'AI Workers'      -Url "http://127.0.0.1:$AiWorkersPort/health"                                -Process $workersProc  -LogPath $workersErr  -MaxAttempts 20 -IntervalSeconds 1
$wbReady       = if ($pids.ContainsKey('workbenchPid')) {
    Wait-ServiceReady -Name 'Ops Workbench' -Url "http://localhost:$WorkbenchPort" -Process $wbProc -LogPath $workbenchOut -MaxAttempts 20 -IntervalSeconds 1
} else { $false }

Write-Host ''
Write-Host '=== Status ===' -ForegroundColor Cyan
Write-Host ("Flowable     (http://127.0.0.1:{0}/flowable-rest): {1}" -f $FlowableEnginePort, $(if ($flowableReady) { 'RUNNING' } else { 'NOT READY (check logs\flowable-engine.out.log)' })) -ForegroundColor $(if ($flowableReady) { 'Green' } else { 'Red' })
Write-Host ("Core API     (http://127.0.0.1:{0}):               {1}" -f $CoreApiPort,        $(if ($coreReady)     { 'RUNNING' } else { 'NOT READY (check logs\core-api.out.log)' }))        -ForegroundColor $(if ($coreReady)     { 'Green' } else { 'Red' })
Write-Host ("AI Workers   (http://127.0.0.1:{0}):               {1}" -f $AiWorkersPort,      $(if ($workersReady)  { 'RUNNING' } else { 'NOT READY (check logs\ai-workers.err.log)' }))      -ForegroundColor $(if ($workersReady)  { 'Green' } else { 'Red' })
Write-Host ("Ollama       ({0}):             {1}" -f $OllamaBaseUrl, $(if ($ollamaReady) { "RUNNING ($OllamaModel)" } else { 'NOT READY' })) -ForegroundColor $(if ($ollamaReady) { 'Green' } else { 'Yellow' })
if ($pids.ContainsKey('workbenchPid')) {
    Write-Host ("Ops Workbench(http://localhost:{0}):               {1}" -f $WorkbenchPort, $(if ($wbReady) { 'RUNNING' } else { 'NOT READY (check logs\ops-workbench.out.log)' })) -ForegroundColor $(if ($wbReady) { 'Green' } else { 'Red' })
}

# 7. Start Folder Watcher once Core API is ready (so initial inbox files don't fail during boot)
$watcherScript = Join-Path $RepoRoot 'scripts\watch-folder.py'
$inboxDir = Join-Path $RepoRoot 'infra\mockdata\inbox'
$watcherOut = Join-Path $LogsDir 'folder-watcher.out.log'
$watcherErr = Join-Path $LogsDir 'folder-watcher.err.log'

if ($coreReady -and (Test-Path $watcherScript)) {
    Write-Host "Starting folder-watcher on $inboxDir..." -ForegroundColor Cyan
    $watcherProc = Start-Process -FilePath $workersPy `
        -ArgumentList @($watcherScript, '--inbox', $inboxDir, '--core-api-url', "http://127.0.0.1:$CoreApiPort") `
        -WorkingDirectory $RepoRoot `
        -RedirectStandardOutput $watcherOut `
        -RedirectStandardError $watcherErr `
        -PassThru `
        -WindowStyle Hidden
    $pids['folderWatcherPid'] = $watcherProc.Id
    $pids | ConvertTo-Json | Set-Content -Path $PidFile -Encoding UTF8
    Write-Host ("FolderWatch  ({0}): RUNNING (PID {1})" -f $inboxDir, $watcherProc.Id) -ForegroundColor Green
} elseif (-not $coreReady) {
    Write-Host 'Skipping folder-watcher: Core API is not ready.' -ForegroundColor Yellow
}

Write-Host 'Run .\scripts\stop-all.ps1 to stop all processes.'
