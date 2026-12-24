@echo off
setlocal enabledelayedexpansion
cd /d "%~dp0"

:: "/update" - запуск из установщика сразу после тихого обновления (см. [Run] в
:: installer/setup.iss). Окна нет и спросить некого, поэтому в этом режиме:
::  - никаких pause и страниц в браузере - скрытое окно с pause висело бы вечно;
::  - старые контейнеры НЕ сносятся: пересоздаётся только то, что реально
::    изменилось (обычно одна панель), SRS продолжает принимать эфир;
::  - в конце браузер не открывается - открытая панель перезагрузится сама,
::    когда увидит, что сервер стал другим (bootId в app.js).
set "UPDATE_MODE=0"
if /i "%~1"=="/update" set "UPDATE_MODE=1"

:: Without this every "docker compose build" stamps a fresh provenance attestation
:: into the image, so the image ID changes even when nothing was rebuilt (all layers
:: cached) - and "docker compose up" then recreates srtla-rec and the panel on every
:: run. With attestations off an unchanged service keeps its image ID and its running
:: container: after an update only what really changed restarts, the stream goes on.
set "BUILDX_NO_DEFAULT_ATTESTATIONS=1"

:: Title stays plain ASCII for the same codepage reason as the echo text below -
:: it's still useful even to a non-technical user as a "something is happening,
:: this window is fine" signal, updated again at each stage further down.
title Bondcast Stream - starting up...

set "PROJECT_ROOT=%~dp0"
if "%PROJECT_ROOT:~-1%"=="\" set "PROJECT_ROOT=%PROJECT_ROOT:~0,-1%"

:: If you want a fixed/manual address instead of auto-detection below, put a line
:: HOST_IP_OVERRIDE=203.0.113.10 into the .env file next to this one - it'll be the only
:: address shown in the panel. Not here: an update replaces this file, .env stays.
set "HOST_IP_OVERRIDE="
if exist "%~dp0.env" for /f "usebackq tokens=1,* delims==" %%a in ("%~dp0.env") do if /i "%%a"=="HOST_IP_OVERRIDE" set "HOST_IP_OVERRIDE=%%b"

:: LAN-адрес(а) этой машины - нужен панели ОТДЕЛЬНО от публичного адреса ниже:
:: именно его вписывают в правило проброса портов на роутере, и по нему же панель
:: понимает, что между этим компом и интернетом вообще есть роутер. Раньше панель
:: видела только HOST_IPS, куда почти всегда попадает публичный адрес - и человеку
:: за домашним роутером советовала "выключи антивирус" вместо проброса порта.
:: Считаем всегда, независимо от того, узнается ли публичный адрес ниже.
set "LAN_IPS="
for /f "delims=" %%a in ('powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0get-host-ips.ps1"') do set "LAN_IPS=%%a"

:: Адрес роутера (шлюз по умолчанию) - панель даёт по нему прямую ссылку в веб-морду,
:: где пробрасывают порты. Угадывать нельзя: у одного 192.168.1.1, у другого 192.168.0.1
:: или 192.168.31.1. Панель сама его не видит - её шлюз это бридж Docker'а, не роутер.
set "GATEWAY_IPS="
for /f "delims=" %%a in ('powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0get-gateway-ips.ps1"') do set "GATEWAY_IPS=%%a"

:: Адрес, на котором публикуем UDP-порты приёма: 0.0.0.0, а при включённом VPN - адрес
:: сетевой карты, иначе ответы телефону уходят в туннель (см. get-bind-ip.ps1).
set "BIND_IP=0.0.0.0"
for /f "delims=" %%a in ('powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0get-bind-ip.ps1"') do set "BIND_IP=%%a"

:: Заодно через сетевую карту виден настоящий публичный адрес, а не выход VPN. Не вышло -
:: VPN не выпускает трафик мимо себя, и привязка к карте тоже не поможет.
set "DIRECT_IP="
if not "%BIND_IP%"=="0.0.0.0" (
  rem Literal addresses first: VPN DNS may return fake IPs that are unreachable past the tunnel.
  for %%h in (1.1.1.1 1.0.0.1) do if "!DIRECT_IP!"=="" (
    for /f "tokens=1,2 delims==" %%a in ('curl -4 -s --interface %BIND_IP% --max-time 5 https://%%h/cdn-cgi/trace') do if "%%a"=="ip" set "DIRECT_IP=%%b"
  )
  if "!DIRECT_IP!"=="" for /f "delims=" %%a in ('curl -s --interface %BIND_IP% --max-time 5 https://api.ipify.org') do set "DIRECT_IP=%%a"
  if "!DIRECT_IP!"=="" set "BIND_IP=0.0.0.0"
)
if not "%BIND_IP%"=="0.0.0.0" (
  echo.
  echo VPN is on - receiving the stream past it, through the network card %BIND_IP%.
  echo If you turn the VPN on or off later, or move to another network,
  echo run the desktop shortcut again.
  echo.
)

