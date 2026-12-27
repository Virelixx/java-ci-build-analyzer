@echo off
setlocal
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Windows.ps1" -Mode Rebuild
set "RESULT=%ERRORLEVEL%"
echo.
pause
exit /b %RESULT%
