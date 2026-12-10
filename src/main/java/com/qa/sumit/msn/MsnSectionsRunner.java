package com.qa.sumit.msn;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.WaitUntilState;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellReference;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.qa.sumit.msn.Settings.*;
import static com.qa.sumit.msn.Util.say;

/**
 * MSN US sections run (Java version of msn_sections_runner.py).
 *
 * Connects PIA to US - New York, then for every section in config/sections.json opens its 2 links
 * in 2 Chrome windows - 2 sections at once = 4 windows:
 *   msn.com -> 1 v3 call -> section link -> 15 v3 calls -> reload -> 15 v3 calls -> report
 * At the end: reports/sections/US_DD-MM-YY Noon|Evening.xlsx, one tab per section + a "Rates" tab
 * filled with every section's rate summary tables (copied rows are hidden on the section tabs).
 *
 * Options:
 *   (none)                      all sections
 *   --only News,Money           just these sections
 *   --sheet-only [--since 18:01]   rebuild the sheet from today's reports (from 18:01)  (--merge = same)
 *   --rerun-failed [file.json]  rerun ONLY the windows that weren't OK in the last run, then rebuild its sheet
 */
public final class MsnSectionsRunner {
    private MsnSectionsRunner() {}

    // ============================ CONFIG ============================
    static final Path SECTIONS_FILE = Path.of("config", "sections.json");
    static final String START_URL = "https://www.msn.com/";   // opened first in every window
    static final int START_V3_CALLS = 1;
    static final int SECTION_V3_CALLS = 15;                    // per section page load
    static final int SECTION_LOADS = 2;                        // first load + 1 reload
    static final int START_MAX_WAIT = 90;
    static final int START_SETTLE_SECONDS = 4;
    static final int SECTIONS_AT_ONCE = 2;                     // 2 sections x 2 windows = 4 windows
    static final List<String> RUN_ALONE = List.of("Gaming");   // heavy pages: run by themselves at the end

    static final boolean USE_PIA = true;                       // false = you connect your VPN to the US yourself
    static final Geo PIA_GEO = piaGeo();

    static final Path OUT_DIR = Path.of(REPORT_DIR, "sections");
    static final Path LOG_DIR_SECTIONS = Path.of(LOG_DIR, "sections");
    static final String LAUNCHER = "msn-sections.cmd";
    // Rates tab: size headers in row 1, yellow section labels at these rows (before the rate rows
    // copied from the section tabs are put under each label - see addRatesTab)
    static final String[][] RATES_HEADERS = {{"A", "300X250"}, {"F", "300X600"}, {"K", "970x250"}, {"P", "728x90"}};
    static final List<String> RATES_LABEL_COLS = List.of("E", "J", "O", "T");
    static final Map<String, Integer> RATES_ROWS = new LinkedHashMap<>();
    static {
        Object[][] rows = {{"News", 2}, {"Sports", 9}, {"Autos", 16}, {"Money", 23}, {"Weather", 30}, {"Watch", 37},
            {"Health", 42}, {"Travel", 49}, {"Gaming", 55}, {"Entertainment", 60}};
        for (Object[] r : rows) {
            RATES_ROWS.put((String) r[0], (Integer) r[1]);
        }
    }
    // ================================================================

    private static final Pattern LINK_RE = Pattern.compile("-link(\\d+)-");
    static List<Geo> SECTIONS = List.of();      // name + 2 links

    record Job(String section, int window, String url) {}

    private static Geo piaGeo() {
        Geo g = Geo.named("US", "US");
        g.piaRegion = "us-new-york";
        return g;
    }

    static String tag(String section, int window) {
        return "sections-" + Util.safeName(section) + "-w" + window + "-" + ProcessHandle.current().pid();
    }

    static String key(String section, int window) {
        return section + "|" + window;
    }

