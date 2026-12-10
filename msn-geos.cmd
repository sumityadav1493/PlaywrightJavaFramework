@echo off
rem MSN geos run (homepage + article) - same options as "python msn_geos_runner.py", e.g.
rem   msn-geos.cmd --only UK,Japan      msn-geos.cmd --rerun-failed      msn-geos.cmd --sheet-only --since 18:01
cd /d "%~dp0"
set PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1
call mvn -q compile exec:java -Drunner=MsnGeosRunner "-Dexec.args=%*"
