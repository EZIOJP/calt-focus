@echo off
setlocal EnableExtensions
REM Allow the Calt Focus phone to reach the phone hub :8767 / :8768.
REM Tailscale (100.64.0.0/10) on any network profile, plus private Wi-Fi.
REM Run once as Administrator.
netsh advfirewall firewall delete rule name="CALT Phone Hub Tailscale" >nul 2>&1
netsh advfirewall firewall delete rule name="CALT Phone Hub LAN" >nul 2>&1
netsh advfirewall firewall add rule name="CALT Phone Hub Tailscale" dir=in action=allow protocol=TCP localport=8767,8768 remoteip=100.64.0.0/10 profile=any
if errorlevel 1 goto fail
netsh advfirewall firewall add rule name="CALT Phone Hub LAN" dir=in action=allow protocol=TCP localport=8767,8768 profile=private
if errorlevel 1 goto fail
echo OK - phone hub :8767 reachable over Tailscale and private Wi-Fi
pause
exit /b 0
:fail
echo FAILED - right-click this bat, Run as administrator
pause
exit /b 1
