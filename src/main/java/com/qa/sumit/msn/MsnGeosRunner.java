package com.qa.sumit.msn;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.WaitUntilState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.qa.sumit.msn.Settings.*;
import static com.qa.sumit.msn.Util.say;

/**
 * MSN geos run (Java version of msn_geos_runner.py): homepage + article, one geo at a time.
 *
 * For every geo in config/msn_geos.json: PIA connects to that country, then 2 Chrome windows:
 *   Homepage: msn.com -> 1 v3 call -> refresh -> 15 v3 calls -> refresh -> 15 v3 calls -> report
 *   Article:  msn.com -> 1 v3 call -> article  -> 15 v3 calls -> reload  -> 15 v3 calls -> report
 * A page with no data on PIA gets a 2nd try through CyberGhost at the end (by hand, it beeps).
 * At the end: reports/geos/MSN_Geos_DD-MM-YY Noon|Evening.xlsx, one tab per geo.
 *
 * Options:
 *   (none)                    all enabled geos
 *   --only UK,Japan           just these geos
 *   --rerun-failed [file]     rerun only the pages that weren't OK in the last run, then rebuild its sheet
 *   --status [file]           status table of the last run
 *   --pia-regions             which PIA server each geo will use
 *   --sheet-only [--since 18:01]   sheet from reports saved today (from 18:01)   (--merge = same)
 */
public final class MsnGeosRunner {
    private MsnGeosRunner() {}

    // ============================ CONFIG ============================
    static final Path GEOS_FILE = Path.of("config", "msn_geos.json");
    static final String HOME_URL = "https://www.msn.com/";   // homepage, and the first page of every window
    static final int START_V3_CALLS = 1;                       // wait for this many v3 calls on msn.com
    static final int START_MAX_WAIT = 90;                      // seconds to wait for that call
    static final int START_SETTLE_SECONDS = 4;                 // then give the capture script time to save it
    static final int PAGE_V3_CALLS = 15;                       // per refresh / article load
    static final int PAGE_LOADS = 2;                           // homepage: 2 refreshes;  article: link + 1 reload
    static final int NO_DATA_MIN_V3 = 1;                       // fewer v3 calls than this = NO DATA

    static final boolean USE_CYBERGHOST_RETRY = true;          // 2nd try for no-data pages through CyberGhost
    static final String CYBERGHOST_NAME = "CyberGhost";

    static final Path OUT_DIR = Path.of(REPORT_DIR, "geos");   // reports/geos/<Geo>/ + the sheet
    static final Path LOG_DIR_GEOS = Path.of(LOG_DIR, "geos"); // page console logs
    static final String RUN_PREFIX = "geos_run_";
    static final String SHEET_PREFIX = "MSN_Geos";
    static final String LAUNCHER = "msn-geos.cmd";
    // ================================================================

    static final List<String> PAGES = List.of("Homepage", "Article");
    static final Map<String, Integer> LINK_NO = Map.of("Homepage", 1, "Article", 2);   // in report file names
    private static final Pattern LINK_RE = Pattern.compile("-link(\\d+)-");

    static List<Geo> GEOS = List.of();

    record PlanItem(Geo geo, List<String> pages) {}

    static String tag(String geo, String page) {
        return "geos-" + Util.safeName(geo) + "-" + page + "-" + ProcessHandle.current().pid();
    }

