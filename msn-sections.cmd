@echo off
rem US sections run - same options as "python msn_sections_runner.py", e.g.
rem   msn-sections.cmd --only News,Money      msn-sections.cmd --rerun-failed      msn-sections.cmd --sheet-only --since 18:01
cd /d "%~dp0"
set PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1
call mvn -q compile exec:java -Drunner=MsnSectionsRunner "-Dexec.args=%*"
