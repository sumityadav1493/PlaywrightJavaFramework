package com.qa.sumit.msn;

import com.microsoft.playwright.Download;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.WaitUntilState;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.qa.sumit.msn.Settings.*;

/** Helpers shared by the three runners (what msn_geos/msn_sections import from ad_refresh_runner as "base"). */
public final class Util {
    private Util() {}

    /** Stops the program with a message (Python: raise SystemExit). */
    public static final class Abort extends RuntimeException {
        public Abort(String message) {
            super(message);
        }
    }

    public static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    public static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    // ======================= output (thread-safe, copied into the run log) =======================
    private static final Object PRINT_LOCK = new Object();
    private static Writer runLog;

    /** Everything printed with say() from now on also goes into this file (Python: Tee). */
    public static void startRunLog(Path file) {
        synchronized (PRINT_LOCK) {
            try {
                Files.createDirectories(file.toAbsolutePath().getParent());
                runLog = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                System.err.println("could not open the run log " + file + ": " + e.getMessage());
            }
        }
    }

    public static void say() {
        say("", "\n");
    }

    public static void say(String msg) {
        say(msg, "\n");
    }

    public static void say(String msg, String end) {
        synchronized (PRINT_LOCK) {
            System.out.print(msg + end);
            System.out.flush();
            if (runLog != null) {
                try {
                    runLog.write(msg + end);
                    runLog.flush();
                } catch (IOException ignored) {
                    // the console still has it
                }
            }
        }
    }

    public static String stackTrace(Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }

    /** "TypeName: first line of the message" (Python: f"{type(e).__name__}: {first line}"). */
    public static String shortError(Throwable e) {
        String msg = e.getMessage() == null ? "" : e.getMessage().strip();
        String first = msg.isEmpty() ? "" : msg.lines().findFirst().orElse("");
        return e.getClass().getSimpleName() + ": " + first;
    }

    public static String firstLine(Throwable e) {
        String msg = e.getMessage() == null ? e.toString() : e.getMessage().strip();
        return msg.lines().findFirst().orElse(msg);
    }

    // ======================= program start / Ctrl+C =======================
    private static final AtomicBoolean WRAPPED_UP = new AtomicBoolean();

    @FunctionalInterface
    public interface Body {
        void run() throws Exception;
    }

    /** Runs a main body: Abort -> message + exit code 1; always exits the JVM at the end. */
    public static void main(Body body) {
        int code = 0;
        try {
            body.run();
        } catch (Abort a) {
            WRAPPED_UP.set(true);
            say("\n" + a.getMessage());
            code = 1;
        } catch (Exception e) {
            WRAPPED_UP.set(true);
            say("\n! " + shortError(e) + "\n" + stackTrace(e));
            code = 1;
        }
        WRAPPED_UP.set(true);
        System.exit(code);
    }

