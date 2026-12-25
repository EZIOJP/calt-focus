#Requires -RunAsAdministrator
<#
.SYNOPSIS
  Makes CALT Focus (with embedded enforcer) permanent on Windows:
  1. Stops and disables the old separate CALTEnforcer Windows Service so
     calt_focus.exe cleanly owns Global\CALT_EnforcerSingleOwner.
  2. Registers a permanent elevated Scheduled Task (CALTFocusPermanent):
     - Runs at logon AND checks every 1 minute (MultipleInstances = IgnoreNew)
       so if calt_focus.exe ever exits or is killed, Windows restarts it within 60s.
     - Runs with Highest privileges so process immunity + elevated app blocking work.
     - Runs on battery with no execution timeout.
  3. Starts CALTFocusPermanent immediately.
#>
$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$focusExe = Join-Path $repoRoot 'backend\calt_focus\build\calt_focus.exe'
if (-not (Test-Path $focusExe)) {
  throw "calt_focus.exe not found at $focusExe - build calt_focus first."
}

Write-Host '[1/3] Stopping and disabling legacy separate CALTEnforcer service (if present)...' -ForegroundColor Cyan
$svc = Get-Service -Name 'CALTEnforcer' -ErrorAction SilentlyContinue
if ($svc) {
  if ($svc.Status -ne 'Stopped') {
    Stop-Service -Name 'CALTEnforcer' -Force -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 2
  }
  sc.exe config CALTEnforcer start= disabled | Out-Null
  Write-Host '      CALTEnforcer service disabled (enforcer now lives inside calt_focus.exe).' -ForegroundColor Green
} else {
  Write-Host '      No legacy CALTEnforcer service found.' -ForegroundColor DarkGray
}

# Stop any stray standalone calt_enforcer.exe
Get-Process -Name 'calt_enforcer' -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue

Write-Host '[2/3] Registering permanent Task Scheduler watchdog (CALTFocusPermanent)...' -ForegroundColor Cyan
$taskName = 'CALTFocusPermanent'
$userId = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name

$action = New-ScheduledTaskAction -Execute $focusExe -WorkingDirectory $repoRoot
$trigLogon = New-ScheduledTaskTrigger -AtLogOn -User $userId
$trigWatch = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) `
  -RepetitionInterval (New-TimeSpan -Minutes 1) `
  -RepetitionDuration (New-TimeSpan -Days 3650)

$principal = New-ScheduledTaskPrincipal -UserId $userId -LogonType Interactive -RunLevel Highest
$settings = New-ScheduledTaskSettingsSet `
  -AllowStartIfOnBatteries `
  -DontStopIfGoingOnBatteries `
  -ExecutionTimeLimit ([TimeSpan]::Zero) `
  -MultipleInstances IgnoreNew `
  -RestartCount 999 `
  -RestartInterval (New-TimeSpan -Minutes 1) `
  -StartWhenAvailable

Unregister-ScheduledTask -TaskName $taskName -Confirm:$false -ErrorAction SilentlyContinue
Register-ScheduledTask -TaskName $taskName `
  -Action $action `
  -Trigger @($trigLogon, $trigWatch) `
  -Principal $principal `
  -Settings $settings `
  -Description 'Permanent CALT Focus + embedded enforcer (auto-start at logon + 1-min watchdog).' | Out-Null

Write-Host '[3/3] Starting CALTFocusPermanent...' -ForegroundColor Cyan
Start-ScheduledTask -TaskName $taskName
Write-Host 'DONE: CALT Focus (combined enforcer) is now permanent and protected.' -ForegroundColor Green