    // ------------------------------- window -------------------------------
    /** Homepage: msn.com (1 v3) -> refresh (15) -> refresh (15) -> report.
     *  Article:  msn.com (1 v3) -> article (15) -> reload (15) -> report. */
    static void runWindow(String geo, String kind, String url, int slot, Map<String, RunFile.Result> results, String vpnName) {
        String key = geo + "|" + kind;
        String label = "[" + geo + " " + kind + "] ";
        Path outDir = OUT_DIR.resolve(Util.safeName(geo));
        Util.mkdirs(outDir);
        Util.mkdirs(LOG_DIR_GEOS);
        List<List<Object>> summary = new ArrayList<>();
        AtomicBoolean consent = new AtomicBoolean();
        int pageV3 = 0;
        Util.beat(key);
        BrowserWindow w = null;
        try {
            w = new BrowserWindow(slot, tag(geo, kind), null);
            Page page = w.page;

            // 1) msn.com -> 1 v3 call
            say("\n=== " + label + "msn.com (wait for " + START_V3_CALLS + " v3 call) ===");
            try {
                page.navigate(HOME_URL, new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(90000));
            } catch (Exception e) {
                say("    " + label + "! msn.com load problem: " + Util.firstLine(e));
            }
            Util.WaitResult r = Util.waitV3(page, w.v3, START_V3_CALLS, START_MAX_WAIT, label, key, consent);
            summary.add(List.of("msn.com", r.ok() ? "OK" : "TIMEOUT", w.v3.get(), Math.round(r.secs())));
            Util.pause(page, START_SETTLE_SECONDS * 1000L);

            // 2) refreshes (homepage) or article + reload -> 15 v3 calls each
            for (int load = 1; load <= PAGE_LOADS; load++) {
                w.v3.set(0);
                consent.set(false);
                boolean article = kind.equals("Article");
                String what = article && load == 1 ? "article" : article ? "reload" : "refresh " + load;
                say("\n=== " + label + what + " (wait for " + PAGE_V3_CALLS + " v3 calls) ===");
                try {
                    if (article && load == 1) {
                        page.navigate(url, new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(90000));
                    } else {
                        page.reload(new Page.ReloadOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(90000));
                    }
                } catch (Exception e) {
                    say("    " + label + "! page load problem: " + Util.firstLine(e));
                }
                Util.pause(page, 3000);
                r = Util.waitV3(page, w.v3, PAGE_V3_CALLS, MAX_WAIT_PER_LOAD, label, key, consent);
                pageV3 += w.v3.get();
                summary.add(List.of(what, r.ok() ? "OK" : "TIMEOUT", w.v3.get(), Math.round(r.secs())));
                say(String.format("  %s%s: %d v3 ad responses, %.0fs", label, r.ok() ? "OK" : "TIMEOUT", w.v3.get(), r.secs()));
            }

            // 3) report
            Util.beat(key);
            List<String> csvs = Util.downloadReport(page, outDir, geo, LINK_NO.get(kind), label).stream()
                    .filter(f -> f.toString().toLowerCase().endsWith(".csv")).map(Path::toString).toList();
            w.close();
            Util.writeText(LOG_DIR_GEOS.resolve(Util.safeName(geo) + "_" + kind + ".txt"), w.consoleText());
            w = null;

            RunFile.Result res = new RunFile.Result();
            if (csvs.isEmpty()) {
                res.status = "NO_DATA";
                res.reason = "no report saved";
            } else if (pageV3 < NO_DATA_MIN_V3) {
                res.status = "NO_DATA";
                res.reason = pageV3 + " v3 calls after msn.com";
            } else {
                res.status = "OK";
            }
            res.csv = new ArrayList<>(csvs);
            res.url = url;
            res.vpn = vpnName;
            res.v3 = pageV3;
            res.summary = summary;
            res.time = LocalDateTime.now().format(Util.ISO);
            results.put(key, res);
        } catch (Exception e) {
            say("  " + label + "! FAILED: " + Util.shortError(e) + "\n" + Util.stackTrace(e));
            String reason = Util.shortError(e);
            RunFile.Result res = RunFile.Result.of("FAILED", reason.length() > 200 ? reason.substring(0, 200) : reason);
            res.url = url;
            res.vpn = vpnName;
            res.summary = summary;
            results.put(key, res);
        } finally {
            if (w != null) {
                w.close();
                Util.writeText(LOG_DIR_GEOS.resolve(Util.safeName(geo) + "_" + kind + ".txt"), w.consoleText());
            }
        }
    }

