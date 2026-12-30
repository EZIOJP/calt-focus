param(
    [string]$Study = (Join-Path $PSScriptRoot '..\..\..\Cognitive-Aware Learning Tutor')
)
$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot 'build_ipad.ps1') -Study $Study
$www = Join-Path $PSScriptRoot '..\..\ios\CALT\www'
New-Item -ItemType Directory -Force $www | Out-Null
Copy-Item -Path (Join-Path $PSScriptRoot '..\run\static_ipad\*') -Destination $www -Force
$hostFile = Join-Path $PSScriptRoot '..\..\ios\CALT\Host.default.json'
$ipad = Join-Path $env:LOCALAPPDATA 'CALT\ipad.json'
$hostName = ''
if (Test-Path $ipad) {
    $cfg = Get-Content -LiteralPath $ipad -Raw | ConvertFrom-Json
    if ($cfg.host) { $hostName = [string]$cfg.host }
}
@{ host = $hostName } | ConvertTo-Json | Set-Content -LiteralPath $hostFile -Encoding utf8
Write-Host "iOS React bundle -> $www"
Write-Host "Open ios\CALT.xcodeproj on a Mac with Xcode to install on iPhone or iPad."