    /** One window: msn.com (1 v3) -> section link (15 v3) -> reload (15 v3) -> report. */
    static void runWindow(String section, int window, String url, int slot, Map<String, RunFile.Result> results) {
        String key = key(section, window);
        String label = "[" + section + " " + window + "] ";
        Path outDir = OUT_DIR.resolve(Util.safeName(section));
        Util.mkdirs(outDir);
        Util.mkdirs(LOG_DIR_SECTIONS);
        List<List<Object>> summary = new ArrayList<>();
        AtomicBoolean consent = new AtomicBoolean();
        Util.beat(key);
        BrowserWindow w = null;
        try {
            w = new BrowserWindow(slot, tag(section, window), null);
            Page page = w.page;

            // 1) msn.com -> 1 v3 call
            say("\n=== " + label + "msn.com (wait for " + START_V3_CALLS + " v3 call) ===");
            try {
                page.navigate(START_URL, new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(90000));
            } catch (Exception e) {
                say("    " + label + "! msn.com load problem: " + Util.firstLine(e));
            }
            Util.WaitResult r = Util.waitV3(page, w.v3, START_V3_CALLS, START_MAX_WAIT, label, key, consent);
            summary.add(List.of("msn.com", r.ok() ? "OK" : "TIMEOUT", w.v3.get(), r.secs()));
            Util.pause(page, START_SETTLE_SECONDS * 1000L);          // msn.com data saved before leaving

            // 2) section link + reloads -> 15 v3 calls each
            for (int load = 1; load <= SECTION_LOADS; load++) {
                w.v3.set(0);
                consent.set(false);
                String what = load == 1 ? "section link" : "reload";
                say("\n=== " + label + what + " " + load + "/" + SECTION_LOADS + " (wait for " + SECTION_V3_CALLS + " v3 calls) ===");
                try {
                    if (load == 1) {
                        page.navigate(url, new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(90000));
                    } else {
                        page.reload(new Page.ReloadOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(90000));
                    }
                } catch (Exception e) {
                    say("    " + label + "! page load problem: " + Util.firstLine(e));
                }
                Util.pause(page, 3000);
                r = Util.waitV3(page, w.v3, SECTION_V3_CALLS, MAX_WAIT_PER_LOAD, label, key, consent);
                summary.add(List.of(what, r.ok() ? "OK" : "TIMEOUT", w.v3.get(), r.secs()));
                say(String.format("  %s%s: %d v3 ad responses, %.0fs", label, r.ok() ? "OK" : "TIMEOUT", w.v3.get(), r.secs()));
            }

            // 3) report
            Util.beat(key);
            List<String> csvs = Util.downloadReport(page, outDir, section, window, label).stream()
                    .filter(f -> f.toString().toLowerCase().endsWith(".csv")).map(Path::toString).toList();
            RunFile.Result res = RunFile.Result.of(csvs.isEmpty() ? "NO_REPORT" : "OK", "");
            res.csv = new ArrayList<>(csvs);
            res.url = url;
            res.summary = summary;
            results.put(key, res);
        } catch (Exception e) {
            say("  " + label + "! FAILED: " + Util.shortError(e) + "\n" + Util.stackTrace(e));
            String reason = Util.shortError(e);
            RunFile.Result res = RunFile.Result.of("FAILED", reason.length() > 200 ? reason.substring(0, 200) : reason);
            res.url = url;
            res.summary = summary;
            results.putIfAbsent(key, res);
        } finally {
            if (w != null) {
                w.close();
                Util.writeText(LOG_DIR_SECTIONS.resolve(Util.safeName(section) + "_w" + window + ".txt"), w.consoleText());
            }
        }
        say("\n  Summary " + label + ": " + summary.stream()
                .map(s -> s.get(0) + " " + s.get(1) + " (" + s.get(2) + " v3)").collect(Collectors.joining("; ")));
    }

