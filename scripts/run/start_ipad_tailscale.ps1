$ErrorActionPreference = 'Stop'
$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
if (-not $root) { $root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path }

function Ensure-Tailscale {
    $status = & tailscale status 2>&1 | Out-String
    if ($status -match 'NoState|Tailscale is starting|Logged out|stopped') {
        Start-Process 'C:\Program Files\Tailscale\tailscale-ipn.exe' -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 4
        & tailscale up --accept-dns --hostname=w3qpny | Out-Null
        Start-Sleep -Seconds 3
    }
}

function Ensure-Hub {
    $listen = Get-NetTCPConnection -LocalPort 18769 -State Listen -ErrorAction SilentlyContinue
    if ($listen) { return }
    $env:TRACKER_HUB_PORT = '8767'
    $env:TRACKER_HUB_TLS_PORT = '8768'
    Start-Process -FilePath python -ArgumentList 'scripts\run\wearables_hub.py' -WorkingDirectory $root -WindowStyle Hidden
    Start-Sleep -Seconds 2
}

Ensure-Tailscale
Ensure-Hub
& tailscale serve --bg --https=8443 18769
Write-Host 'Tailscale Serve: https://w3qpny.tail09c478.ts.net:8443 -> http://127.0.0.1:18769'
& tailscale serve status