:: Смещение местного времени в минутах - панель живёт в контейнере с UTC-часами,
:: без этого время в логах не сойдётся с тем, когда человек реально стримил.
set "TZ_OFFSET_MIN=0"
for /f "delims=" %%a in ('powershell -NoProfile -Command "[int][System.TimeZoneInfo]::Local.GetUtcOffset((Get-Date)).TotalMinutes"') do set "TZ_OFFSET_MIN=%%a"

:: The phone talks to this machine over the internet, so the address that
:: actually matters is the public one, not a NIC's LAN address - ask a public
:: IP-echo service instead of poking around this machine's network adapters.
:: --max-time bounds it in case there's no internet route right now.
:: Falls back to LAN IP detection (get-host-ips.ps1, physical adapters only -
:: VPN tunnels / Docker's own vEthernet / Hyper-V-WSL virtual switches are
:: skipped so they don't flood the panel's Connections section) if the public
:: lookup fails, so something still shows up when this machine is offline.
if not "%HOST_IP_OVERRIDE%"=="" (
  set "HOST_IPS=%HOST_IP_OVERRIDE%"
) else (
  set "HOST_IPS="
  if not "!DIRECT_IP!"=="" (
    set "HOST_IPS=!DIRECT_IP!"
  ) else (
    for /f "delims=" %%a in ('curl -s --max-time 5 https://api.ipify.org') do set "HOST_IPS=%%a"
  )
  rem Отмечаем, что это именно публичный IP, а не LAN-фолбэк ниже - проверка
  rem статичности имеет смысл только для него.
  rem ВНИМАНИЕ: внутри скобочных блоков комментарий пишется через rem, а не "::".
  rem Две подряд строки "::" внутри ( ) заставляют cmd.exe печатать
  rem "Системе не удается найти указанный диск." - по одной ошибке на пару строк.
  set "PUBLIC_IP_OK=0"
  if not "!HOST_IPS!"=="" set "PUBLIC_IP_OK=1"
  rem Публичный адрес не узнался - показываем хотя бы LAN-адрес, посчитанный выше
  rem (повторно дёргать get-host-ips.ps1 незачем, ответ уже есть в LAN_IPS).
  if "!HOST_IPS!"=="" set "HOST_IPS=!LAN_IPS!"

  if not "!HOST_IPS!"=="" (
    rem If a VPN is active right now, the address curl just detected above is the
    rem VPN's exit IP, not this router's real public IP - no port forwarding will
    rem ever match it, so the phone won't reach this machine over the internet
    rem however it's configured. Ask ip-api.com's free "proxy" flag whether this
    rem specific IP is a known VPN/proxy/Tor exit address - far more reliable than
    rem guessing from local VPN-client adapter names, which missed real VPN clients
    rem it didn't recognize.
    for /f "delims=" %%a in ('curl -s --max-time 5 "http://ip-api.com/line/!HOST_IPS!?fields=proxy"') do set "VPN_DETECTED=%%a"
    if /i "!VPN_DETECTED!"=="true" (
      echo.
      echo VPN detected on this PC - !HOST_IPS! is flagged as a known VPN/proxy
      echo exit address, not your router's real public IP. Port forwarding on
      echo your router won't match it, so the phone won't be able to reach this
      echo machine over the internet.
      echo Disable the VPN, then run the desktop shortcut again to pick up your real public IP.
      echo.
    ) else if "!PUBLIC_IP_OK!"=="1" (
      rem Провайдер не сообщает "статичный/динамический" никаким API - смотрим
      rem PTR-запись публичного IP, многие ISP сами кодируют это в hostname,
      rem см. check-static-ip.ps1. Нет надёжного маркера - не значит "точно
      rem динамический", поэтому статус unknown ничего не печатает.
      rem Скобок в тексте rem внутри блока быть не должно: ")" закроет блок.
      set "IP_TYPE="
      for /f "delims=" %%a in ('powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0check-static-ip.ps1" -Ip "!HOST_IPS!"') do set "IP_TYPE=%%a"
      for /f "tokens=1,2 delims=|" %%a in ("!IP_TYPE!") do (
        set "IP_TYPE_KIND=%%a"
        set "IP_TYPE_PTR=%%b"
      )
      if /i "!IP_TYPE_KIND!"=="dynamic" (
        echo.
        echo Your public IP !HOST_IPS! looks dynamic ^(reverse DNS: !IP_TYPE_PTR!^).
        echo It can change without warning, and if it does, the phone won't be
        echo able to reach this machine until the address is updated in the app.
        echo Ask your ISP for a static IP, or set up DDNS, to avoid this.
        echo.
      )
      if /i "!IP_TYPE_KIND!"=="static" (
        echo Public IP !HOST_IPS! looks static ^(reverse DNS: !IP_TYPE_PTR!^).
      )
    )
  )
)