    /** Runs SECTIONS_AT_ONCE * 2 windows at a time; sections in RUN_ALONE run on their own, after the others. */
    static void runJobs(List<Job> jobs, Map<String, RunFile.Result> results, Runnable save) {
        int perBatch = SECTIONS_AT_ONCE * 2;
        Set<String> alone = RUN_ALONE.stream().map(String::toLowerCase).collect(Collectors.toSet());
        List<Job> normal = jobs.stream().filter(j -> !alone.contains(j.section().toLowerCase())).toList();
        List<List<Job>> batches = new ArrayList<>();
        for (int i = 0; i < normal.size(); i += perBatch) {
            batches.add(normal.subList(i, Math.min(i + perBatch, normal.size())));
        }
        Set<String> aloneSections = new LinkedHashSet<>();
        jobs.stream().filter(j -> alone.contains(j.section().toLowerCase())).forEach(j -> aloneSections.add(j.section()));
        for (String sec : aloneSections) {
            batches.add(jobs.stream().filter(j -> j.section().equals(sec)).toList());
        }
        for (List<Job> batch : batches) {
            say("\n>>> Windows: " + batch.stream().map(j -> j.section() + " " + j.window()).collect(Collectors.joining(", ")));
            Map<String, Thread> threads = new LinkedHashMap<>();
            for (int slot = 0; slot < batch.size(); slot++) {
                Job j = batch.get(slot);
                int s = slot;
                String k = key(j.section(), j.window());
                Util.beat(k);
                threads.put(k, Util.startThread(k, () -> runWindow(j.section(), j.window(), j.url(), s, results)));
                Util.sleep(2000);
            }
            Util.supervise(threads, k -> k, k -> "[" + k.replace('|', ' ') + "]",
                    k -> tag(k.split("\\|")[0], Integer.parseInt(k.split("\\|")[1])),
                    k -> results.put(k, RunFile.Result.of("FAILED", "window stopped responding (" + STUCK_MINUTES + " min)")));
            if (save != null) {
                save.run();                                    // progress saved after every batch
            }
        }
    }

    static List<Job> jobsOf(List<Geo> sections) {
        List<Job> jobs = new ArrayList<>();
        for (Geo s : sections) {
            for (int w = 1; w <= Math.min(2, s.links.size()); w++) {
                jobs.add(new Job(s.name, w, s.links.get(w - 1)));
            }
        }
        return jobs;
    }

    // ------------------------------ run file ------------------------------
    static void printTable(List<String> planned, Map<String, RunFile.Result> results) {
        say("\n  SECTION         WINDOW  STATUS      REASON");
        int bad = 0;
        for (String key : planned) {
            String[] sw = key.split("\\|", 2);
            RunFile.Result r = results.getOrDefault(key, RunFile.Result.of("NOT RUN", ""));
            if (!r.ok()) {
                bad++;
            }
            say(String.format("  %-15s %-7s %-11s %s", sw[0], sw.length > 1 ? sw[1] : "", r.status, r.reason == null ? "" : r.reason));
        }
        say("\n  " + (planned.size() - bad) + " OK, " + bad + " not OK" + (bad > 0 ? "  ->  " + LAUNCHER + " --rerun-failed" : ""));
    }

    /** PIA -> US New York (or check your own VPN is in the US). Returns the VPN or null. */
    static Vpn.Pia connectUs() {
        if (USE_PIA) {
            Vpn.piaPreflight();
            Vpn.Pia vpn = new Vpn.Pia(PIA_GEO.copy());
            if (!vpn.connect()) {
                throw new Util.Abort("Can't continue - " + vpn.reason);
            }
            return vpn;
        }
        Map<String, Object> info = Vpn.ipInfo();
        say("IP location: " + Vpn.ipText(info));
        if (!"US".equals(Vpn.country(info))) {
            throw new Util.Abort("Not a US IP - connect your VPN to the US first.");
        }
        return null;
    }

