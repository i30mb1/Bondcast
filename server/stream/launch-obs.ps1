# Обработчик протокола bondcast-obs:// (регистрирует installer/setup.iss в
# HKCU\Software\Classes\bondcast-obs, у разработчика — start-latest.bat). Панель сидит в
# Docker-контейнере и не может ни запустить OBS, ни увидеть, открыт ли он, — это делает скрипт.
#
# Запускает OBS, а если человек только что нажал «Подключить OBS» в панели — ещё и включает в нём
# связь (obs-websocket) и передаёт панели пароль. Нажал или нет, решает панель, а не ссылка:
# bondcast-obs:// может открыть любой сайт, и сам по себе он OBS только запустит.
# Поэтому launch, connect и вызов совсем без ссылки (старая регистрация) работают одинаково.
#
# Файл настроек связи меняем, только пока OBS закрыт: открытый OBS своё допишет поверх.
#
# Остальные параметры — для проверок на выдуманной папке. Вместе со ссылкой они не принимаются:
# иначе через браузер можно было бы подсунуть чужой .exe.
[CmdletBinding(PositionalBinding = $false)]
param(
  [Parameter(Position = 0)][string]$Url = '',
  [string]$ObsExe = '',
  [string]$ConfigDir = '',
  [string]$KeyFile = '',
  [string]$PanelUrl = '',
  [string[]]$ObsArgs = @(),
  [int]$WaitSec = 180
)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
if ($Url -and ($ObsExe -or $ConfigDir -or $KeyFile -or $PanelUrl -or $ObsArgs.Count)) { exit 1 }

if (-not $PanelUrl) { $PanelUrl = 'http://localhost:8081' }
if (-not $KeyFile) { $KeyFile = Join-Path $PSScriptRoot 'panel-data\obs-link.key' }

# --- Разговор с панелью ---
# Ключ лежит в папке, куда из сети не попасть, — по нему панель узнаёт свой скрипт.
$key = ''
try { $key = ([System.IO.File]::ReadAllText($KeyFile)).Trim() } catch { }

function Send-Report([hashtable]$Body) {
  if (-not $key) { return $false }
  try {
    $bytes = [System.Text.Encoding]::UTF8.GetBytes(($Body | ConvertTo-Json -Compress))
    $request = [System.Net.WebRequest]::Create("$PanelUrl/api/obs/link/report")
    $request.Proxy = $null # пароль не должен уйти через системный прокси
    $request.AllowAutoRedirect = $false
    $request.Method = 'POST'
    $request.ContentType = 'application/json; charset=utf-8'
    $request.Headers.Add('X-Bondcast-Key', $key)
    $request.Timeout = 10000
    $stream = $request.GetRequestStream()
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Close()
    $response = $request.GetResponse()
    $ok = [int]$response.StatusCode -eq 200
    $response.Close()
    return $ok
  } catch { return $false } # панель не ждёт или не работает — OBS всё равно запустим
}

# --- Где OBS ---
# obs64.exe нигде не публикует свой путь через переменные окружения/PATH,
# поэтому ищем его: сначала стандартный путь программы, потом — на случай
# нестандартной директории установки — по записи в реестре деинсталлятора
# (у OBS Studio там всегда есть InstallLocation, а сам exe стабильно лежит
# в <InstallLocation>\bin\64bit\obs64.exe).
function Find-Obs {
  if ($ObsExe) { return $ObsExe }
  $candidates = @('C:\Program Files\obs-studio\bin\64bit\obs64.exe')
  $uninstallKeys = @(
    'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*',
    'HKLM:\SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*',
    'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*'
  )
  foreach ($path in $uninstallKeys) {
    Get-ItemProperty -Path $path -ErrorAction SilentlyContinue |
      Where-Object { $_.PSObject.Properties['DisplayName'] -and $_.DisplayName -like 'OBS Studio*' -and $_.PSObject.Properties['InstallLocation'] -and $_.InstallLocation } |
      ForEach-Object { $candidates += (Join-Path $_.InstallLocation 'bin\64bit\obs64.exe') }
  }
  return $candidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
}

