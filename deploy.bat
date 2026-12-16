@echo off
setlocal
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\deploy.ps1" %*
set "code=%errorlevel%"
echo.
if not "%code%"=="0" (
  echo Deploy failed with exit code %code%.
) else (
  echo Deploy finished.
)
pause
exit /b %code%
