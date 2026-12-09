<#
.SYNOPSIS
    Stops all services, resets the local dev SQLite DB, restores processed inbox samples, and restarts in -LocalDev mode.
#>
[CmdletBinding()]
param(
    [switch]$IncludeFlowableDesigner = $false
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path -Parent $PSScriptRoot
$StopScript = Join-Path $PSScriptRoot 'stop-all.ps1'
$RunScript = Join-Path $PSScriptRoot 'run-all.ps1'
$DevDbPath = Join-Path $RepoRoot 'services\core-api\data\trade_matcher.db'
$InboxDir = Join-Path $RepoRoot 'infra\mockdata\inbox'
$ProcessedDir = Join-Path $InboxDir 'processed'

Write-Host '=== Stopping running services ===' -ForegroundColor Cyan
& $StopScript

if (Test-Path $DevDbPath) {
    Write-Host "Removing local dev database: $DevDbPath" -ForegroundColor Yellow
    Remove-Item -Path $DevDbPath -Force
}

if (Test-Path $ProcessedDir) {
    $processedFiles = @(Get-ChildItem -Path $ProcessedDir -File)
    if ($processedFiles.Count -gt 0) {
        Write-Host ("Moving {0} processed sample(s) back to {1}..." -f $processedFiles.Count, $InboxDir) -ForegroundColor Cyan
        $processedFiles | Move-Item -Destination $InboxDir -Force
    }
}

Write-Host '=== Starting services in -LocalDev mode ===' -ForegroundColor Cyan
& $RunScript -LocalDev -IncludeFlowableDesigner:$IncludeFlowableDesigner