where docker >nul 2>nul
if errorlevel 1 if "%UPDATE_MODE%"=="1" exit /b 1
if errorlevel 1 (
  echo.
  echo Docker was not found on PATH. Opening install instructions in your browser...
  start "" "docker-missing.html"
  pause
  exit /b 1
)

:: Console echo text below is kept plain ASCII/English on purpose - Cyrillic text
:: in a UTF-8-saved .bat renders as mojibake on consoles whose codepage isn't
:: already UTF-8 (866 by default on this machine's cmd.exe), and forcing
:: "chcp 65001" is not a safe fix here: wsl.exe has long-standing bugs under
:: codepage 65001 (breaks with cryptic "cannot find file/drive" errors) - the
:: Docker/WSL calls below matter more than pretty console text. The HTML pages
:: (docker-missing.html etc.) are unaffected - browsers render UTF-8 correctly.
echo Checking Docker (up to 15s - it may still be starting up)...
:: A plain "docker info" has no timeout and can hang silently for a long time
:: while Docker Desktop is still starting up or stuck - that's what makes
:: start.bat look "frozen" with zero console output. Run it in a background
:: job with a hard timeout instead. DOCKER_CHECK: 0 = ok, 2 = timeout, else = not running.
call :checkDocker
if "!DOCKER_CHECK!"=="0" goto dockerReady

:: Docker CLI is present but the daemon isn't responding - whether the quick
:: check above timed out (DOCKER_CHECK=2) or failed outright, both look
:: identical from here: a Docker Desktop that's still cold-starting (just
:: installed, just rebooted, not set to launch at login, slow WSL2 backend
:: spin-up) produces exactly the same 15s timeout as one that's genuinely
:: stuck - the quick check can't tell those apart, and a cold start is by far
:: the more common case (e.g. right after the installer sets it up). Try
:: (re)launching Docker Desktop - harmless if it's already running or
:: starting - and give it a much longer window before actually giving up.
set "DOCKER_DESKTOP_EXE=%ProgramFiles%\Docker\Docker\Docker Desktop.exe"
if exist "%DOCKER_DESKTOP_EXE%" (
  echo.
  echo Docker Desktop isn't ready yet - starting/waiting for it, this can take a minute or two...
  start "" "%DOCKER_DESKTOP_EXE%"
  for /l %%i in (1,1,24) do (
    timeout /t 5 /nobreak >nul
    docker info >nul 2>&1 && goto dockerReady
  )
)

if "%UPDATE_MODE%"=="1" exit /b 1
echo.
echo Docker Desktop still isn't responding. Opening instructions in your browser...
start "" "docker-not-running.html"
pause
exit /b 1

:dockerReady
:: docker-compose.yml bind-mounts this file into the panel (see /api/update/status
:: in server.js) - a bind-mount of a MISSING host file silently creates an empty
:: DIRECTORY in its place instead (already bit us once with reference.npy/voices),
:: so make sure it exists before compose ever runs. Only missing when running
:: straight from a git checkout (the installer writes the real version on install).
if not exist "%~dp0VERSION" echo dev> "%~dp0VERSION"

:: После обновления стек уже работает: порты заняты нашими же контейнерами, а
:: сносить их нельзя - там может идти эфир. Сразу к сборке.
if "%UPDATE_MODE%"=="1" goto build

