@echo off
cd /d "%~dp0"
powershell -NoProfile -Command "Start-Process -FilePath '%~dp0gradlew.bat' -ArgumentList 'run' -Verb RunAs -WorkingDirectory '%~dp0'"
