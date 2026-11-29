@echo off
setlocal
cd /d "%~dp0"
call gradlew.bat run
exit /b %errorlevel%
