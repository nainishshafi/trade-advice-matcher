<#
.SYNOPSIS
    Stops all Trade Advice Matcher processes started by run-all.ps1.
#>
[CmdletBinding()]
param(
    [switch]$StopInfra = $false,
    [switch]$StopFlowableDesigner = $false
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path -Parent $PSScriptRoot
$PidFile = Join-Path $RepoRoot '.pids.json'

if (Test-Path $PidFile) {
    $pids = Get-Content -Path $PidFile -Raw | ConvertFrom-Json
    foreach ($prop in $pids.PSObject.Properties) {
        $procId = [int]$prop.Value
        $proc = Get-Process -Id $procId -ErrorAction SilentlyContinue
        if ($proc) {
            Write-Host "Stopping $($prop.Name) (PID $procId)..." -ForegroundColor Yellow
            & taskkill /PID $procId /T /F 2>$null | Out-Null
            Stop-Process -Id $procId -Force -ErrorAction SilentlyContinue
        }
    }
    Remove-Item -Path $PidFile -Force -ErrorAction SilentlyContinue
} else {
    Write-Host 'No .pids.json found.' -ForegroundColor Yellow
}

if ($StopFlowableDesigner -and (Test-Path 'C:\Users\naini\flowable\stop.ps1')) {
    & 'C:\Users\naini\flowable\stop.ps1'
}

if ($StopInfra -and (Get-Command 'docker' -ErrorAction SilentlyContinue)) {
    $composeBase = Join-Path $RepoRoot 'infra\docker-compose.yml'
    $composeMysql = Join-Path $RepoRoot 'infra\docker-compose.mysql.yml'
    & docker compose -f $composeBase -f $composeMysql down
}

Write-Host 'All stopped.' -ForegroundColor Green
