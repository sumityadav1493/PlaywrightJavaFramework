package com.qa.sumit.msn;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.WaitUntilState;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Sheet;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.qa.sumit.msn.Settings.*;
import static com.qa.sumit.msn.Util.say;

/**
 * Copilot run (Java version of ad_refresh_runner.py).
 * For each geo in config/copilot_geos.json and each of its links:
 *   - opens the page in a fresh incognito-style Chrome window with both Tampermonkey scripts built in
 *   - scrolls + clicks empty space so the page stays "active"
 *   - waits for V3_CALLS_PER_LOAD v3 ad responses, then reloads; LOADS_PER_URL page loads
 *   - clicks the script's Download button -> saves the CSV + JSON report, then Clear
 *
 * Options (same as the Python script):
 *   (none)                         the geos in DEFAULT_GEOS (empty = every enabled geo)
 *   --only US,Canada               just these geos       --only Canada:1   just link 1 of Canada
 *   --only Australia --cyberghost  that geo through CyberGhost (by hand) this time
 *   --rerun-failed [date|file]     rerun only the links that weren't OK in the last run
 *   --status [date|file]           status table of the last run
 *   --sheet-only [date|file]       rebuild the sheet of the last run
 *   --merge [YYYY-MM-DD] [Noon|Evening]   one sheet with every geo of that slot (newest OK report wins)
 *   --pia-regions                  which PIA server each geo will use
 */
public final class AdRefreshRunner {
    private AdRefreshRunner() {}

    static final Path GEOS_FILE = Path.of("config", "copilot_geos.json");
    static final String LAUNCHER = "copilot.cmd";
    /** A plain run (no --only) runs just these geos. Empty = every enabled geo in GEOS_FILE. */
    static final Set<String> DEFAULT_GEOS = Set.of();
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern LINK_NO = Pattern.compile("-link(\\d+)-");

    static List<Geo> GEOS = List.of();
    static volatile RunStatus STATUS;

    record Job(int linkNo, String url, int runNo) {}

    record PlanItem(Geo geo, List<Job> jobs) {}

    /** A saved CSV report and the label it gets in the combined sheet (the link, plus "(run 2)" for repeats). */
    record CsvRef(String label, Path path) {}

    // ============================ run status file ============================
    // Every run writes runs/run_<date>_<time>.json with the result of every geo + link
    // (OK / FAILED / NO_REPORT / SKIPPED / PENDING and the reason). --rerun-failed reads it.
    static final class Entry {
        String geo;
        String country = "";
        String ovpn = "";
        int linkNo;
        String url = "";
        int runNo;
        String status = "PENDING";
        String reason = "";
        List<String> csv = new ArrayList<>();
        List<Map<String, Object>> loads = new ArrayList<>();
        List<Integer> consentAcceptedOnLoads;
        String updated = "";
    }

    static final class StatusData {
        String started;
        LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
    }

    static final class RunStatus {
        final Path path;
        final StatusData data;

        RunStatus(Path path, StatusData data) {
            this.path = path;
            this.data = data;
        }

        static RunStatus create(LocalDateTime started, List<PlanItem> plan) {
            Util.mkdirs(Path.of(RUN_DIR));
            Path path = Path.of(RUN_DIR, "run_" + started.format(Util.STAMP) + ".json");
            StatusData d = new StatusData();
            d.started = started.format(Util.ISO);
            RunStatus st = new RunStatus(path, d);
            for (PlanItem p : plan) {
                for (Job j : p.jobs()) {
                    d.entries.computeIfAbsent(p.geo().name + "|" + j.linkNo(), k -> {
                        Entry e = new Entry();
                        e.geo = p.geo().name;
                        e.country = p.geo().country == null ? "" : p.geo().country;
                        e.linkNo = j.linkNo();
                        e.url = j.url();
                        e.runNo = j.runNo();
                        return e;
                    });
                }
            }
            st.save();
            return st;
        }

        static RunStatus load(Path path) throws IOException {
            StatusData d = Json.read(path, StatusData.class);
            if (d == null || d.started == null) {
                throw new IOException("not a run status file: " + path);
            }
            if (d.entries == null) {
                d.entries = new LinkedHashMap<>();
            }
            return new RunStatus(path, d);
        }

        LocalDateTime started() {
            return LocalDateTime.parse(data.started);
        }

        synchronized void set(String geo, int linkNo, Consumer<Entry> change) {
            Entry e = data.entries.get(geo + "|" + linkNo);
            if (e == null) {
                return;
            }
            change.accept(e);
            e.updated = LocalDateTime.now().format(Util.ISO);
            save();
        }

