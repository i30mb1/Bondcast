@echo off
:: Ярлык на компьютере разработчика: всегда свежая панель из этой папки проекта.
:: Установленная из .exe копия живёт отдельно и сама до новой не дорастает: 23.12.2026 ярлык
:: месяц запускал 1.9.0, а вся работа шла здесь. Людям этот файл не нужен, в установщик не входит.
setlocal
cd /d "%~dp0"
title Bondcast Stream - getting the latest version...

:: Кнопки панели запускают скрипты этой папки, а не старой установленной копии: ту протоколы
:: помнят со дня установки. Только для этого пользователя, как и в installer/setup.iss. Прежний
:: вид вернёт переустановка из .exe.
call :protocol bondcast-obs "URL:Bondcast OBS Launcher" launch-obs.ps1

:: Идёт эфир - перезапуск его оборвёт, поэтому просто открываем панель.
curl -s -m 3 http://localhost:1985/api/v1/streams/ 2>nul | findstr /C:"\"active\":true" >nul
if not errorlevel 1 (
  echo The stream is live - not restarting anything, just opening the panel.
  start "" "http://localhost:8081"
  exit /b 0
)

:: Скобки обязательны: git может заменить и этот файл, а cmd читает .bat с диска по ходу дела.
:: Блок целиком он держит в памяти.
(
  set "GIT_TERMINAL_PROMPT=0"
  git -c http.lowSpeedLimit=1000 -c http.lowSpeedTime=10 pull --ff-only
  if errorlevel 1 echo Could not get the latest changes - starting what is already in this folder.
  rem Номер прошлого выпуска здесь врёт: панель предложит "обновиться" и вернёт старую версию.
  >VERSION echo dev
  "%~dp0start.bat"
)
exit /b

:protocol
reg add "HKCU\Software\Classes\%~1" /ve /d "%~2" /f >nul
reg add "HKCU\Software\Classes\%~1" /v "URL Protocol" /d "" /f >nul
reg add "HKCU\Software\Classes\%~1\shell\open\command" /ve /d "\"powershell.exe\" -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File \"%~dp0%~3\" \"%%1\"" /f >nul
if errorlevel 1 echo Could not register the %~1 button, the panel will use the old one.
exit /b