    /** Runs the given pages of one geo at the same time (the VPN is already connected). */
    static void runGeo(Geo geo, List<String> pages, Map<String, RunFile.Result> results, String vpnName, Runnable save) {
        say("\n>>> " + geo.name + " via " + vpnName + ": " + String.join(", ", pages));
        Map<String, Thread> threads = new LinkedHashMap<>();
        for (int slot = 0; slot < pages.size(); slot++) {
            String kind = pages.get(slot);
            String key = geo.name + "|" + kind;
            String url = kind.equals("Homepage") ? HOME_URL : geo.article;
            int s = slot;
            Util.beat(key);
            threads.put(key, Util.startThread(key, () -> runWindow(geo.name, kind, url, s, results, vpnName)));
            Util.sleep(2000);
        }
        Util.supervise(threads, k -> k, k -> "[" + k.replace('|', ' ') + "]",
                k -> tag(k.split("\\|")[0], k.split("\\|")[1]),
                k -> {
                    RunFile.Result res = RunFile.Result.of("FAILED", "window stopped responding (" + STUCK_MINUTES + " min)");
                    res.vpn = vpnName;
                    results.put(k, res);
                });
        save.run();
    }

    static List<String> pagesOf(Geo geo) {
        return PAGES.stream().filter(k -> k.equals("Homepage") || (geo.article != null && !geo.article.isBlank())).toList();
    }

    /** PIA first; then CyberGhost for no-data / no-VPN pages. */
    static void runPlan(List<PlanItem> plan, Map<String, RunFile.Result> results, Runnable save) {
        List<PlanItem> second = new ArrayList<>();               // (geo, pages) for the CyberGhost try
        List<PlanItem> pia = plan.stream().filter(p -> !p.geo().byHand()).toList();
        if (!pia.isEmpty()) {
            Vpn.piaPreflight();
            say("IP before VPN: " + Vpn.ipText(Vpn.ipInfo()));
            say("(Make sure the CyberGhost, PrivateVPN and Surfshark apps are disconnected.)");
        }
        for (PlanItem p : pia) {
            Vpn.Pia vpn = new Vpn.Pia(p.geo());
            try {
                if (vpn.connect()) {
                    runGeo(p.geo(), p.pages(), results, "PIA", save);
                } else {
                    for (String kind : p.pages()) {
                        RunFile.Result res = RunFile.Result.of("SKIPPED", vpn.reason.isEmpty() ? "PIA did not connect" : vpn.reason);
                        res.vpn = "PIA";
                        results.put(p.geo().name + "|" + kind, res);
                    }
                    save.run();
                }
            } finally {
                vpn.disconnect();
            }
            List<String> retry = p.pages().stream().filter(k -> {
                RunFile.Result r = results.get(p.geo().name + "|" + k);
                return r != null && (r.status.equals("NO_DATA") || r.status.equals("SKIPPED"));
            }).toList();
            if (!retry.isEmpty()) {
                second.add(new PlanItem(p.geo(), retry));
            }
        }
        List<PlanItem> all = new ArrayList<>(plan.stream().filter(p -> p.geo().byHand()).toList());
        all.addAll(second);
        second = all;

        if (second.isEmpty()) {
            return;
        }
        if (!USE_CYBERGHOST_RETRY) {
            say("\n(CyberGhost retry is off - no-data pages stay as they are)");
            return;
        }
        say("\n######## 2nd try through " + CYBERGHOST_NAME + ": " + second.stream()
                .map(p -> p.geo().name + " (" + String.join("+", p.pages()) + ")").collect(Collectors.joining(", ")));
        Vpn.Pia.ctl("disconnect");                                // PIA off, so CyberGhost can connect
        Util.sleep(3000);
        for (PlanItem p : second) {
            Geo g = p.geo().copy();
            g.vpnApp = CYBERGHOST_NAME;
            if (Vpn.waitForAppGeo(g)) {
                runGeo(g, p.pages(), results, CYBERGHOST_NAME, save);
            } else {
                for (String kind : p.pages()) {
                    String key = p.geo().name + "|" + kind;
                    RunFile.Result old = results.get(key);
                    if (old == null || !old.ok()) {
                        RunFile.Result res = old != null ? old : RunFile.Result.of("SKIPPED", "");
                        if (res.status == null || res.status.isEmpty()) {
                            res.status = "SKIPPED";
                        }
                        res.reason = CYBERGHOST_NAME + ": " + Vpn.skipReason;
                        results.put(key, res);
                    }
                }
                save.run();
            }
        }
        say("\n### " + CYBERGHOST_NAME + " part done - you can disconnect " + CYBERGHOST_NAME + " now");
        Util.beep();
    }