        synchronized void setGeo(String geo, String status, String reason) {
            for (Entry e : data.entries.values()) {
                if (e.geo.equals(geo) && !"OK".equals(e.status)) {
                    set(geo, e.linkNo, x -> {
                        x.status = status;
                        x.reason = reason;
                    });
                }
            }
        }

        synchronized void save() {
            Json.writeAtomic(path, data);
        }

        synchronized List<Entry> entries() {
            return new ArrayList<>(data.entries.values());
        }

        List<Entry> notOk() {
            return entries().stream().filter(e -> !"OK".equals(e.status)).toList();
        }

        /** geo -> [(label, csv path)] in run order, for buildCombinedSheet. */
        LinkedHashMap<String, List<CsvRef>> sheetResults() {
            LinkedHashMap<String, List<CsvRef>> out = new LinkedHashMap<>();
            for (Entry e : entries()) {
                for (String p : e.csv) {
                    if (!Files.exists(Path.of(p))) {
                        continue;
                    }
                    String tag = e.runNo > 0 ? "  (run " + e.runNo + ")" : "";
                    out.computeIfAbsent(e.geo, k -> new ArrayList<>()).add(new CsvRef(e.url + tag, Path.of(p)));
                }
            }
            return out;
        }

        void printTable() {
            say("\nRun started " + data.started + "  (" + path + ")");
            say(String.format("  %-14s%-6s%-11s%s", "GEO", "LINK", "STATUS", "REASON / REPORT"));
            for (Entry e : entries()) {
                String info = !e.reason.isEmpty() ? e.reason
                        : (!e.csv.isEmpty() ? Path.of(e.csv.get(0)).getFileName().toString() : "");
                say(String.format("  %-14s%-6s%-11s%s", e.geo, e.linkNo, e.status, info));
            }
            List<Entry> bad = notOk();
            say("\n  " + (entries().size() - bad.size()) + " OK, " + bad.size() + " not OK"
                    + (bad.isEmpty() ? "" : "  ->  " + LAUNCHER + " --rerun-failed " + path.toString().replace('\\', '/')));
        }
    }

    // ============================ one link ============================
    record LoadResult(boolean done, int cycles, double secs, boolean consent) {}

    /**
     * Scroll between the top of the page and MAX_SCROLL_PX and click empty space, until
     * V3_CALLS_PER_LOAD v3 ad responses have arrived on this load.
     * live = one updating progress line (single window); otherwise milestone lines (parallel).
     */
    static LoadResult workPage(Page page, String host, AtomicInteger v3, String label, boolean live, String beatKey) {
        long start = System.currentTimeMillis();
        boolean useV3 = V3_CALLS_PER_LOAD > 0;
        boolean consentClicked = false;
        long nextConsentCheck = 0;
        String lastShown = null;
        Util.Activity activity = new Util.Activity(page, host, label);

        while (System.currentTimeMillis() - start < MAX_WAIT_PER_LOAD * 1000L) {
            Util.beat(beatKey);                                       // this window is alive
            int cycles = Util.jsInt(page, "window.__qaRefreshCycles || 0");
            int n = v3.get();
            boolean done = useV3 ? n >= V3_CALLS_PER_LOAD : cycles >= REFRESHES_PER_LOAD;
            String progress = useV3
                    ? "    " + label + "v3 ad responses " + n + "/" + V3_CALLS_PER_LOAD + "  |  ad refresh cycles: " + cycles
                    : "    " + label + "ad refresh " + cycles + "/" + REFRESHES_PER_LOAD + "  |  v3 ad responses: " + n;
            if (live) {
                String key = n + "/" + cycles;
                if (!key.equals(lastShown)) {                         // live progress on one line
                    lastShown = key;
                    say("\r" + progress + "   ", "");
                }
            } else {
                String key = useV3 ? (Math.min(n, V3_CALLS_PER_LOAD) / 6) + "/" + cycles : String.valueOf(cycles);
                if (!key.equals(lastShown) || done) {                 // a line every 6 v3 calls / refresh
                    lastShown = key;
                    say(progress);
                }
            }
            if (done) {
                if (live) {
                    say();
                }
                return new LoadResult(true, cycles, (System.currentTimeMillis() - start) / 1000.0, consentClicked);
            }

            // privacy pop-up ("I Accept") - only some geos show it; ads fire after accepting
            long now = System.currentTimeMillis();
            if (AUTO_ACCEPT_CONSENT && !consentClicked && now >= nextConsentCheck
                    && now - start <= CONSENT_WATCH_SECONDS * 1000L) {
                nextConsentCheck = now + 1500;
                if (Util.acceptConsent(page)) {
                    consentClicked = true;
                    say((live ? "\n" : "") + "    " + label + "privacy pop-up: clicked 'I Accept'");
                }
            }
            activity.step();
        }
        if (live) {
            say();
        }
        return new LoadResult(false, Util.jsInt(page, "window.__qaRefreshCycles || 0"),
                (System.currentTimeMillis() - start) / 1000.0, consentClicked);
    }

