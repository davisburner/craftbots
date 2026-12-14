@echo off
rem Start CraftBot on the hosted server (the "akliz" entry in server.local.json).
cd /d "%~dp0"
set CRAFTBOT_SERVER=akliz
node main.js
pause