# Открыт ли именно этот OBS: переносная копия рядом держит свои настройки. Путь не прочитался
# (OBS запущен от администратора) — считаем, что это он: чужой файл лучше не тронуть.
function Test-ObsRunning([string]$Exe) {
  foreach ($p in @(Get-Process -Name obs64 -ErrorAction SilentlyContinue)) {
    $path = $null
    try { $path = $p.Path } catch { }
    if (-not $path -or $path -eq $Exe) { return $true }
  }
  return $false
}

function Get-ConfigDir([string]$Exe) {
  if ($ConfigDir) { return $ConfigDir }
  $root = Split-Path (Split-Path (Split-Path $Exe))
  foreach ($mark in 'portable_mode', 'portable_mode.txt', 'obs_portable_mode', 'obs_portable_mode.txt') {
    if (Test-Path -LiteralPath (Join-Path $root $mark)) { return (Join-Path $root 'config\obs-studio') }
  }
  return (Join-Path $env:APPDATA 'obs-studio')
}

# --- Настройки связи ---
# Новый OBS держит их в plugin_config\obs-websocket\config.json, версии постарше — в global.ini,
# в разделе [OBSWebSocket]; при обновлении OBS сам переносит одно в другое.
$iniNames = @{ server_enabled = 'ServerEnabled'; auth_required = 'AuthRequired'; server_password = 'ServerPassword'; server_port = 'ServerPort'; first_load = 'FirstLoad' }

function Read-Link([string]$Dir) {
  $json = Join-Path $Dir 'plugin_config\obs-websocket\config.json'
  $ini = Join-Path $Dir 'global.ini'
  $data = $null
  if (Test-Path -LiteralPath $json) {
    $data = [System.IO.File]::ReadAllText($json) | ConvertFrom-Json
    if ($data -isnot [System.Management.Automation.PSCustomObject]) { throw 'не настройки' }
    $kind = 'json'; $file = $json
  } elseif ((Test-Path -LiteralPath $ini) -and ([System.IO.File]::ReadAllText($ini) -match '(?m)^\[OBSWebSocket\]')) {
    $data = New-Object PSObject
    $inside = $false
    foreach ($line in [System.IO.File]::ReadAllLines($ini)) {
      if ($line -match '^\s*\[(.+)\]') { $inside = $Matches[1] -eq 'OBSWebSocket'; continue }
      if (-not $inside -or $line -notmatch '^\s*([^=]+?)\s*=(.*)$') { continue }
      $name, $value = $Matches[1], $Matches[2]
      foreach ($n in $iniNames.Keys) {
        if ($iniNames[$n] -ne $name) { continue }
        if ($n -match 'enabled|required|load') { $value = $value -eq 'true' }
        $data | Add-Member -NotePropertyName $n -NotePropertyValue $value
      }
    }
    $kind = 'ini'; $file = $ini
  } else {
    # OBS ещё ни разу не открывали — создадим файл сами.
    $data = New-Object PSObject
    $kind = 'json'; $file = $json
  }
  $get = { param($n, $default) if ($data.PSObject.Properties[$n] -and $null -ne $data.$n) { $data.$n } else { $default } }
  return @{
    kind = $kind; file = $file; data = $data
    enabled = [bool](& $get 'server_enabled' $false)
    auth = [bool](& $get 'auth_required' $true)
    password = [string](& $get 'server_password' '')
    port = [int](& $get 'server_port' 4455)
  }
}

function New-Password {
  $chars = 'abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789'
  $bytes = New-Object byte[] 20
  $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
  $rng.GetBytes($bytes)
  $rng.Dispose()
  return -join ($bytes | ForEach-Object { $chars[$_ % $chars.Length] })
}

# Пишем рядом и подменяем целиком: оборвётся посередине — прежний файл останется целым.
# Прежний вид — в .before-bondcast, один раз.
function Save-Text([string]$File, [string]$Text, [bool]$Bom) {
  $null = New-Item -ItemType Directory -Force -Path (Split-Path $File)
  $temp = "$File.bondcast-tmp"
  [System.IO.File]::WriteAllText($temp, $Text, (New-Object System.Text.UTF8Encoding($Bom)))
  if (-not (Test-Path -LiteralPath $File)) { [System.IO.File]::Move($temp, $File); return }
  $backup = "$File.before-bondcast"
  if (-not (Test-Path -LiteralPath $backup)) { [System.IO.File]::Copy($File, $backup) }
  [System.IO.File]::Replace($temp, $File, [NullString]::Value)
}