    static String linkTag(String geo, int linkNo) {
        return Util.safeName(geo) + "-link" + linkNo + "-" + ProcessHandle.current().pid();
    }

    record LoadSummary(int load, String status, int cycles, int v3) {}

    /** Runs one link in its own Chrome window (own browser + own storage). */
    static List<CsvRef> runLink(String url, int linkNo, int runNo, String geo, Path reportDir, Path logDir,
                                int slot, boolean live) {
        String host = Util.hostOf(url);
        String runTag = runNo > 0 ? " (run " + runNo + ")" : "";
        String label = live ? "" : "[link " + linkNo + "] ";
        List<CsvRef> csvFiles = new ArrayList<>();
        List<LoadSummary> summary = new ArrayList<>();
        List<Integer> consentLoads = new ArrayList<>();
        String beatKey = geo + "|" + linkNo;
        if (STATUS != null) {
            STATUS.set(geo, linkNo, e -> {
                e.status = "RUNNING";
                e.reason = "";
                e.csv = new ArrayList<>();
                e.loads = new ArrayList<>();
            });
        }
        Util.beat(beatKey);

        Path logFile = logDir.resolve(linkNo + "_" + Util.safeName(url) + ".txt");
        BrowserWindow w = null;
        try {
            w = new BrowserWindow(slot, linkTag(geo, linkNo), label);
            Page page = w.page;
            AtomicBoolean quotaWarned = new AtomicBoolean();
            page.onPageError(err -> {
                if (err != null && err.toLowerCase().contains("quota") && quotaWarned.compareAndSet(false, true)) {
                    say("    " + label + "! localStorage is full - some ads may not be recorded. "
                            + "Set DOWNLOAD_EVERY_LOAD = true to avoid this.");
                }
            });

            for (int load = 1; load <= LOADS_PER_URL; load++) {
                say("\n=== [" + geo + "] " + label + url + runTag + " | page load " + load + "/" + LOADS_PER_URL + " ===");
                w.console.add("\n===== PAGE LOAD " + load + " =====");
                w.v3.set(0);
                try {
                    if (load == 1) {
                        page.navigate(url, new Page.NavigateOptions()
                                .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(90000));
                    } else {
                        page.reload(new Page.ReloadOptions()
                                .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(90000));
                    }
                } catch (Exception e) {
                    say("    " + label + "! page load problem: " + Util.firstLine(e));
                }
                Util.pause(page, 3000);

                LoadResult r = workPage(page, host, w.v3, label, live, beatKey);
                String status = r.done() ? "OK" : "TIMEOUT";
                say(String.format("  %s%s: %d refresh cycles, %d v3 ad responses, %.0fs",
                        label, status, r.cycles(), w.v3.get(), r.secs()));
                summary.add(new LoadSummary(load, status, r.cycles(), w.v3.get()));
                if (r.consent()) {
                    consentLoads.add(load);
                }
                if (STATUS != null) {
                    List<Map<String, Object>> loads = summary.stream().map(s -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("load", s.load());
                        m.put("status", s.status());
                        m.put("refreshes", s.cycles());
                        m.put("v3", s.v3());
                        return m;
                    }).collect(Collectors.toList());
                    List<Integer> consent = new ArrayList<>(consentLoads);
                    STATUS.set(geo, linkNo, e -> {
                        e.consentAcceptedOnLoads = consent;
                        e.loads = loads;
                    });
                }

                if (DOWNLOAD_EVERY_LOAD || load == LOADS_PER_URL) {
                    for (Path f : Util.downloadReport(page, reportDir, geo, linkNo, label)) {
                        if (f.toString().toLowerCase().endsWith(".csv")) {   // only CSVs go into the sheet
                            csvFiles.add(new CsvRef(url + runTag, f));
                        }
                    }
                }
            }
        } finally {
            if (w != null) {
                w.close();
                Util.writeText(logFile, w.consoleText());
            }
        }