    // ------------------------------- sheet -------------------------------
    /** One tab per section (window 1 report, then window 2) + Rates tab. */
    static Path buildSheet(Map<String, RunFile.Result> results, LocalDateTime when) {
        LinkedHashMap<String, List<Path>> tabs = new LinkedHashMap<>();
        for (Geo s : SECTIONS) {
            List<Path> files = new ArrayList<>();
            for (int w = 1; w <= 2; w++) {
                RunFile.Result r = results.get(key(s.name, w));
                if (r != null) {
                    r.csv.forEach(p -> files.add(Path.of(p)));
                }
            }
            tabs.put(s.name, files);
        }
        String name = "US_" + when.format(DateTimeFormatter.ofPattern("dd-MM-yy")) + " " + Util.slotName(when);
        try {
            Path out = Sheets.writeTabs(OUT_DIR, name, tabs, false, MsnSectionsRunner::addRatesTab);
            say(out == null ? "\nNo section reports to put in a sheet." : "\nSheet -> " + out);
            return out;
        } catch (IOException e) {
            say("\n! could not save the sheet: " + e.getMessage());
            return null;
        }
    }

    // ------------------------------- Rates tab -------------------------------
    // Java version of the "Rates automation" Office Script: every section tab's rate summary
    // tables (a lone size row like '300x250' followed by creative/cpm rows) are copied under that
    // section's yellow label in the Rates tab - one block of rows per report (url ... next url),
    // each size in its own column group (Creative, Cpm, Creative, Cpm, Label) - pushing the labels
    // below down instead of overwriting them. The copied rows are then HIDDEN (not deleted) on the
    // section tab, so it's clear what has been picked up.
    static final Map<String, Integer> RATES_SIZE_COL = Map.of("300X250", 0, "300X600", 5, "970X250", 10, "728X90", 15);
    static final Map<String, String> RATES_LABEL_OVERRIDES = Map.of("games", "Gaming");   // tab name -> label
    private static final Pattern RATES_SIZE = Pattern.compile("\\d{2,3}X\\d{2,3}");

    /** One report's rate tables: size -> rows of 4 values (creative, cpm, creative, cpm; null = empty). */
    private record RatesBlock(Map<String, List<Object[]>> sizes, List<int[]> sourceRows) {
        RatesBlock() {
            this(new LinkedHashMap<>(), new ArrayList<>());
        }

        int rowsNeeded() {
            return sizes.entrySet().stream().filter(e -> RATES_SIZE_COL.containsKey(e.getKey()))
                    .mapToInt(e -> e.getValue().size()).max().orElse(0);
        }
    }

    /** Rates tab: size headers in row 1, yellow section labels, each with its sections' rate rows under it. */
    static void addRatesTab(Sheets.Book book) {
        // 1. read the rate tables of every section tab (hides the copied rows there)
        LinkedHashMap<String, List<RatesBlock>> byLabel = new LinkedHashMap<>();
        List<String> report = new ArrayList<>();
        for (Sheet src : book.wb) {
            String label = ratesLabel(src.getSheetName());
            Set<String> skipped = new LinkedHashSet<>();
            List<RatesBlock> blocks = readRatesBlocks(src, skipped);
            byLabel.computeIfAbsent(label, k -> new ArrayList<>()).addAll(blocks);
            report.add(label + " " + blocks.size() + (skipped.isEmpty() ? "" : " (skipped sizes " + skipped + ")"));
        }

        // 2. write the template, putting each label's rows right under it (labels below move down)
        Sheet ws = book.sheet("Rates");
        for (String[] h : RATES_HEADERS) {
            cell(ws, h[0] + "1").setCellValue(h[1]);
            cell(ws, h[0] + "1").setCellStyle(book.style("rates-header", true, false, null, null, null));
        }
        int shift = 0;
        int lastUsed = 0;
        for (Map.Entry<String, Integer> e : RATES_ROWS.entrySet()) {
            int r = e.getValue() - 1 + shift;
            ratesLabelRow(book, ws, r, e.getKey());
            int written = writeRatesBlocks(ws, r + 1, byLabel.remove(e.getKey()));
            shift += written;
            lastUsed = r + written;
        }
        // a section with no label in the template: new block 2 blank rows below, label on its first row
        for (Map.Entry<String, List<RatesBlock>> e : byLabel.entrySet()) {
            if (e.getValue().isEmpty()) {
                continue;
            }
            int r = lastUsed + 3;
            ratesLabelRow(book, ws, r, e.getKey());
            lastUsed = r + Math.max(1, writeRatesBlocks(ws, r, e.getValue())) - 1;
        }
        say("Rates tab (rate blocks copied): " + String.join(", ", report));
    }

