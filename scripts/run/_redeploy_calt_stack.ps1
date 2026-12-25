# Redeploy combined CALT Focus (with embedded enforcer):
# Stops legacy separate CALTEnforcer service + old processes, rebuilds/launches combined calt_focus.exe.
$ErrorActionPreference = "Stop"
$Log = Join-Path $env:TEMP "calt_stack_redeploy.log"
function Log([string]$m) {
  $line = "$(Get-Date -Format o) $m"
  Add-Content -Path $Log -Value $line
  Write-Host $line
}
Log "=== combined CALT Focus stack redeploy start ==="
$Repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$FocusSrc = Join-Path $Repo "backend\calt_focus\build\calt_focus.exe"
if (-not (Test-Path $FocusSrc)) { throw "Missing $FocusSrc - run scripts\build\build_native_focus.bat first." }

Log "Stopping legacy CALTEnforcer service and stray processes..."
$svc = Get-Service -Name CALTEnforcer -ErrorAction SilentlyContinue
if ($svc) {
  if ($svc.Status -ne 'Stopped') {
    Stop-Service CALTEnforcer -Force -ErrorAction SilentlyContinue
    Start-Sleep 1
  }
  sc.exe config CALTEnforcer start= disabled 2>$null | Out-Null
}
Get-Process calt_enforcer -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
Get-Process calt_focus -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
Start-Sleep 1

$lock = Join-Path $Repo "data\productivity\behavior\enforcer_owner.lock"
if (Test-Path $lock) { Remove-Item -Force $lock -ErrorAction SilentlyContinue }

$env:CALT_REPO = $Repo
Log "Launching combined CALT Focus ($FocusSrc)..."
Start-Process -FilePath $FocusSrc -WorkingDirectory $Repo
Start-Sleep 3

$p = Get-Process calt_focus -ErrorAction SilentlyContinue | Select-Object -First 1
if ($p) {
  Log "OK: calt_focus.exe running (PID $($p.Id)) with embedded enforcer."
} else {
  Log "WARN: calt_focus.exe did not stay running - check logs."
}
