@echo off
setlocal
cd /d "%~dp0"
call gradlew.bat --console=plain archiveDesktop
if errorlevel 1 exit /b 1
echo Created: %CD%\build\releases
endlocal
