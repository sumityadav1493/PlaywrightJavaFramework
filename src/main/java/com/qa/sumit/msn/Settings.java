package com.qa.sumit.msn;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared settings (the CONFIG block of ad_refresh_runner.py).
 * Geo / section lists are NOT here - they are in the config/ folder (JSON), so you can edit
 * them without touching Java code.
 */
public final class Settings {
    private Settings() {}

    // ---------------- VPN ----------------
    public static final boolean USE_VPN = true;          // false = run without VPN
    /** "pia" = fully automatic through the PIA app (piactl).  "app" = you switch the VPN app by hand when it beeps. */
    public static final String VPN_MODE = "pia";
    public static final String PIACTL_EXE = "C:\\Program Files\\Private Internet Access\\piactl.exe";
    public static final int VPN_CONNECT_TIMEOUT = 90;    // seconds
    public static final int APP_WAIT_MINUTES = 10;       // app mode: skip a geo if not switched within this time

    // ---------------- Copilot run ----------------
    public static final int V3_CALLS_PER_LOAD = 24;      // reload after this many v3 ad responses (0 = use REFRESHES_PER_LOAD)
    public static final int REFRESHES_PER_LOAD = 4;      // only used when V3_CALLS_PER_LOAD = 0
    public static final int LOADS_PER_URL = 3;           // page loads per link
    public static final int AD_REFRESH_SECONDS = 10;     // refresh speed used by the auto-refresh script
    public static final int STUCK_MINUTES = 5;           // a window with no sign of life this long is closed
    public static final int MAX_WAIT_PER_LOAD = 300;     // seconds; reload anyway if the target isn't reached (TIMEOUT)
    public static final boolean DOWNLOAD_EVERY_LOAD = false;

    // ---------------- page activity ----------------
    public static final int MAX_SCROLL_PX = 1000;        // scroll between the top and this point (the ad area)
    public static final int SCROLL_STEP = 150;           // px per scroll step
    public static final long SCROLL_PAUSE_MS = 300;      // between steps
    public static final long CLICK_EVERY_MS = 2000;      // between clicks on empty space
    public static final boolean AUTO_ACCEPT_CONSENT = true;
    public static final int CONSENT_WATCH_SECONDS = 25;

    // ---------------- browser ----------------
    /** "chrome" = your installed Chrome; null = Playwright's Chromium (run the install command in the README first). */
    public static final String BROWSER_CHANNEL = "chrome";
    public static final boolean HEADLESS = false;
    public static final int VIEWPORT_W = 1366;
    public static final int VIEWPORT_H = 850;
    public static final boolean PARALLEL_LINKS = true;   // all links of a geo at the same time
    public static final int MAX_PARALLEL = 3;            // max windows at once
    public static final int WINDOW_OFFSET = 60;          // px each extra window is shifted

    // ---------------- output ----------------
    public static final String REPORT_DIR = "reports";
    public static final String LOG_DIR = "logs";
    public static final String RUN_DIR = "runs";
    public static final int EVENING_FROM_HOUR = 15;      // runs started before 3 PM = "Noon", from 3 PM = "Evening"

    /** Network codes coloured in the geos / sections sheets (same codes as the trap script). */
    public static final List<String> RED_CODES = List.of("78792240", "21804004266");
    public static final List<String> BLUE_CODES = List.of("42115163");

    public static final List<String> V3_PATTERNS = List.of(
            "ib.adnxs.com/ut/v3", "ib.msn.com/ut/v3", "msft-ssp.adnxs.com/ut/v3",
            "irtb.msn.com/ut/v3", "rtb1-ib.msn.com/ut/v3", "rtb2-ib.msn.com/ut/v3",
            "exp-zks1-ib.msn.com/ut/v3");

    /** PIA region per country (used when a geo has no "pia_region"): first PIA region starting with a hint wins. */
    public static final Map<String, List<String>> PIA_REGION_HINTS = new LinkedHashMap<>();
    static {
        String[][] hints = {
            {"US", "us-new-york", "us-east", "us-"}, {"CA", "ca-toronto", "ca-montreal", "ca-"},
            {"GB", "uk-london", "uk-"}, {"JP", "japan", "jp-"}, {"KR", "korea", "south-korea", "kr-"},
            {"ZA", "south-africa", "za-"}, {"SG", "singapore", "sg-"}, {"NZ", "new-zealand", "nz-"},
            {"IL", "israel", "il-"}, {"MY", "malaysia", "my-"}, {"SA", "saudi", "sa-"},
            {"AE", "united-arab-emirates", "uae", "ae-"}, {"AU", "au-sydney", "au-"},
            {"DE", "de-frankfurt", "de-berlin", "de-"}, {"FR", "france", "fr-"}, {"IT", "italy", "it-"},
            {"ES", "spain", "es-"}, {"NL", "netherlands", "nl-"}, {"SE", "sweden", "se-"},
            {"NO", "norway", "no-"}, {"DK", "denmark", "dk-"}, {"FI", "finland", "fi-"},
            {"IE", "ireland", "ie-"}, {"BE", "belgium", "be-"}, {"CH", "switzerland", "ch-"},
            {"AT", "austria", "at-"}, {"PL", "poland", "pl-"}, {"PT", "portugal", "pt-"},
            {"IN", "india", "in-"}, {"ID", "indonesia", "id-"}, {"TH", "thailand", "th-"},
            {"PH", "philippines", "ph-"}, {"VN", "vietnam", "vn-"}, {"HK", "hong-kong", "hk-"},
            {"TW", "taiwan", "tw-"}, {"BR", "brazil", "br-"}, {"MX", "mexico", "mx-"},
            {"AR", "argentina", "ar-"}, {"CL", "chile", "cl-"}, {"CO", "colombia", "co-"},
            {"TR", "turkey", "tr-"}, {"EG", "egypt", "eg-"}, {"NG", "nigeria", "ng-"},
            {"KE", "kenya", "ke-"}, {"QA", "qatar", "qa-"}, {"KW", "kuwait", "kw-"},
            // extra hints from msn_geos_runner.py
            {"GR", "greece", "gr-"}, {"HU", "hungary", "hu-"}, {"CZ", "czech", "cz-"}, {"RO", "romania", "ro-"},
            {"SK", "slovakia", "sk-"}, {"BG", "bulgaria", "bg-"}, {"HR", "croatia", "hr-"}, {"RS", "serbia", "rs-"},
            {"UA", "ukraine", "ua-"}, {"LU", "luxembourg", "lu-"}, {"IS", "iceland", "is-"}, {"EE", "estonia", "ee-"},
            {"LV", "latvia", "lv-"}, {"LT", "lithuania", "lt-"}, {"SI", "slovenia", "si-"}, {"PE", "peru", "pe-"},
            {"VE", "venezuela", "ve-"}, {"PK", "pakistan", "pk-"}, {"BD", "bangladesh", "bd-"},
            {"LK", "sri-lanka", "lk-"}, {"MA", "morocco", "ma-"}, {"DZ", "algeria", "dz-"},
            {"BH", "bahrain", "bh-"}, {"OM", "oman", "om-"}, {"JO", "jordan", "jo-"}, {"LB", "lebanon", "lb-"},
            {"CN", "china", "cn-"}, {"KZ", "kazakhstan", "kz-"}, {"CR", "costa-rica", "cr-"},
            {"PA", "panama", "pa-"}, {"UY", "uruguay", "uy-"}, {"EC", "ecuador", "ec-"},
        };
        for (String[] h : hints) {
            PIA_REGION_HINTS.putIfAbsent(h[0], List.of(h).subList(1, h.length));
        }
    }
}
