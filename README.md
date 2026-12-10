# MSN Ad QA Runners (Java + Playwright)

This is the Java/Maven version of the Python `ads-runner` project. It does the same three runs, keeps the same options, and produces the same output files.

| Process | Python | Java launcher | Main class | Output |
|---|---|---|---|---|
| Copilot run, all geos | `python ad_refresh_runner.py` | `copilot.cmd` | `AdRefreshRunner` | `reports\Copilot_DD_MM-YY Noon/Evening.xlsx` |
| US sections run | `python msn_sections_runner.py` | `msn-sections.cmd` | `MsnSectionsRunner` | `reports\sections\US_DD-MM-YY ....xlsx` |
| MSN geos run (homepage + article) | `python msn_geos_runner.py` | `msn-geos.cmd` | `MsnGeosRunner` | `reports\geos\MSN_Geos_DD-MM-YY ....xlsx` |

The two Tampermonkey scripts are still built in, unchanged. They live in `src/main/resources/msn/` as `trap.js` and `refresh.js`.

## 1. One-time setup

- **JDK 17 or newer.** JDK 21 is installed on this PC.
- **Maven.** Run `mvn -v` to check it's on your PATH.
- **Google Chrome**, **Private Internet Access** (installed and logged in), and **CyberGhost** for the by-hand geos. These are the same as for the Python version.

You don't need a separate Playwright install, because the runners use your installed Chrome (`BROWSER_CHANNEL = "chrome"`). The first build downloads the Java libraries.

If you set `BROWSER_CHANNEL = null` to use Playwright's own Chromium instead, install it once:

```
mvn exec:java -e -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args="install chromium"
```

## 2. Running

Open a terminal (Command Prompt or the VS Code terminal) in this folder. The options are the same as in the Python scripts:

```
copilot.cmd
copilot.cmd --only US,Canada
copilot.cmd --only Canada:1
copilot.cmd --only Australia --cyberghost
copilot.cmd --rerun-failed
copilot.cmd --status 2026-11-26
copilot.cmd --sheet-only
copilot.cmd --merge 2026-11-26 Evening
copilot.cmd --pia-regions

msn-sections.cmd
msn-sections.cmd --only News,Money
msn-sections.cmd --rerun-failed
msn-sections.cmd --sheet-only --since 18:01

msn-geos.cmd
msn-geos.cmd --only UK,Japan
msn-geos.cmd --rerun-failed
msn-geos.cmd --status
msn-geos.cmd --pia-regions
msn-geos.cmd --sheet-only --since 18:01
```

To run from VS Code instead, go to **Run and Debug**, pick one of the three configurations, and press F5. To pass options, put them in `"args"` in `.vscode/launch.json`.

Without the launchers, the Maven command is:

```
mvn -q compile exec:java -Drunner=MsnGeosRunner "-Dexec.args=--only UK,Japan"
```

## 3. Editing geos, sections and links

The lists are JSON files in `config/` and use the same fields as the Python dicts:

| File | Used by | Entry |
|---|---|---|
| `config/copilot_geos.json` | Copilot run | `{"name", "country", "enabled", "links": [...]}` |
| `config/msn_geos.json` | MSN geos run | `{"name", "country", "article"}` |
| `config/sections.json` | US sections run | `{"name", "links": [window 1, window 2]}` |

The optional fields work the same way as before:

- `"pia_region": "saudi-arabia"` picks an exact PIA server.
- `"accept_countries": ["AE"]` accepts IPs from other countries too.
- `"vpn": "app", "vpn_app": "CyberGhost"` means you connect that geo by hand.
- `"enabled": false` skips the entry.

JSON has no comments, so the geos that were commented out in Python (Austria, Denmark, Belgium, CzechRepublic and Finland in the Copilot list) are now `"enabled": false`, with a `"note"` explaining why.

## 4. Settings

The shared settings are in `src/main/java/com/qa/sumit/msn/Settings.java`. They're the same names and values as the CONFIG block of `ad_refresh_runner.py`, for example `V3_CALLS_PER_LOAD`, `LOADS_PER_URL`, `MAX_PARALLEL`, `STUCK_MINUTES` and `BROWSER_CHANNEL`. Settings that belong to one run, such as `PAGE_V3_CALLS` and `SECTIONS_AT_ONCE`, are at the top of `MsnGeosRunner.java` and `MsnSectionsRunner.java`.

## 5. Differences from the Python version

- **To skip a by-hand geo, type `S` and press Enter.** Java can't read a single key press the way Python's `msvcrt` does.
- **Ctrl+C:** press it once. A shutdown hook then builds the sheet and status table from what finished, like Python's `KeyboardInterrupt` handling.
- **`VPN_MODE`:** only `"pia"` (the default) and `"app"` are supported. The older `"openvpn"` and `"openvpn-gui"` modes weren't ported.
- **Combined sheet:** it's always `.xlsx`. The Python CSV fallback was only for when `openpyxl` was missing.
- **Run files** (`runs\*.json` and `logs\*_run_*.json`) have the same layout as the Python ones, so `--rerun-failed` and `--status` also work on runs made with the Python scripts. The one exception is the very old sections run files that had no `"results"` key.