    /**
     * Ctrl+C: Java has no KeyboardInterrupt, so a shutdown hook builds the sheet / status table
     * from what finished (same as the Python "except KeyboardInterrupt").
     */
    public static void onCtrlC(Runnable wrapUp) {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (WRAPPED_UP.compareAndSet(false, true)) {
                say("\n\nStopped (Ctrl+C). Building the sheet from what finished...");
                try {
                    wrapUp.run();
                } catch (Exception e) {
                    say("  ! " + shortError(e));
                }
            }
        }, "ctrl-c"));
    }

    /** True the first time it is called: the normal end of a run. The Ctrl+C hook then does nothing. */
    public static boolean claimWrapUp() {
        return WRAPPED_UP.compareAndSet(false, true);
    }

    // ======================= small helpers =======================
    public static String safeName(String text) {
        String s = text.replaceAll("[^A-Za-z0-9]+", "_").replaceAll("^_+|_+$", "");
        return s.length() > 80 ? s.substring(0, 80) : s;
    }

    public static String hostOf(String url) {
        if (url == null) {
            return "";
        }
        String[] parts = url.split("/", -1);
        return parts.length > 2 ? parts[2] : "";
    }

    public static String slotName(LocalDateTime when) {
        return when.getHour() < EVENING_FROM_HOUR ? "Noon" : "Evening";
    }

    public static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Waits on the page (lets Playwright deliver events); plain sleep if the page is gone. */
    public static void pause(Page page, long ms) {
        try {
            page.waitForTimeout(ms);
        } catch (Exception e) {
            sleep(ms);
        }
    }

    public static void mkdirs(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void writeText(Path file, String text) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            say("  ! could not write " + file + ": " + e.getMessage());
        }
    }

    /** "18:01", "6:01pm", "18.01" -> today at that time (for --since). */
    public static LocalDateTime parseSince(String text) {
        String t = text.strip().toLowerCase().replace(".", ":");
        boolean pm = t.endsWith("pm");
        boolean am = t.endsWith("am");
        t = t.replaceAll("[apm]+$", "").strip();
        String[] hm = t.split(":", 2);
        int h = Integer.parseInt(hm[0].strip());
        int mi = hm.length > 1 && !hm[1].isBlank() ? Integer.parseInt(hm[1].strip()) : 0;
        if (pm && h < 12) {
            h += 12;
        }
        if (am && h == 12) {
            h = 0;
        }
        return LocalDateTime.now().withHour(h).withMinute(mi).withSecond(0).withNano(0);
    }

    // ======================= external programs =======================
    public record ProcResult(String out, String err, int code) {}

    /** Runs a program and returns its output (stdout/stderr go through temp files, so it can't hang). */
    public static ProcResult run(int timeoutSeconds, List<String> cmd) {
        File out = null;
        File err = null;
        try {
            out = File.createTempFile("msn-run", ".out");
            err = File.createTempFile("msn-run", ".err");
            Process p = new ProcessBuilder(cmd).redirectOutput(out).redirectError(err).start();
            int code;
            if (p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                code = p.exitValue();
            } else {
                p.destroyForcibly();
                code = 1;
            }
            return new ProcResult(Files.readString(out.toPath(), StandardCharsets.UTF_8).strip(),
                    Files.readString(err.toPath(), StandardCharsets.UTF_8).strip(), code);
        } catch (Exception e) {
            return new ProcResult("", e.getMessage() == null ? e.toString() : e.getMessage(), 1);
        } finally {
            if (out != null) {
                out.delete();
            }
            if (err != null) {
                err.delete();
            }
        }
    }

    public static void beep() {
        ProcResult r = run(10, List.of("powershell", "-NoProfile", "-Command",
                "1..3 | ForEach-Object { [console]::beep(1000,300) }"));
        if (r.code() != 0) {
            say("\u0007", "");
        }
    }

    /**
     * True if S was typed in the terminal. Java can't read a single key press like Python's
     * msvcrt, so type S and press Enter.
     */
    public static boolean skipKeyPressed() {
        boolean hit = false;
        try {
            while (System.in.available() > 0) {
                int c = System.in.read();
                if (c == 's' || c == 'S') {
                    hit = true;
                }
            }
        } catch (IOException ignored) {
            // no console
        }
        return hit;
    }

    /** Closes the Chrome window(s) of one stuck link (found by the tag in its command line). */
    public static void killLinkBrowser(String tag) {
        run(60, List.of("powershell", "-NoProfile", "-Command",
                "Get-CimInstance Win32_Process | Where-Object { $_.ProcessId -ne $PID -and $_.CommandLine -like '*"
                        + tag + "*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }"));
    }

    // ======================= built-in Tampermonkey scripts =======================
    private static final Map<String, String> RESOURCES = new ConcurrentHashMap<>();

    public static String resource(String name) {
        return RESOURCES.computeIfAbsent(name, n -> {
            try (InputStream in = Util.class.getResourceAsStream("/msn/" + n)) {
                if (in == null) {
                    throw new IllegalStateException("missing resource msn/" + n);
                }
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /** (1) "V12.4 MSN : trap reqs for banners"  (2) "MSN Ads Auto-Refresh", each wrapped like Tampermonkey runs it. */
    public static List<String> buildInitScripts() {
        String wrapper = resource("wrapper.js");
        String refresh = resource("refresh.js").replace("__REFRESH_MS__", String.valueOf(AD_REFRESH_SECONDS * 1000));
        return List.of(wrapper.replace("__CODE__", resource("trap.js")), wrapper.replace("__CODE__", refresh));
    }

    // ======================= page helpers =======================
    public static Object js(Page page, String expr) {
        try {
            return page.evaluate(expr);
        } catch (Exception e) {
            return null;
        }
    }

    public static int jsInt(Page page, String expr) {
        Object o = js(page, expr);
        return o instanceof Number n ? n.intValue() : 0;
    }

    /** Clicks a spot with nothing clickable (no link/ad/button/iframe). Returns {x, y} or null. */
    public static int[] clickEmptySpace(Page page) {
        Object spot = js(page, resource("empty_spot.js"));
        if (!(spot instanceof List<?> l) || l.size() < 2
                || !(l.get(0) instanceof Number x) || !(l.get(1) instanceof Number y)) {
            return null;
        }
        try {
            page.mouse().click(x.doubleValue(), y.doubleValue());
        } catch (Exception ignored) {
            // page busy - next time
        }
        return new int[] {x.intValue(), y.intValue()};
    }

    /** If a click navigated away, go back. */
    public static void stayOnSite(Page page, String host, String label) {
        try {
            if (!hostOf(page.url()).equals(host)) {
                String u = page.url();
                say("    " + label + "(navigated away to " + u.substring(0, Math.min(60, u.length())) + " - going back)");
                page.goBack(new Page.GoBackOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(30000));
            }
        } catch (Exception ignored) {
            // keep going
        }
    }

    // Backup only (the id is used first): "I Accept" wording in the geos' languages.
    // Matched against the WHOLE button text, so "Reject All" / "Manage Preferences" never match.
    private static final List<String> CONSENT_ACCEPT_TEXTS = List.of(
            "I Accept", "Accept", "Accept all", "Accept All", "I agree", "Agree", "Allow all",
            "J'accepte", "Accepter", "Tout accepter",
            "동의", "동의함", "동의합니다", "모두 동의",
            "同意する", "同意", "すべて同意する",
            "أوافق", "موافق", "قبول", "قبول الكل",
            "אני מסכים", "אני מסכימה", "מסכים", "אישור", "קבל הכל");
    private static final Pattern CONSENT_RE = Pattern.compile(
            "^\\s*(" + CONSENT_ACCEPT_TEXTS.stream().map(Util::regexEscape).collect(Collectors.joining("|"))
                    + ")\\s*[.!]?\\s*$", Pattern.CASE_INSENSITIVE);
    /** MSN's consent pop-up (CMP): the accept button's id is the same in every language. */
    private static final String CONSENT_ACCEPT_SELECTOR = "#cmp-accept-btn-handler";

    // Playwright sends the pattern to the browser as a JS regex, so no \Q..\E quoting
    private static String regexEscape(String s) {
        return s.replaceAll("[.*+?^${}()|\\[\\]\\\\]", "\\\\$0");
    }

    /** Clicks the privacy pop-up's accept button if it is showing. Returns true if clicked. */
    public static boolean acceptConsent(Page page) {
        List<Frame> frames;
        try {
            frames = page.frames();
        } catch (Exception e) {
            return false;
        }
        for (Frame frame : frames) {
            String url = frame.url() == null ? "" : frame.url();
            if (frame.parentFrame() != null && !url.contains("msn.com")) {
                continue;                                 // never inside ad frames
            }
            for (int way = 0; way < 2; way++) {
                try {
                    Locator buttons = way == 0
                            ? frame.locator(CONSENT_ACCEPT_SELECTOR)
                            : frame.getByRole(AriaRole.BUTTON, new Frame.GetByRoleOptions().setName(CONSENT_RE));
                    int n = Math.min(buttons.count(), 3);
                    for (int i = 0; i < n; i++) {
                        Locator b = buttons.nth(i);
                        if (b.isVisible()) {
                            b.click(new Locator.ClickOptions().setTimeout(3000));
                            return true;
                        }
                    }
                } catch (Exception ignored) {
                    // try the next way / frame
                }
            }
        }
        return false;
    }

    /**
     * Keeps a page "active": clicks empty space every CLICK_EVERY_MS and scrolls between the top
     * of the page and MAX_SCROLL_PX (the ad area), back and forth. Call step() in a loop.
     */
    public static final class Activity {
        private final Page page;
        private final String host;
        private final String label;
        private long lastClick = 0;
        private boolean goingDown = true;
        private int lastY = -1;
        private int stuck = 0;
        private int mouseX = VIEWPORT_W / 2;
        private int mouseY = VIEWPORT_H / 2;

        public Activity(Page page, String host, String label) {
            this.page = page;
            this.host = host;
            this.label = label;
        }

        public void step() {
            if (System.currentTimeMillis() - lastClick >= CLICK_EVERY_MS) {
                int[] spot = clickEmptySpace(page);
                if (spot != null) {
                    mouseX = spot[0];
                    mouseY = spot[1];
                }
                lastClick = System.currentTimeMillis();
                stayOnSite(page, host, label);
            }
            int y = jsInt(page, "window.scrollY");
            if (goingDown && (y >= MAX_SCROLL_PX - 5 || stuck >= 4)) {
                goingDown = false;
                stuck = 0;
            } else if (!goingDown && y <= 5) {
                goingDown = true;
            }
            int target = goingDown ? Math.min(y + SCROLL_STEP, MAX_SCROLL_PX) : Math.max(y - SCROLL_STEP, 0);
            try {
                page.mouse().move(mouseX, mouseY);
                page.mouse().wheel(0, target - y);
            } catch (Exception ignored) {
                // page busy - next step
            }
            if (goingDown) {
                stuck = y == lastY ? stuck + 1 : 0;
            }
            lastY = y;
            pause(page, SCROLL_PAUSE_MS);
        }
    }

    public record WaitResult(boolean ok, double secs) {}

    /** Geos / sections runners: scroll + click empty space until `target` v3 responses arrived. */
    public static WaitResult waitV3(Page page, AtomicInteger v3, int target, int maxWaitSeconds,
                                    String label, String beatKey, AtomicBoolean consentDone) {
        long start = System.currentTimeMillis();
        int shown = -1;
        Activity activity = new Activity(page, hostOf(page.url()), label);
        while (System.currentTimeMillis() - start < maxWaitSeconds * 1000L) {
            beat(beatKey);
            int n = v3.get();
            if (n != shown && (n % 5 == 0 || n >= target)) {
                shown = n;
                say("    " + label + "v3 ad responses " + Math.min(n, target) + "/" + target);
            }
            if (n >= target) {
                return new WaitResult(true, (System.currentTimeMillis() - start) / 1000.0);
            }
            if (AUTO_ACCEPT_CONSENT && !consentDone.get()
                    && System.currentTimeMillis() - start <= CONSENT_WATCH_SECONDS * 1000L
                    && acceptConsent(page)) {
                consentDone.set(true);
                say("    " + label + "privacy pop-up: clicked 'I Accept'");
            }
            activity.step();
        }
        return new WaitResult(false, (System.currentTimeMillis() - start) / 1000.0);
    }

    /** Clicks the script's Download button, saves CSV + JSON, then clicks Clear. */
    public static List<Path> downloadReport(Page page, Path outDir, String name, int linkNo, String label) {
        if (!Boolean.TRUE.equals(js(page, "!!document.getElementById('downloadBtnAffMns')"))) {
            say("    " + label + "! Download button not found (script UI not loaded) - report skipped");
            return List.of();
        }
        List<Download> got = new CopyOnWriteArrayList<>();
        Consumer<Download> handler = got::add;
        page.onDownload(handler);
        js(page, "document.getElementById('downloadBtnAffMns').click()");
        for (int i = 0; i < 40 && got.size() < 2; i++) {     // wait up to ~20 s for CSV + JSON
            pause(page, 500);
        }
        page.offDownload(handler);

        List<Path> saved = new ArrayList<>();
        mkdirs(outDir);
        for (Download d : got) {
            // name + link number in the file name, so parallel windows never overwrite each other
            Path path = outDir.resolve(safeName(name) + "-link" + linkNo + "-" + d.suggestedFilename());
            try {
                d.saveAs(path);
                saved.add(path);
                say("    " + label + "report saved -> " + path);
            } catch (Exception e) {
                say("    " + label + "! could not save " + d.suggestedFilename() + ": " + firstLine(e));
            }
        }
        if (!saved.isEmpty()) {
            js(page, "document.getElementById('clearBtnAffMns').click()");
        } else {
            say("    " + label + "! No report downloaded (maybe no v3 requests were captured)");
        }
        return saved;
    }

    // ======================= watchdog =======================
    private static final Map<String, Long> BEATS = new ConcurrentHashMap<>();

    /** "This window is alive" - called often by every window. */
    public static void beat(String key) {
        BEATS.put(key, System.currentTimeMillis());
    }

    /**
     * Waits for the window threads; a window silent for STUCK_MINUTES is closed (by its tag),
     * then onStuck is called for it.
     */
    public static <K> void supervise(Map<K, Thread> threads, Function<K, String> beatKey,
                                     Function<K, String> label, Function<K, String> tag, Consumer<K> onStuck) {
        Set<K> givenUp = new HashSet<>();
        while (threads.entrySet().stream().anyMatch(e -> !givenUp.contains(e.getKey()) && e.getValue().isAlive())) {
            for (Map.Entry<K, Thread> e : threads.entrySet()) {
                if (!givenUp.contains(e.getKey())) {
                    join(e.getValue(), 500);
                }
            }
            for (Map.Entry<K, Thread> e : threads.entrySet()) {
                K k = e.getKey();
                Thread t = e.getValue();
                if (givenUp.contains(k) || !t.isAlive()) {
                    continue;
                }
                long now = System.currentTimeMillis();
                long idle = now - BEATS.getOrDefault(beatKey.apply(k), now);
                if (idle > STUCK_MINUTES * 60_000L) {
                    say("\n  " + label.apply(k) + " ! no response for " + STUCK_MINUTES
                            + " min - closing that window and moving on");
                    killLinkBrowser(tag.apply(k));
                    join(t, 30_000);                      // let it finish its log + status if it can
                    if (t.isAlive()) {
                        givenUp.add(k);
                    }
                    onStuck.accept(k);
                }
            }
        }
    }

    private static void join(Thread t, long ms) {
        try {
            t.join(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Starts a daemon thread (a stuck window must never keep the program alive). */
    public static Thread startThread(String name, Runnable body) {
        Thread t = new Thread(body, name);
        t.setDaemon(true);
        t.start();
        return t;
    }
}