    // ------------------------------ run file ------------------------------
    static Path latestRunFile(String arg) throws IOException {
        if (arg != null && Files.exists(Path.of(arg))) {
            return Path.of(arg);
        }
        List<Path> files = AdRefreshRunner.listSorted(Path.of(LOG_DIR), RUN_PREFIX, ".json");
        return files.isEmpty() ? null : files.get(files.size() - 1);
    }

    static void printTable(List<String> planned, Map<String, RunFile.Result> results) {
        say("\n  GEO              PAGE      STATUS     VPN          V3   REASON");
        int bad = 0;
        for (String key : planned) {
            String[] gk = key.split("\\|", 2);
            RunFile.Result r = results.getOrDefault(key, RunFile.Result.of("NOT RUN", ""));
            if (!r.ok()) {
                bad++;
            }
            say(String.format("  %-16s %-9s %-10s %-12s %-4s %s", gk[0], gk.length > 1 ? gk[1] : "", r.status,
                    r.vpn == null ? "" : r.vpn, r.v3 == null ? "" : r.v3, r.reason == null ? "" : r.reason));
        }
        say("\n  " + (planned.size() - bad) + " OK, " + bad + " not OK" + (bad > 0 ? "  ->  " + LAUNCHER + " --rerun-failed" : ""));
    }

    // ------------------------------- sheet -------------------------------
    /** One tab per geo: homepage report, then article report. */
    static Path buildSheet(Map<String, RunFile.Result> results, LocalDateTime when) {
        List<String> order = new ArrayList<>(GEOS.stream().map(g -> g.name).toList());
        Set<String> extra = new TreeSet<>();
        synchronized (results) {
            results.keySet().forEach(k -> extra.add(k.split("\\|")[0]));
        }
        extra.removeAll(order);
        order.addAll(extra);
        LinkedHashMap<String, List<Path>> tabs = new LinkedHashMap<>();
        for (String geo : order) {
            List<Path> files = new ArrayList<>();
            for (String kind : PAGES) {
                RunFile.Result r = results.get(geo + "|" + kind);
                if (r != null) {
                    r.csv.stream().map(Path::of).filter(Files::exists).forEach(files::add);
                }
            }
            tabs.put(geo, files);
        }
        String name = SHEET_PREFIX + "_" + when.format(DateTimeFormatter.ofPattern("dd-MM-yy")) + " " + Util.slotName(when);
        try {
            Path out = Sheets.writeTabs(OUT_DIR, name, tabs, true, null);
            say(out == null ? "\nNo geo reports to put in a sheet." : "\nSheet -> " + out);
            return out;
        } catch (IOException e) {
            say("\n! could not save the sheet: " + e.getMessage());
            return null;
        }
    }

