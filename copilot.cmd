@echo off
rem Copilot run (all geos) - same options as "python ad_refresh_runner.py", e.g.
rem   copilot.cmd --only US,Canada      copilot.cmd --rerun-failed      copilot.cmd --status
cd /d "%~dp0"
set PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1
call mvn -q compile exec:java -Drunner=AdRefreshRunner "-Dexec.args=%*"