        long timeouts = summary.stream().filter(s -> s.status().equals("TIMEOUT")).count();
        if (STATUS != null) {
            if (!csvFiles.isEmpty()) {
                List<String> paths = csvFiles.stream().map(c -> c.path().toString()).toList();
                STATUS.set(geo, linkNo, e -> {
                    e.status = "OK";
                    e.csv = new ArrayList<>(paths);
                    e.reason = timeouts > 0 ? timeouts + " load(s) timed out" : "";
                });
            } else {
                STATUS.set(geo, linkNo, e -> {
                    e.status = "NO_REPORT";
                    e.reason = "finished but no report was downloaded (no v3 data captured?)";
                });
            }
        }
        StringBuilder sb = new StringBuilder("\n  Summary for " + label + url + runTag + ":");
        for (LoadSummary s : summary) {
            sb.append("\n    load ").append(s.load()).append(": ").append(s.status())
                    .append(", refreshes=").append(s.cycles()).append(", v3 responses=").append(s.v3());
        }
        sb.append("\n  console log -> ").append(logFile);
        say(sb.toString());
        return csvFiles;
    }

    /** runLink, but a crash only fails this link (reason + stack trace go to the run log). */
    static List<CsvRef> runLinkSafe(String url, int linkNo, int runNo, String geo, Path reportDir, Path logDir,
                                    int slot, boolean live) {
        try {
            return runLink(url, linkNo, runNo, geo, reportDir, logDir, slot, live);
        } catch (Exception e) {
            String reason = Util.shortError(e);
            say("  [" + geo + "] [link " + linkNo + "] ! FAILED: " + reason + "\n" + Util.stackTrace(e));
            if (STATUS != null) {
                String r = reason.length() > 300 ? reason.substring(0, 300) : reason;
                STATUS.set(geo, linkNo, x -> {
                    x.status = "FAILED";
                    x.reason = r;
                });
            }
            return List.of();
        }
    }

    /** All links of one geo (in batches of MAX_PARALLEL windows). */
    static List<CsvRef> run(String geo, List<Job> jobs) {
        Path reportDir = Path.of(REPORT_DIR, Util.safeName(geo));
        Path logDir = Path.of(LOG_DIR, Util.safeName(geo));
        Util.mkdirs(reportDir);
        Util.mkdirs(logDir);

        Map<Integer, List<CsvRef>> results = new ConcurrentHashMap<>();
        int batchSize = PARALLEL_LINKS ? MAX_PARALLEL : 1;
        boolean live = jobs.size() == 1 || !PARALLEL_LINKS;
        if (jobs.size() > 1 && PARALLEL_LINKS) {
            say("\n>>> [" + geo + "] running " + jobs.size() + " links at the same time, "
                    + Math.min(jobs.size(), MAX_PARALLEL) + " windows max");
        }
        for (int start = 0; start < jobs.size(); start += batchSize) {
            List<Job> batch = jobs.subList(start, Math.min(start + batchSize, jobs.size()));
            Map<Integer, Thread> threads = new LinkedHashMap<>();
            for (int slot = 0; slot < batch.size(); slot++) {
                Job j = batch.get(slot);
                int s = slot;
                Util.beat(geo + "|" + j.linkNo());
                threads.put(j.linkNo(), Util.startThread(geo + "-link" + j.linkNo(), () ->
                        results.put(j.linkNo(), runLinkSafe(j.url(), j.linkNo(), j.runNo(), geo, reportDir, logDir, s, live))));
                if (batch.size() > 1) {
                    Util.sleep(2000);                     // small stagger so windows open one after another
                }
            }
            Util.supervise(threads,
                    i -> geo + "|" + i,
                    i -> "[" + geo + "] [link " + i + "]",
                    i -> linkTag(geo, i),
                    i -> {
                        if (STATUS != null) {
                            STATUS.set(geo, i, e -> {
                                e.status = "FAILED";
                                e.reason = "window stopped responding (no progress for " + STUCK_MINUTES + " min)";
                            });
                        }
                        results.putIfAbsent(i, List.of());
                    });
        }

        say("\nDone with geo: " + geo);
        List<CsvRef> csv = new ArrayList<>();
        for (Job j : jobs) {                              // keep link order in the combined sheet
            csv.addAll(results.getOrDefault(j.linkNo(), List.of()));
        }
        return csv;
    }

    // ============================ combined sheet ============================
    static String combinedFileName(LocalDateTime when) {
        // e.g. Copilot_19_11-26 Noon  /  Copilot_19_11-26 Evening
        return "Copilot_" + when.format(DateTimeFormatter.ofPattern("dd_MM-yy")) + " " + Util.slotName(when);
    }

    record GeoReport(String geo, String url, String fileName, List<List<String>> rows) {}

    /** results: geo -> [(url, csv path)]. Merges only the .csv reports, one tab per geo. */
    static Path buildCombinedSheet(LinkedHashMap<String, List<CsvRef>> results, LocalDateTime when, String name) {
        List<GeoReport> reports = new ArrayList<>();
        for (Map.Entry<String, List<CsvRef>> e : results.entrySet()) {
            for (CsvRef ref : e.getValue()) {
                try {
                    List<List<String>> rows = Sheets.stripRates(Sheets.readCsv(ref.path()));   // no rates block
                    reports.add(new GeoReport(e.getKey(), ref.label(), ref.path().getFileName().toString(), rows));
                } catch (IOException ex) {
                    say("  ! could not read " + ref.path() + ": " + ex.getMessage());
                }
            }
        }
        if (reports.isEmpty()) {
            say("\nNo CSV reports to combine.");
            return null;
        }
        Path out = Sheets.uniquePath(Path.of(REPORT_DIR), name != null ? name : combinedFileName(when), ".xlsx");
        try {
            writeXlsx(out, reports, when);
            say("\nCombined sheet -> " + out);
            return out;
        } catch (IOException ex) {
            say("\n! could not save the sheet " + out + ": " + ex.getMessage());
            return null;
        }
    }

    /** One tab per geo (geo order kept). Inside a tab, each link's report follows the other. */
    static void writeXlsx(Path out, List<GeoReport> reports, LocalDateTime when) throws IOException {
        Sheets.Book book = new Sheets.Book();
        Map<String, Sheet> sheets = new HashMap<>();
        for (GeoReport r : reports) {
            Sheet ws = sheets.get(r.geo());
            if (ws == null) {
                ws = book.sheet(r.geo());
                Cell title = book.append(ws, List.of(r.geo() + "  |  " + combinedFileName(when) + "  (run started "
                        + when.format(DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm")) + ")"), false).getCell(0);
                title.setCellStyle(book.style("title", true, false, "FFFFFF", (short) 13, "1F4E78"));
                book.blank(ws, 1);
                ws.setColumnWidth(0, 30 * 256);
                for (int col = 1; col <= 15; col++) {
                    ws.setColumnWidth(col, 22 * 256);
                }
                ws.createFreezePane(0, 2);                   // freeze_panes = "A3"
                sheets.put(r.geo(), ws);
            }
            book.append(ws, List.of("Link: " + r.url()), false).getCell(0)
                    .setCellStyle(book.style("link", true, false, null, null, "DDEBF7"));
            book.append(ws, List.of("Report file: " + r.fileName()), false).getCell(0)
                    .setCellStyle(book.style("file", false, true, "666666", null, null));
            for (List<String> row : r.rows()) {
                book.append(ws, row, false);
            }
            book.blank(ws, 2);
        }
        book.save(out);
    }

    // ============================ plan / VPN ============================
    /** [(link_no, url, run_no)] for one geo; run_no numbers repeated links (run 1 / run 2). */
    static List<Job> jobsFor(Geo geo) {
        List<String> urls = geo.links.stream().map(String::strip).filter(l -> l.startsWith("http")).toList();
        List<Job> jobs = new ArrayList<>();
        for (int i = 0; i < urls.size(); i++) {
            String url = urls.get(i);
            long total = urls.stream().filter(url::equals).count();
            int runNo = total > 1 ? (int) urls.subList(0, i + 1).stream().filter(url::equals).count() : 0;
            jobs.add(new Job(i + 1, url, runNo));
        }
        return jobs;
    }

    /** Switches the VPN per geo and runs its links. */
    static void runPlan(List<PlanItem> plan, RunStatus status) {
        if (!USE_VPN) {
            for (PlanItem p : plan) {
                run(p.geo().name, p.jobs());
            }
            return;
        }
        if ("app".equals(VPN_MODE)) {
            for (PlanItem p : plan) {
                if (Vpn.waitForAppGeo(p.geo())) {
                    run(p.geo().name, p.jobs());
                } else {
                    status.setGeo(p.geo().name, "SKIPPED", Vpn.skipReason);
                }
            }
            return;
        }
        if (!"pia".equals(VPN_MODE)) {
            throw new Util.Abort("VPN_MODE \"" + VPN_MODE + "\" is not supported in the Java version - use \"pia\" or \"app\".");
        }

        Vpn.piaPreflight();
        say("IP before VPN: " + Vpn.ipText(Vpn.ipInfo()));
        say("(Make sure the PrivateVPN, CyberGhost and Surfshark apps are disconnected.)");
        List<PlanItem> auto = plan.stream().filter(p -> !p.geo().byHand()).toList();
        List<PlanItem> manual = plan.stream().filter(p -> p.geo().byHand()).toList();   // e.g. UK via CyberGhost
        for (PlanItem p : auto) {
            Vpn.Pia vpn = new Vpn.Pia(p.geo());
            try {
                if (vpn.connect()) {
                    run(p.geo().name, p.jobs());
                } else {
                    status.setGeo(p.geo().name, "SKIPPED", vpn.reason.isEmpty() ? "VPN did not connect" : vpn.reason);
                }
            } finally {
                vpn.disconnect();
            }
        }
        for (int i = 0; i < manual.size(); i++) {
            PlanItem p = manual.get(i);
            Vpn.Pia.ctl("disconnect");                  // PIA off, so the other VPN app can connect
            Util.sleep(3000);
            if (Vpn.waitForAppGeo(p.geo())) {
                run(p.geo().name, p.jobs());
                if (i == manual.size() - 1) {
                    say("\n### " + p.geo().name + " done - you can disconnect "
                            + (p.geo().vpnApp != null ? p.geo().vpnApp : "the VPN app") + " now");
                    Util.beep();
                }
            } else {
                status.setGeo(p.geo().name, "SKIPPED", Vpn.skipReason);
            }
        }
    }

    /** Combined sheet from every OK report of this run + the status table. */
    static void finish(RunStatus status) {
        buildCombinedSheet(status.sheetResults(), status.started(), null);
        status.printTable();
    }

    // ============================ --status / --merge / rebuild ============================
    /** Latest runs/*.json, or one given as a path or a date (YYYY-MM-DD = latest run that day). */
    static Path pickStatusFile(String arg) throws IOException {
        List<Path> files = listSorted(Path.of(RUN_DIR), "run_", ".json");
        if (arg != null) {
            if (Files.exists(Path.of(arg))) {
                return Path.of(arg);
            }
            files = files.stream().filter(f -> f.getFileName().toString().startsWith("run_" + arg)).toList();
        }
        return files.isEmpty() ? null : files.get(files.size() - 1);
    }

    static List<Path> listSorted(Path dir, String prefix, String suffix) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> {
                String n = p.getFileName().toString();
                return n.startsWith(prefix) && n.endsWith(suffix);
            }).sorted(Comparator.comparing(p -> p.getFileName().toString())).toList();
        }
    }

    static LocalDateTime mtime(Path p) {
        try {
            return LocalDateTime.ofInstant(Files.getLastModifiedTime(p).toInstant(), ZoneId.systemDefault());
        } catch (IOException e) {
            return LocalDateTime.MIN;
        }
    }

    /**
     * For runs made before status files existed: rebuilds one from the CSVs saved on `day`
     * and the CURRENT geo list. Links without a CSV that day count as MISSING.
     */
    static RunStatus statusFromReports(String day) throws IOException {
        LocalDateTime start = LocalDate.parse(day).atStartOfDay();
        LocalDateTime end = start.withHour(23).withMinute(59).withSecond(59);
        List<PlanItem> plan = GEOS.stream().filter(Geo::isEnabled).map(g -> new PlanItem(g, jobsFor(g)))
                .filter(p -> !p.jobs().isEmpty()).toList();
        LocalDateTime first = null;
        Map<String, List<String>> found = new HashMap<>();
        for (PlanItem p : plan) {
            Path folder = Path.of(REPORT_DIR, Util.safeName(p.geo().name));
            for (Path path : listSorted(folder, "", ".csv")) {
                LocalDateTime when = mtime(path);
                Matcher m = LINK_NO.matcher(path.getFileName().toString());
                if (!when.isBefore(start) && !when.isAfter(end) && m.find()) {
                    found.computeIfAbsent(p.geo().name + "|" + m.group(1), k -> new ArrayList<>()).add(path.toString());
                    first = first == null || when.isBefore(first) ? when : first;
                }
            }
        }
        RunStatus st = RunStatus.create(first != null ? first : start, plan);
        for (PlanItem p : plan) {
            for (Job j : p.jobs()) {
                List<String> csvs = found.get(p.geo().name + "|" + j.linkNo());
                if (csvs != null) {
                    List<String> sorted = new ArrayList<>(new TreeSet<>(csvs));
                    st.set(p.geo().name, j.linkNo(), e -> {
                        e.status = "OK";
                        e.csv = sorted;
                    });
                } else {
                    st.set(p.geo().name, j.linkNo(), e -> {
                        e.status = "MISSING";
                        e.reason = "no report saved on " + day;
                    });
                }
            }
        }
        say("(No status file for " + day + " - rebuilt one from the reports saved that day: " + st.path + ")");
        return st;
    }

    static RunStatus loadStatus(String arg) throws IOException {
        Path path = pickStatusFile(arg);
        if (path != null) {
            return RunStatus.load(path);
        }
        if (arg != null && DATE.matcher(arg).matches()) {
            return statusFromReports(arg);
        }
        return null;
    }

    /**
     * One sheet with every geo of a day's Noon or Evening runs (all runs + reruns together).
     * For each geo + link the newest OK report wins.
     */
    static Path mergeSlot(String day, String slot) throws IOException {
        LocalDateTime now = LocalDateTime.now();
        String d = day != null ? day : now.toLocalDate().toString();
        String s = slot != null ? slot.substring(0, 1).toUpperCase() + slot.substring(1).toLowerCase() : Util.slotName(now);
        Map<String, LocalDateTime> bestWhen = new HashMap<>();
        Map<String, Entry> best = new HashMap<>();
        List<String> used = new ArrayList<>();
        for (Path path : listSorted(Path.of(RUN_DIR), "run_" + d + "_", ".json")) {
            RunStatus st;
            try {
                st = RunStatus.load(path);
            } catch (Exception e) {
                continue;
            }
            if (!Util.slotName(st.started()).equals(s)) {
                continue;
            }
            int n = 0;
            for (Entry e : st.entries()) {
                List<String> csvs = e.csv.stream().filter(p -> Files.exists(Path.of(p))).toList();
                if ("OK".equals(e.status) && !csvs.isEmpty()) {
                    String key = e.geo + "|" + e.linkNo;
                    if (!bestWhen.containsKey(key) || !st.started().isBefore(bestWhen.get(key))) {
                        e.csv = new ArrayList<>(csvs);
                        bestWhen.put(key, st.started());
                        best.put(key, e);
                    }
                    n++;
                }
            }
            if (n > 0) {
                used.add(path.getFileName() + " (" + n + " OK)");
            }
        }
        if (best.isEmpty()) {
            say("No OK reports found for " + d + " " + s + ".");
            return null;
        }
        Map<String, Integer> order = new HashMap<>();
        for (int i = 0; i < GEOS.size(); i++) {
            order.put(GEOS.get(i).name, i);
        }
        List<Entry> sorted = new ArrayList<>(best.values());
        sorted.sort(Comparator.<Entry>comparingInt(e -> order.getOrDefault(e.geo, 999))
                .thenComparing(e -> e.geo).thenComparingInt(e -> e.linkNo));
        LinkedHashMap<String, List<CsvRef>> results = new LinkedHashMap<>();
        for (Entry e : sorted) {
            String tag = e.runNo > 0 ? "  (run " + e.runNo + ")" : "";
            for (String p : e.csv) {
                results.computeIfAbsent(e.geo, k -> new ArrayList<>()).add(new CsvRef(e.url + tag, Path.of(p)));
            }
        }
        LocalDateTime first = bestWhen.values().stream().min(Comparator.naturalOrder()).orElse(now);
        say("Merging " + d + " " + s + ": " + results.size() + " geos from " + String.join(", ", used));
        results.forEach((geo, files) -> say("  " + geo + ": " + files.size() + " report(s)"));
        List<String> missing = GEOS.stream().map(g -> g.name).filter(n -> !results.containsKey(n)).toList();
        if (!missing.isEmpty()) {
            say("  (no OK report for: " + String.join(", ", missing) + ")");
        }
        return buildCombinedSheet(results, first, combinedFileName(first) + " - all geos");
    }

    // ============================ main ============================
    public static void main(String[] args) {
        Util.main(() -> realMain(args));
    }

    static void realMain(String[] args) throws IOException {
        GEOS = Json.readGeos(GEOS_FILE);
        String cmd = args.length > 0 ? args[0] : "";
        String arg = args.length > 1 ? args[1] : null;
        RunStatus st = null;

        if (cmd.equals("--merge")) {
            String day = Arrays.stream(args).skip(1).filter(a -> DATE.matcher(a).matches()).findFirst().orElse(null);
            String slot = Arrays.stream(args).skip(1).filter(a -> a.equalsIgnoreCase("noon") || a.equalsIgnoreCase("evening"))
                    .findFirst().orElse(null);
            mergeSlot(day, slot);
            return;
        }

        if (cmd.equals("--pia-regions")) {
            List<String> regions = Vpn.Pia.regions(false);
            say("PIA regions: " + (regions.isEmpty() ? "(none - is the PIA app open?)" : String.join(", ", regions)));
            say("\nGeo -> PIA region the script will use:");
            for (Geo g : GEOS) {
                String r = new Vpn.Pia(g).region();
                say(String.format("  %-14s %-3s -> %s%s", g.name, g.country, r.isEmpty() ? "NOT FOUND" : r,
                        g.isEnabled() ? "" : "   (disabled)"));
            }
            return;
        }

        if (Set.of("--status", "--sheet-only", "--rerun-failed").contains(cmd)) {
            st = loadStatus(arg);
            if (st == null) {
                say("No run found. Give a date (YYYY-MM-DD) or a file from the 'runs' folder.");
                return;
            }
            if (cmd.equals("--status")) {
                st.printTable();
                return;
            }
            if (cmd.equals("--sheet-only")) {
                finish(st);
                return;
            }
        }

        LocalDateTime started = LocalDateTime.now();
        Util.mkdirs(Path.of(LOG_DIR));
        Path runLog = Path.of(LOG_DIR, "run_" + started.format(Util.STAMP) + ".log");
        Util.startRunLog(runLog);
        say("Reports folder: " + Path.of(REPORT_DIR).toAbsolutePath());
        say("Run log:        " + runLog.toAbsolutePath());

        List<PlanItem> plan = new ArrayList<>();
        if (cmd.equals("--rerun-failed") && st != null) {
            STATUS = st;
            List<Entry> todo = st.notOk();
            if (todo.isEmpty()) {
                st.printTable();
                say("\nNothing to rerun - every link of that run is OK.");
                return;
            }
            Map<String, Geo> byName = new HashMap<>();
            GEOS.forEach(g -> byName.put(g.name, g));
            Set<String> order = new LinkedHashSet<>();               // group the failed links by geo, run order kept
            todo.forEach(e -> order.add(e.geo));
            for (String name : order) {
                List<Entry> ents = todo.stream().filter(e -> e.geo.equals(name)).toList();
                Geo g = byName.containsKey(name) ? byName.get(name).copy() : Geo.named(name, "");
                if (g.country == null || g.country.isEmpty()) {
                    g.country = ents.get(0).country;
                }
                Map<Integer, String> nowLinks = new HashMap<>();
                if (byName.containsKey(name)) {
                    jobsFor(g).forEach(j -> nowLinks.put(j.linkNo(), j.url()));
                }
                plan.add(new PlanItem(g, ents.stream()
                        .map(e -> new Job(e.linkNo, nowLinks.getOrDefault(e.linkNo, e.url), e.runNo)).toList()));
            }
            say("\nRe-running " + todo.size() + " failed link(s) from " + st.path.getFileName() + ":");
            for (PlanItem p : plan) {
                say("  " + p.geo().name + ": link(s) "
                        + p.jobs().stream().map(j -> String.valueOf(j.linkNo())).collect(Collectors.joining(", ")));
            }
        } else {
            Map<String, Set<Integer>> only = null;                  // --only US,Canada  or  --only Canada:1
            if (cmd.equals("--only") && arg != null) {
                only = new LinkedHashMap<>();
                for (String s : arg.split(",")) {
                    s = s.strip().toLowerCase();
                    if (s.isEmpty()) {
                        continue;
                    }
                    String[] parts = s.split(":", 2);
                    Set<Integer> links = only.computeIfAbsent(parts[0].strip(), k -> new LinkedHashSet<>());
                    if (parts.length > 1 && parts[1].strip().matches("\\d+")) {
                        links.add(Integer.parseInt(parts[1].strip()));
                    }
                }
                Set<String> known = GEOS.stream().map(g -> g.name.toLowerCase()).collect(Collectors.toSet());
                List<String> unknown = only.keySet().stream().filter(n -> !known.contains(n)).sorted().toList();
                if (!unknown.isEmpty()) {
                    say("Not in " + GEOS_FILE + ": " + String.join(", ", unknown));
                    return;
                }
            }
            for (Geo g : GEOS) {
                if (only != null) {
                    Set<Integer> links = only.get(g.name.toLowerCase());
                    if (links == null) {
                        continue;
                    }
                    plan.add(new PlanItem(g, jobsFor(g).stream()
                            .filter(j -> links.isEmpty() || links.contains(j.linkNo())).toList()));
                } else if (g.isEnabled()
                        && (DEFAULT_GEOS.isEmpty() || DEFAULT_GEOS.contains(g.name.toLowerCase()))) {
                    plan.add(new PlanItem(g, jobsFor(g)));
                }
            }
            for (PlanItem p : plan) {
                say(p.geo().name + ": " + p.jobs().size() + " link run(s)"
                        + (p.jobs().isEmpty() ? "   <-- no valid link, will be skipped" : ""));
            }
            plan.removeIf(p -> p.jobs().isEmpty());
            STATUS = RunStatus.create(started, plan);
            say("Status file:    " + STATUS.path.toAbsolutePath());
        }

        if (Arrays.asList(args).contains("--cyberghost")) {        // this run only: through CyberGhost (by hand)
            plan = plan.stream().map(p -> {
                Geo g = p.geo().copy();
                g.vpn = "app";
                g.vpnApp = "CyberGhost";
                return new PlanItem(g, p.jobs());
            }).collect(Collectors.toList());
            say("This run uses CyberGhost for: " + plan.stream().map(p -> p.geo().name).collect(Collectors.joining(", ")));
        }

        RunStatus status = STATUS;
        Util.onCtrlC(() -> finish(status));
        runPlan(plan, status);
        if (Util.claimWrapUp()) {
            finish(status);
        }
    }
}