    /** --sheet-only: newest report per geo + page saved today (from `since`, if given). */
    static Map<String, RunFile.Result> resultsFromToday(LocalDateTime since, LocalDateTime[] first) throws IOException {
        LocalDate today = LocalDate.now();
        Map<String, RunFile.Result> res = new LinkedHashMap<>();
        Map<String, String> names = new HashMap<>();
        GEOS.forEach(g -> names.put(Util.safeName(g.name), g.name));
        if (Files.isDirectory(OUT_DIR)) {
            List<Path> folders;
            try (Stream<Path> s = Files.list(OUT_DIR)) {
                folders = s.filter(Files::isDirectory).toList();
            }
            for (Path folder : folders) {
                String geo = names.getOrDefault(folder.getFileName().toString(), folder.getFileName().toString());
                List<Path> csvs = AdRefreshRunner.listSorted(folder, "", ".csv").stream()
                        .sorted((a, b) -> AdRefreshRunner.mtime(a).compareTo(AdRefreshRunner.mtime(b))).toList();
                for (Path path : csvs) {
                    LocalDateTime when = AdRefreshRunner.mtime(path);
                    Matcher m = LINK_RE.matcher(path.getFileName().toString());
                    if (when.toLocalDate().equals(today) && m.find() && (since == null || !when.isBefore(since))) {
                        String kind = m.group(1).equals("1") ? "Homepage" : "Article";
                        RunFile.Result r = RunFile.Result.of("OK", "");
                        r.csv = new ArrayList<>(List.of(path.toString()));
                        res.put(geo + "|" + kind, r);
                        first[0] = first[0] == null || when.isBefore(first[0]) ? when : first[0];
                    }
                }
            }
        }
        return res;
    }

    // ------------------------------- main -------------------------------
    public static void main(String[] args) {
        Util.main(() -> realMain(args));
    }