    static String ratesLabel(String tab) {
        String t = tab.strip();
        String o = RATES_LABEL_OVERRIDES.get(t.toLowerCase());
        return o != null ? o : t.isEmpty() ? t : Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }

    private static void ratesLabelRow(Sheets.Book book, Sheet ws, int row, String label) {
        for (String col : RATES_LABEL_COLS) {
            Cell c = cell(ws, col + (row + 1));
            c.setCellValue(label);
            c.setCellStyle(book.style("rates-label", true, false, "0000FF", null, "FFFF00"));
        }
    }

    /** All rate blocks of one section tab; the rows of each copied block are hidden on that tab. */
    static List<RatesBlock> readRatesBlocks(Sheet src, Set<String> skipped) {
        List<RatesBlock> out = new ArrayList<>();
        RatesBlock cur = new RatesBlock();
        int last = src.getLastRowNum();
        int r = 0;
        while (r <= last) {
            String a = ratesText(src, r, 0);
            if (a.toLowerCase().startsWith("url")) {                 // next report starts
                ratesFlush(src, cur, out, skipped);
                cur = new RatesBlock();
                r++;
            } else if (!a.isEmpty() && RATES_SIZE.matcher(ratesSize(a)).matches() && ratesText(src, r, 1).isEmpty()) {
                String size = ratesSize(a);
                int start = r++;
                while (r <= last && !ratesText(src, r, 0).isEmpty()) {
                    Object[] v = {ratesValue(src, r, 0), ratesValue(src, r, 1), ratesValue(src, r, 2), ratesValue(src, r, 3)};
                    if (Arrays.stream(v).anyMatch(x -> x != null)) {
                        cur.sizes().computeIfAbsent(size, k -> new ArrayList<>()).add(v);
                    }
                    r++;
                }
                cur.sourceRows().add(new int[] {start, r - 1});
            } else {
                r++;
            }
        }
        ratesFlush(src, cur, out, skipped);
        return out;
    }

    private static void ratesFlush(Sheet src, RatesBlock b, List<RatesBlock> out, Set<String> skipped) {
        b.sizes().keySet().stream().filter(s -> !RATES_SIZE_COL.containsKey(s)).forEach(skipped::add);
        if (b.rowsNeeded() == 0) {
            return;
        }
        out.add(b);
        for (int[] range : b.sourceRows()) {
            for (int i = range[0]; i <= range[1]; i++) {
                Row row = src.getRow(i) != null ? src.getRow(i) : src.createRow(i);
                row.setZeroHeight(true);
            }
        }
    }

    /** Writes the blocks one under the other from `row`; returns how many rows were used. */
    private static int writeRatesBlocks(Sheet ws, int row, List<RatesBlock> blocks) {
        int start = row;
        for (RatesBlock b : blocks == null ? List.<RatesBlock>of() : blocks) {
            for (Map.Entry<String, List<Object[]>> e : b.sizes().entrySet()) {
                Integer col = RATES_SIZE_COL.get(e.getKey());
                if (col == null) {
                    continue;
                }
                for (int i = 0; i < e.getValue().size(); i++) {
                    Object[] v = e.getValue().get(i);
                    for (int k = 0; k < 4; k++) {
                        if (v[k] == null) {
                            continue;
                        }
                        Cell c = cell(ws, new CellReference(row + i, col + k).formatAsString());
                        if (v[k] instanceof Double d) {
                            c.setCellValue(d);
                        } else {
                            c.setCellValue(v[k].toString());
                        }
                    }
                }
            }
            row += b.rowsNeeded();
        }
        return row - start;
    }

    private static String ratesSize(String s) {
        return s.replaceAll("\\s+", "").toUpperCase();
    }

    private static String ratesText(Sheet ws, int r, int c) {
        Object v = ratesValue(ws, r, c);
        return v == null ? "" : v.toString().strip();
    }

