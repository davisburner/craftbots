@echo off
rem Start CraftBot on your own test server (the "local" entry in server.local.json).
cd /d "%~dp0"
set CRAFTBOT_SERVER=local
node main.js
pause