:: Force-remove any leftover containers from a previous run before recreating them.
:: Needed because the panel can also start/stop/recreate srs and srtla-rec directly
:: via the Docker API (see server.js), bypassing compose - a stale or half-removed
:: container under these names would otherwise make "docker compose up" fail or
:: silently reuse an outdated one instead of picking up the fresh build. "-f" removes
:: it whether it is running or already stopped; missing names are silently ignored.
:: "overlay" belongs in this list too - it publishes 8082 like the rest, and leaving it
:: behind is exactly how the two-compose-projects clash described at the top of
:: docker-compose.yml shows up in practice.
docker rm -f srs srtla-rec stream-panel bondcast-telemetry overlay asr-worker enhance-worker voice-worker >nul 2>nul

:: Preflight: is anything else already sitting on the ports we publish? Without this,
:: "docker compose up" below just dies with an English wall of text ("Bind for
:: 0.0.0.0:5000 failed: port is already allocated") and we still open the browser at
:: localhost:8081 - which, when 8081 is the taken one, shows somebody else's app
:: instead of the panel. The panel's own port diagnosis (diagnoseClosed in app.js)
:: can't help there: it needs the panel to be up in the first place.
:: 8765 (captions worker) is checked but marked "warn" - it isn't published on a plain
:: start (profiles: captions), so a clash there must not stop the whole stack.
:: 5000/tcp is NOT optional, although the video itself goes over 5000/udp: over TCP the phone
:: checks that this is really its server, and without the answer it never goes to the home address.
:: Stale report from a previous run goes first, so a failing script can't make us open
:: yesterday's page as if it were fresh.
title Bondcast Stream - checking ports...
echo Checking that the ports we need are free...
del /q "%~dp0ports-busy.generated.html" >nul 2>nul
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0check-ports.ps1" ^
  -Ports "5000:udp,10080:udp,1935:tcp,1985:tcp,8080:tcp,8081:tcp,8082:tcp,8791:tcp,5000:tcp,8765:tcp:warn" ^
  -FixDocker -Template "%~dp0ports-busy.html" -Out "%~dp0ports-busy.generated.html"
if errorlevel 1 (
  echo.
  echo A port this server needs is taken by another program on this PC.
  echo Opening the details in your browser...
  if exist "%~dp0ports-busy.generated.html" (
    start "" "%~dp0ports-busy.generated.html"
  ) else (
    start "" "%~dp0ports-busy.html"
  )
  pause
  exit /b 1
)

:build
title Bondcast Stream - building (first run takes a few minutes)...
echo Setting up the streaming server - srs, srtla-rec, panel...
echo First run downloads and builds everything from scratch - can take several minutes, this is normal.
echo Please don't close this window.
:: asr-worker (captions) is intentionally excluded here - it's a multi-GB GPU/CUDA
:: image, built lazily from the panel's dashboard ("Build" button under Captions)
:: only when someone actually wants subtitles, not on every plain startup.
:: Same for enhance-worker (picture enhancement on NVIDIA, ~3 GB) and voice-worker (voice
:: for viewers' messages, ~5 GB). The panel itself brings voice-worker back if it was on.
if "%UPDATE_MODE%"=="1" goto updateBuild
docker compose build --progress=plain srs srtla-rec panel telemetry
if errorlevel 1 (
  echo.
  echo Build failed. See output above.
  pause
  exit /b 1
)
:: Сервисы названы поимённо, без telemetry: одна ошибка в общем "up -d" (занят 5000/tcp)
:: оставила бы без запуска и остальные контейнеры, а с ними и панель, которая покажет, что
:: делать. Он поднимается следом, отдельно.
docker compose up -d srs srtla-rec panel overlay
if errorlevel 1 (
  echo.
  echo Something went wrong. See the output above.
  pause
  exit /b 1
)
call :startTelemetry
if errorlevel 1 (
  echo The phone checks this service to recognize the server: without it the stream may never start.
  echo Free the port, then run this shortcut again. The panel opens next and has a button for it, too.
  echo.
  pause
)

title Bondcast Stream - almost ready...
echo Waiting for the panel to come up...
for /l %%i in (1,1,15) do (
  curl -s -o nul -w "%%{http_code}" http://localhost:8081/api/status 2>nul | findstr "200" >nul && goto ready
  timeout /t 1 /nobreak >nul
)

:ready
title Bondcast Stream - running (opening browser)
echo Done! Opening the panel in your browser...
start "" "http://localhost:8081"
exit /b 0

:updateBuild
docker compose build --progress=plain srs srtla-rec panel
if errorlevel 1 goto updateFailed
:: Приёмник данных - отдельно: не собрался новый - остаётся работать прежний, а панель и
:: остальное обновить всё равно надо. Не работает он совсем - об этом скажет панель.
docker compose build --progress=plain telemetry
if errorlevel 1 echo The data receiver did not build, the previous version stays.

:: Идёт ли эфир - от этого зависит, можно ли трогать SRS. Обновление может принести
:: ему новый образ, и тогда "up -d" пересоздаст контейнер, а вслед за ним перезапустит
:: srtla-rec - restart: true в docker-compose.yml. Это обрыв эфира на несколько секунд.
:: SRS не ответил - считаем, что эфира нет: рвать нечего, а поднимать его надо.
set "SRS_LIVE=0"
set "SRS_STREAMS=%TEMP%\bondcast-srs-streams.json"
del /q "%SRS_STREAMS%" >nul 2>nul
curl -s -m 3 -o "%SRS_STREAMS%" http://localhost:1985/api/v1/streams/
if exist "%SRS_STREAMS%" findstr /C:"\"active\":true" "%SRS_STREAMS%" >nul && set "SRS_LIVE=1"
if "%SRS_LIVE%"=="1" goto updateKeepSrs

:: Пересоздаём только изменившееся. Если srs/srtla-rec когда-то пересоздавала сама
:: панель через Docker API, compose может споткнуться о занятое имя - тогда
:: обновляем хотя бы панель, остальное подтянется при следующем обычном запуске.
docker compose up -d srs srtla-rec panel overlay
if not errorlevel 1 goto updateSrsConf
docker compose up -d --no-deps panel
if not errorlevel 1 goto updateSrsConf
goto updateFailed

:updateKeepSrs
:: Эфир идёт: обновляем панель и оверлей, а SRS и srtla-rec не трогаем вовсе.
:: Их новый образ и конфиг подтянутся при следующем запуске ярлыком - тот сносит
:: и поднимает всё заново.
docker compose up -d --no-deps panel overlay
if errorlevel 1 goto updateFailed
call :startTelemetry
exit /b 0

:updateSrsConf
call :startTelemetry
:: srs.conf примонтирован в контейнер файлом, и SRS читает его только при старте.
:: Новый конфиг для compose - не изменение сервиса: "up -d" контейнер не трогает, и
:: настройка из обновления (например, буфер приёма SRT) молча не применялась бы до
:: следующего запуска ярлыком. Поэтому перезапускаем SRS сами - но только когда в
:: эфире никого нет: перезапуск рвёт эфир на несколько секунд. Идёт эфир или SRS
:: не ответил - не трогаем, конфиг подхватится при следующем обычном запуске.
set "SRS_STREAMS=%TEMP%\bondcast-srs-streams.json"
curl -s -m 3 -o "%SRS_STREAMS%" http://localhost:1985/api/v1/streams/
if errorlevel 1 exit /b 0
findstr /C:"\"code\":0" "%SRS_STREAMS%" >nul
if errorlevel 1 exit /b 0
findstr /C:"\"active\":true" "%SRS_STREAMS%" >nul
if not errorlevel 1 exit /b 0
docker compose restart srs
exit /b 0

:updateFailed
:: Старая панель, скорее всего, ещё жива - говорим ей, что перезапуск не вышел,
:: чтобы на странице появилась понятная подсказка, а не вечное "перезапускаю".
:: Текст ошибки - кодом: кириллица в .bat ломается на консолях с не-UTF-8 кодировкой,
:: расшифровывает его app.js.
curl -s -o nul -X POST -H "Content-Type: application/json" -d "{\"status\":\"error\",\"percent\":100,\"message\":\"restart-failed\"}" http://localhost:8081/api/update/progress
exit /b 1

:startTelemetry
docker compose up -d --no-deps telemetry
if not errorlevel 1 exit /b 0
echo.
echo The data receiver did not start, the error is above. Usually port 5000/TCP is taken by another program.
exit /b 1

:checkDocker
powershell -NoProfile -Command ^
  "$job = Start-Job { docker info 2>&1 | Out-Null; $LASTEXITCODE }; if (-not (Wait-Job $job -Timeout 15)) { Stop-Job $job | Out-Null; exit 2 }; exit (Receive-Job $job)"
set "DOCKER_CHECK=%errorlevel%"
exit /b
