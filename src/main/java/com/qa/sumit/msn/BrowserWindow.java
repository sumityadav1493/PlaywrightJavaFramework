package com.qa.sumit.msn;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static com.qa.sumit.msn.Settings.*;

/**
 * One Chrome window with its own browser + own storage (incognito-style), both Tampermonkey
 * scripts injected, and a v3 ad-response counter. Each thread opens its own window:
 * Playwright objects must stay on the thread that created them.
 */
public final class BrowserWindow implements AutoCloseable {
    private static final DateTimeFormatter HMS = DateTimeFormatter.ofPattern("HH:mm:ss");

    public final Playwright playwright;
    public final Browser browser;
    public final Page page;
    /** v3 ad responses since the last reset (set(0) before each page load). */
    public final AtomicInteger v3 = new AtomicInteger();
    /** Page console messages - written to logs/... when the window is done. */
    public final List<String> console = Collections.synchronizedList(new ArrayList<>());

    /**
     * @param slot       window number in its batch (shifts the window so you can see them all)
     * @param tag        put on the Chrome command line, lets the watchdog close a stuck window
     * @param alertLabel non-null = print page alerts with this label (Copilot run)
     */
    public BrowserWindow(int slot, String tag, String alertLabel) {
        playwright = Playwright.create();
        try {
            int off = slot * WINDOW_OFFSET;
            BrowserType.LaunchOptions launch = new BrowserType.LaunchOptions()
                    .setHeadless(HEADLESS)
                    .setArgs(List.of(   // keep timers/ads running even if the window isn't focused
                            "--disable-background-timer-throttling",
                            "--disable-renderer-backgrounding",
                            "--disable-backgrounding-occluded-windows",
                            "--window-position=" + off + "," + off,
                            "--ads-runner-link=" + tag));
            if (BROWSER_CHANNEL != null) {
                launch.setChannel(BROWSER_CHANNEL);
            }
            browser = playwright.chromium().launch(launch);
            BrowserContext context = browser.newContext(new Browser.NewContextOptions()
                    .setViewportSize(VIEWPORT_W, VIEWPORT_H)
                    .setAcceptDownloads(true));
            for (String script : Util.buildInitScripts()) {
                context.addInitScript(script);
            }
            page = context.newPage();

            page.onConsoleMessage(m -> console.add(LocalTime.now().format(HMS) + " [" + m.type() + "] " + m.text()));
            page.onResponse(r -> {
                String url = r.url();
                for (String pattern : V3_PATTERNS) {
                    if (url.contains(pattern)) {
                        v3.incrementAndGet();
                        break;
                    }
                }
            });
            page.onPopup(pop -> {                        // close tabs opened by clicks
                try {
                    pop.close();
                } catch (Exception ignored) {
                    // already gone
                }
            });
            page.onDialog(d -> {
                if (alertLabel != null) {
                    Util.say("    " + alertLabel + "page alert: " + d.message());
                }
                try {
                    d.accept();
                } catch (Exception ignored) {
                    // already closed
                }
            });
        } catch (RuntimeException e) {
            playwright.close();
            throw e;
        }
    }

    public String consoleText() {
        synchronized (console) {
            return String.join("\n", console);
        }
    }

    @Override
    public void close() {
        try {
            browser.close();
        } catch (Exception ignored) {
            // killed by the watchdog / already closed
        }
        try {
            playwright.close();
        } catch (Exception ignored) {
            // driver already gone
        }
    }
}