    private static Object ratesValue(Sheet ws, int r, int c) {
        Row row = ws.getRow(r);
        Cell cell = row == null ? null : row.getCell(c);
        if (cell == null) {
            return null;
        }
        return switch (cell.getCellType()) {
            case NUMERIC -> cell.getNumericCellValue();
            case STRING -> cell.getStringCellValue().isBlank() ? null : cell.getStringCellValue().strip();
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            default -> null;
        };
    }

    private static Cell cell(Sheet ws, String ref) {
        CellReference cr = new CellReference(ref);
        Row row = ws.getRow(cr.getRow());
        if (row == null) {
            row = ws.createRow(cr.getRow());
        }
        Cell c = row.getCell(cr.getCol());
        return c != null ? c : row.createCell(cr.getCol());
    }

    /** --sheet-only: rebuild from today's saved section CSVs (newest per section + window, from `since`). */
    static Map<String, RunFile.Result> resultsFromToday(LocalDateTime since, LocalDateTime[] first) throws IOException {
        LocalDate today = LocalDate.now();
        Map<String, RunFile.Result> res = new LinkedHashMap<>();
        for (Geo s : SECTIONS) {
            Path folder = OUT_DIR.resolve(Util.safeName(s.name));
            List<Path> csvs = AdRefreshRunner.listSorted(folder, "", ".csv").stream()
                    .sorted((a, b) -> AdRefreshRunner.mtime(a).compareTo(AdRefreshRunner.mtime(b))).toList();
            for (Path path : csvs) {
                LocalDateTime when = AdRefreshRunner.mtime(path);
                Matcher m = LINK_RE.matcher(path.getFileName().toString());
                if (when.toLocalDate().equals(today) && m.find() && (since == null || !when.isBefore(since))) {
                    RunFile.Result r = RunFile.Result.of("OK", "");
                    r.csv = new ArrayList<>(List.of(path.toString()));
                    res.put(key(s.name, Integer.parseInt(m.group(1))), r);
                    first[0] = first[0] == null || when.isBefore(first[0]) ? when : first[0];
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
        SECTIONS = Json.readGeos(SECTIONS_FILE);
        List<String> args = new ArrayList<>(Arrays.asList(argv));
        Set<String> knownOptions = Set.of("--sheet-only", "--merge", "--since", "--rerun-failed", "--only");
        List<String> unknown = args.stream().filter(a -> a.startsWith("--") && !knownOptions.contains(a)).toList();
        if (!unknown.isEmpty()) {                                // a typo must not start a full run
            say("Unknown option: " + String.join(" ", unknown) + "   (see the top of MsnSectionsRunner.java for the options)");
            return;
        }
        args.replaceAll(a -> a.equals("--merge") ? "--sheet-only" : a);

        if (args.contains("--sheet-only")) {
            LocalDateTime since = null;
            int i = args.indexOf("--since");
            if (i >= 0 && i + 1 < args.size()) {
                since = Util.parseSince(args.get(i + 1));
                say("Only reports saved from " + since.format(DateTimeFormatter.ofPattern("HH:mm")) + " today");
            }
            LocalDateTime[] first = {null};
            Map<String, RunFile.Result> res = resultsFromToday(since, first);
            say("Reports found: " + res.size() + "  ->  " + res.keySet().stream().sorted()
                    .map(k -> k.replace('|', ' ')).collect(Collectors.joining(", ")));
            buildSheet(res, first[0] != null ? first[0] : LocalDateTime.now());
            return;
        }

        Util.mkdirs(Path.of(LOG_DIR));
        LocalDateTime now = LocalDateTime.now();
        Path runFile;
        LocalDateTime started;
        List<String> planned;
        Map<String, RunFile.Result> results;
        List<Job> todo;
        boolean rerun = args.contains("--rerun-failed");

        if (rerun) {
            int i = args.indexOf("--rerun-failed");
            List<Path> files = AdRefreshRunner.listSorted(Path.of(LOG_DIR), "sections_run_", ".json");
            runFile = i + 1 < args.size() && args.get(i + 1).endsWith(".json") ? Path.of(args.get(i + 1))
                    : (files.isEmpty() ? null : files.get(files.size() - 1));
            if (runFile == null || !Files.exists(runFile)) {
                say("No sections run found to rerun.");
                return;
            }
            RunFile rf = RunFile.load(runFile);
            started = rf.startedAt();
            planned = rf.planned;
            results = Collections.synchronizedMap(new LinkedHashMap<>(rf.results));
            Map<String, Geo> byName = new LinkedHashMap<>();
            SECTIONS.forEach(s -> byName.put(s.name, s));
            todo = new ArrayList<>();
            for (String k : planned) {
                String[] sw = k.split("\\|", 2);
                int w = Integer.parseInt(sw[1]);
                RunFile.Result r = results.get(k);
                if (r == null || !r.ok()) {
                    Geo s = byName.get(sw[0]);
                    String url = s != null && s.links.size() >= w ? s.links.get(w - 1) : (r != null ? r.url : "");
                    if (url != null && !url.isEmpty()) {
                        todo.add(new Job(sw[0], w, url));
                    }
                }
            }
            Path log = Path.of(LOG_DIR, "sections_rerun_" + now.format(Util.STAMP) + ".log");
            Util.startRunLog(log);
            say("Run file: " + runFile + "   (started " + started.format(DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm")) + ")");
            if (todo.isEmpty()) {
                printTable(planned, results);
                say("\nNothing to rerun - every window of that run is OK.");
                return;
            }
            say("Re-running " + todo.size() + " window(s): " + todo.stream().map(j -> j.section() + " " + j.window())
                    .collect(Collectors.joining(", ")));
            say("Run log:  " + log.toAbsolutePath());
        } else {
            Set<String> only = null;
            int i = args.indexOf("--only");
            if (i >= 0 && i + 1 < args.size()) {
                only = Arrays.stream(args.get(i + 1).split(",")).map(s -> s.strip().toLowerCase()).collect(Collectors.toSet());
            }
            Set<String> o = only;
            List<Geo> sections = SECTIONS.stream()
                    .filter(s -> o == null ? s.isEnabled() : o.contains(s.name.toLowerCase())).toList();
            started = now;
            Path log = Path.of(LOG_DIR, "sections_run_" + started.format(Util.STAMP) + ".log");
            runFile = Path.of(LOG_DIR, "sections_run_" + started.format(Util.STAMP) + ".json");
            Util.startRunLog(log);
            say("Sections: " + sections.stream().map(s -> s.name).collect(Collectors.joining(", ")));
            say("Run log:  " + log.toAbsolutePath());
            todo = jobsOf(sections);
            planned = todo.stream().map(j -> key(j.section(), j.window())).collect(Collectors.toList());
            results = Collections.synchronizedMap(new LinkedHashMap<>());
        }

        Path rf = runFile;
        LocalDateTime st = started;
        List<String> pl = planned;
        Runnable save = () -> RunFile.save(rf, st, pl, results);
        save.run();
        Vpn.Pia[] vpn = {null};
        Runnable wrapUp = () -> {
            if (vpn[0] != null) {
                vpn[0].disconnect();
            }
            save.run();
            if (rerun) {
                Map<String, RunFile.Result> ok = new LinkedHashMap<>();
                synchronized (results) {
                    results.forEach((k, v) -> {
                        if (v.ok()) {
                            ok.put(k, v);
                        }
                    });
                }
                buildSheet(ok, st);
            } else {
                buildSheet(results, st);
            }
            printTable(pl, results);
        };
        Util.onCtrlC(wrapUp);
        try {
            vpn[0] = connectUs();
            runJobs(todo, results, save);
        } catch (Util.Abort a) {
            if (vpn[0] != null) {
                vpn[0].disconnect();
            }
            throw a;
        }
        if (Util.claimWrapUp()) {
            wrapUp.run();
        }
    }
}