    static void realMain(String[] argv) throws IOException {
        GEOS = Json.readGeos(GEOS_FILE);
        List<String> args = new ArrayList<>(Arrays.asList(argv));
        Set<String> knownOptions = Set.of("--sheet-only", "--merge", "--since", "--status", "--rerun-failed", "--only", "--pia-regions");
        List<String> unknown = args.stream().filter(a -> a.startsWith("--") && !knownOptions.contains(a)).toList();
        if (!unknown.isEmpty()) {                                // a typo must not start a full run
            say("Unknown option: " + String.join(" ", unknown) + "   (see the top of MsnGeosRunner.java for the options)");
            return;
        }
        args.replaceAll(a -> a.equals("--merge") ? "--sheet-only" : a);   // --merge = --sheet-only
        Util.mkdirs(Path.of(LOG_DIR));

        if (args.contains("--sheet-only")) {
            LocalDateTime since = null;
            int i = args.indexOf("--since");
            if (i >= 0 && i + 1 < args.size()) {
                since = Util.parseSince(args.get(i + 1));
                say("Only reports saved from " + since.format(DateTimeFormatter.ofPattern("HH:mm")) + " today");
            }
            LocalDateTime[] first = {null};
            Map<String, RunFile.Result> res = resultsFromToday(since, first);
            say("Reports found: " + res.size());
            buildSheet(res, first[0] != null ? first[0] : LocalDateTime.now());
            return;
        }

        if (args.contains("--pia-regions")) {
            say("Geo -> PIA region the script will use:");
            for (Geo g : GEOS) {
                String region = new Vpn.Pia(g).region();
                String r = g.byHand() ? "CyberGhost (by hand)" : region.isEmpty() ? "NOT FOUND -> CyberGhost" : region;
                say(String.format("  %-16s %-3s -> %s", g.name, g.country, r));
            }
            return;
        }

        String jsonArg = args.stream().filter(a -> a.endsWith(".json")).findFirst().orElse(null);
        if (args.contains("--status")) {
            Path f = latestRunFile(jsonArg);
            if (f == null) {
                say("No geos run found.");
                return;
            }
            RunFile rf = RunFile.load(f);
            say("Run file: " + f);
            printTable(rf.planned, rf.results);
            return;
        }

        LocalDateTime now = LocalDateTime.now();
        Map<String, Geo> byName = new HashMap<>();
        GEOS.forEach(g -> byName.put(g.name, g));
        List<PlanItem> plan = new ArrayList<>();
        Path runFile;
        LocalDateTime started;
        List<String> planned;
        Map<String, RunFile.Result> results;

        if (args.contains("--rerun-failed")) {
            runFile = latestRunFile(jsonArg);
            if (runFile == null) {
                say("No geos run found to rerun.");
                return;
            }
            RunFile rf = RunFile.load(runFile);
            started = rf.startedAt();
            planned = rf.planned;
            results = Collections.synchronizedMap(new LinkedHashMap<>(rf.results));
            Map<String, List<String>> todo = new LinkedHashMap<>();
            for (String key : planned) {
                RunFile.Result r = results.get(key);
                if (r == null || !r.ok()) {
                    String[] gk = key.split("\\|", 2);
                    todo.computeIfAbsent(gk[0], k -> new ArrayList<>()).add(gk[1]);
                }
            }
            for (Map.Entry<String, List<String>> e : todo.entrySet()) {
                Geo geo = byName.get(e.getKey());
                if (geo == null) {
                    say("  ! " + e.getKey() + " is no longer in " + GEOS_FILE + " - skipped");
                    continue;
                }
                List<String> kinds = e.getValue().stream().filter(pagesOf(geo)::contains).toList();
                if (!kinds.isEmpty()) {
                    plan.add(new PlanItem(geo, kinds));
                }
            }
            Path log = Path.of(LOG_DIR, RUN_PREFIX + "rerun_" + now.format(Util.STAMP) + ".log");
            Util.startRunLog(log);
            say("Run file: " + runFile + "   (started " + started.format(DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm")) + ")");
            if (plan.isEmpty()) {
                printTable(planned, results);
                say("\nNothing to rerun - every page of that run is OK.");
                return;
            }
            say("Re-running: " + plan.stream().map(p -> p.geo().name + " (" + String.join("+", p.pages()) + ")")
                    .collect(Collectors.joining(", ")));
            say("Run log:  " + log.toAbsolutePath());
        } else {
            Set<String> only = null;
            int i = args.indexOf("--only");
            if (i >= 0 && i + 1 < args.size()) {
                only = Arrays.stream(args.get(i + 1).split(",")).map(s -> s.strip().toLowerCase()).collect(Collectors.toSet());
            }
            Set<String> o = only;
            List<Geo> geos = GEOS.stream().filter(g -> o == null ? g.isEnabled() : o.contains(g.name.toLowerCase())).toList();
            if (geos.isEmpty()) {
                say("No geos to run - check " + GEOS_FILE + " / --only.");
                return;
            }
            started = now;
            runFile = Path.of(LOG_DIR, RUN_PREFIX + started.format(Util.STAMP) + ".json");
            Path log = Path.of(LOG_DIR, RUN_PREFIX + started.format(Util.STAMP) + ".log");
            Util.startRunLog(log);
            geos.forEach(g -> plan.add(new PlanItem(g, pagesOf(g))));
            planned = new ArrayList<>();
            for (PlanItem p : plan) {
                p.pages().forEach(k -> planned.add(p.geo().name + "|" + k));
            }
            results = Collections.synchronizedMap(new LinkedHashMap<>());
            say("Geos (" + geos.size() + "): " + geos.stream().map(g -> g.name).collect(Collectors.joining(", ")));
            List<String> noArticle = geos.stream().filter(g -> !pagesOf(g).contains("Article")).map(g -> g.name).toList();
            if (!noArticle.isEmpty()) {
                say("(no article link - homepage only: " + String.join(", ", noArticle) + ")");
            }
            say("Run log:  " + log.toAbsolutePath());
        }

        Path rf = runFile;
        LocalDateTime st = started;
        List<String> pl = planned;
        Runnable save = () -> RunFile.save(rf, st, pl, results);
        save.run();
        Runnable wrapUp = () -> {
            Vpn.Pia.ctl("disconnect");
            save.run();
            buildSheet(results, st);
            printTable(pl, results);
        };
        Util.onCtrlC(wrapUp);
        try {
            runPlan(plan, results, save);
        } catch (Util.Abort a) {
            Vpn.Pia.ctl("disconnect");
            throw a;
        }
        if (Util.claimWrapUp()) {
            wrapUp.run();
        }
    }
}