# Включить связь. Свой пароль человека не меняем. Включаем сами — всегда с паролем: порт OBS
# видно всей домашней сети. А если связь уже работала без пароля, так и оставляем.
function Enable-Link($link) {
  if ($link.enabled -and (-not $link.auth -or $link.password)) { return }
  $set = @{ server_enabled = $true; auth_required = $true; first_load = $false }
  if (-not $link.password) { $link.password = New-Password; $set.server_password = $link.password }
  $link.enabled = $true; $link.auth = $true
  if ($link.kind -eq 'json') {
    if (-not $link.data.PSObject.Properties['server_port']) { $set.server_port = $link.port }
    foreach ($n in $set.Keys) { $link.data | Add-Member -NotePropertyName $n -NotePropertyValue $set[$n] -Force }
    Save-Text $link.file ($link.data | ConvertTo-Json -Depth 20) $false
    return
  }
  $raw = [System.IO.File]::ReadAllBytes($link.file)
  $bom = $raw.Length -ge 3 -and $raw[0] -eq 0xEF -and $raw[1] -eq 0xBB -and $raw[2] -eq 0xBF
  $left = @{}
  foreach ($n in $set.Keys) { $v = $set[$n]; $left[$iniNames[$n]] = if ($v -is [bool]) { "$v".ToLower() } else { $v } }
  $inside = $false
  $out = New-Object System.Collections.Generic.List[string]
  foreach ($line in [System.IO.File]::ReadAllLines($link.file)) {
    if ($line -match '^\s*\[(.+)\]') { $inside = $Matches[1] -eq 'OBSWebSocket' }
    elseif ($inside -and $line -match '^\s*([^=]+?)\s*=' -and $left.ContainsKey($Matches[1])) {
      continue # новое значение уже стоит сразу под заголовком
    }
    $out.Add($line)
    if ($inside -and $line -match '^\s*\[') { foreach ($n in $left.Keys) { $out.Add("$n=$($left[$n])") } }
  }
  Save-Text $link.file (($out -join "`r`n") + "`r`n") $bom
}

function Send-Link($link, [bool]$Running) {
  $password = if ($link.auth) { $link.password } else { '' }
  $null = Send-Report @{ step = 'link'; port = $link.port; password = $password; running = $Running }
}

# --- Дело ---
$wanted = Send-Report @{ step = 'begin' }
$exe = Find-Obs
if (-not $exe) {
  $null = Send-Report @{ step = 'no_obs' }
  Add-Type -AssemblyName System.Windows.Forms
  [System.Windows.Forms.MessageBox]::Show(
    'OBS Studio не найден на этом компьютере. Установи его с obsproject.com и запусти вручную.',
    'Bondcast Stream', 'OK', 'Warning') | Out-Null
  exit 1
}

if ($wanted) {
  try {
    $dir = Get-ConfigDir $exe
    if (Test-ObsRunning $exe) {
      $link = Read-Link $dir
      if ($link.enabled -and (-not $link.auth -or $link.password)) {
        # Связь уже включена, панели не хватало только пароля.
        Send-Link $link $true
        exit 0
      }
      $null = Send-Report @{ step = 'close' }
      $until = (Get-Date).AddSeconds($WaitSec)
      while (Test-ObsRunning $exe) {
        if ((Get-Date) -gt $until) { $null = Send-Report @{ step = 'close_timeout' }; exit 0 }
        Start-Sleep -Milliseconds 700
      }
    }
    $link = Read-Link $dir
    Enable-Link $link
    Send-Link $link $false
  } catch {
    $null = Send-Report @{ step = 'bad_config' }
  }
}

# Второй раз не запускаем: OBS спросил бы, точно ли открыть ещё один.
if (Test-ObsRunning $exe) { exit 0 }
# WorkingDirectory обязательно bin\64bit — OBS ищет плагины и данные
# относительно неё, при другой рабочей папке загрузка плагинов иногда ломается.
$start = @{ FilePath = $exe; WorkingDirectory = (Split-Path $exe) }
if ($ObsArgs.Count) { $start.ArgumentList = $ObsArgs }
Start-Process @start
