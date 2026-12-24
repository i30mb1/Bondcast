# Для разработки: пересобрать панель или то, что названо: rebuild-panel.ps1 panel telemetry
# Голый "docker compose up -d --build panel" стирает адреса компьютера: их считает start.bat, и без них
# нет кода для телефона и проверки портов.
Set-Location $PSScriptRoot
$s = Invoke-RestMethod 'http://localhost:1985/api/v1/streams/?count=100' -TimeoutSec 5
if ($s.streams | Where-Object { $_.publish.active }) { 'Идёт эфир, ничего не трогаю'; exit 2 }
function Ask($f) { (& powershell -NoProfile -ExecutionPolicy Bypass -File ".\$f" | Select-Object -Last 1) }
$env:PROJECT_ROOT = (Get-Location).Path
$env:LAN_IPS = Ask 'get-host-ips.ps1'; $env:GATEWAY_IPS = Ask 'get-gateway-ips.ps1'; $env:BIND_IP = Ask 'get-bind-ip.ps1'
if (-not $env:BIND_IP) { $env:BIND_IP = '0.0.0.0' }
$env:TZ_OFFSET_MIN = [int][System.TimeZoneInfo]::Local.GetUtcOffset((Get-Date)).TotalMinutes
$t = if ($env:BIND_IP -ne '0.0.0.0') { curl.exe -4 -s --interface $env:BIND_IP --max-time 5 https://1.1.1.1/cdn-cgi/trace } else { curl.exe -4 -s --max-time 5 https://1.1.1.1/cdn-cgi/trace }
$env:HOST_IPS = (($t | Where-Object { $_ -like 'ip=*' }) -replace '^ip=', '')
if (-not $env:HOST_IPS) { $env:HOST_IPS = $env:LAN_IPS }
$services = if ($args) { $args -join ' ' } else { 'panel' }
$ErrorActionPreference = 'Continue'
cmd /c "docker compose up -d --build --no-deps $services 2>&1" | Select-Object -Last 1
