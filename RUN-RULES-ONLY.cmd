@echo off
setlocal
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Windows.ps1" -Mode Rules
set "RESULT=%ERRORLEVEL%"
echo.
pause
exit /b %RESULT%
