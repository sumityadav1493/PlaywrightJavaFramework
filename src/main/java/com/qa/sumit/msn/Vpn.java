package com.qa.sumit.msn;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.qa.sumit.msn.Settings.*;
import static com.qa.sumit.msn.Util.say;
import static com.qa.sumit.msn.Util.sleep;

/** IP location check, "switch the VPN app by hand" mode and the PIA app (piactl). */
public final class Vpn {
    private Vpn() {}

    /** Why the last geo was skipped in app mode (goes into the run status file). */
    public static volatile String skipReason = "";

    // ======================= IP location =======================
    public static Map<String, Object> ipInfo() {
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
            HttpRequest req = HttpRequest.newBuilder(URI.create("https://ipinfo.io/json"))
                    .timeout(Duration.ofSeconds(15)).build();
            HttpResponse<String> r = client.send(req, HttpResponse.BodyHandlers.ofString());
            Map<String, Object> m = Json.GSON.fromJson(r.body(), Json.MAP);
            return m != null ? m : Map.of("error", "empty answer");
        } catch (Exception e) {
            return Map.of("error", String.valueOf(e.getMessage() != null ? e.getMessage() : e));
        }
    }

    public static String country(Map<String, Object> info) {
        Object c = info.get("country");
        return c == null ? "" : c.toString();
    }

    public static String ipText(Map<String, Object> d) {
        if (d.containsKey("error")) {
            return "(could not check IP: " + d.get("error") + ")";
        }
        return d.get("ip") + " - " + d.get("city") + ", " + d.get("region") + ", " + d.get("country");
    }

    // ======================= by hand (CyberGhost / PrivateVPN app) =======================
    /**
     * Asks once (with a beep), then notices the switch by itself. Type S + Enter to skip the geo;
     * it is also skipped after APP_WAIT_MINUTES.
     */
    public static boolean waitForAppGeo(Geo geo) {
        String app = geo.vpnApp != null ? geo.vpnApp : "PrivateVPN";
        say("\n### >>> In the " + app + " app, connect to " + geo.name + " <<<");
        say("    (continues by itself once your IP is in the right country - type S + Enter to skip this geo, "
                + "auto-skip after " + APP_WAIT_MINUTES + " min)");
        Util.beep();
        Util.skipKeyPressed();                       // forget keys typed earlier
        long deadline = System.currentTimeMillis() + APP_WAIT_MINUTES * 60_000L;
        String last = "";
        while (System.currentTimeMillis() < deadline) {
            Map<String, Object> info = ipInfo();
            String text = ipText(info);
            if (geo.okCountries().contains(country(info))) {
                say("    VPN OK - IP location: " + text);
                sleep(5000);                         // let the connection settle
                return true;
            }
            if (!text.equals(last)) {
                say("    waiting... current IP location: " + text);
                last = text;
            }
            for (int i = 0; i < 20; i++) {           // ~5 s, checking for S
                if (Util.skipKeyPressed()) {
                    say("    -> skipped " + geo.name + " (S pressed)");
                    skipReason = "skipped with S (last IP: " + (last.isEmpty() ? "unknown" : last) + ")";
                    return false;
                }
                sleep(250);
            }
        }
        say("    ! Not switched to " + geo.country + " within " + APP_WAIT_MINUTES + " min - skipping " + geo.name);
        skipReason = "no " + geo.country + " IP within " + APP_WAIT_MINUTES + " min (last IP: "
                + (last.isEmpty() ? "unknown" : last) + ")";
        return false;
    }

    // ======================= PIA =======================
    /**
     * Switches countries through the Private Internet Access app with piactl
     * (set region -> connect -> check IP country -> run -> disconnect). No admin needed.
     */
    public static final class Pia {
        private static List<String> regions;
        private final Geo geo;
        public String reason = "";

        public Pia(Geo geo) {
            this.geo = geo;
        }

        public static Util.ProcResult ctl(String... args) {
            List<String> cmd = new ArrayList<>();
            cmd.add(PIACTL_EXE);
            cmd.addAll(List.of(args));
            return Util.run(30, cmd);
        }

        /** PIA's region list. Right after PIA starts it can return only part of the list, so a short list is re-asked. */
        public static synchronized List<String> regions(boolean refresh) {
            if (regions == null || refresh || regions.size() < 20) {
                List<String> found = new ArrayList<>();
                for (int attempt = 0; attempt < 6; attempt++) {
                    found = ctl("get", "regions").out().lines().map(String::strip)
                            .filter(l -> !l.isEmpty()).collect(java.util.stream.Collectors.toList());
                    if (found.size() >= 20) {
                        break;
                    }
                    sleep(5000);
                }
                regions = found;
            }
            return regions;
        }

        public String region() {
            if (geo.piaRegion != null && !geo.piaRegion.isBlank()) {
                return geo.piaRegion;
            }
            for (boolean refresh : new boolean[] {false, true}) {   // not found -> ask PIA again
                List<String> list = regions(refresh).stream().filter(r -> !r.equals("auto")).toList();
                for (String hint : PIA_REGION_HINTS.getOrDefault(geo.country, List.of())) {
                    for (String r : list) {
                        if (r.equalsIgnoreCase(hint) || r.toLowerCase().startsWith(hint)) {
                            return r;
                        }
                    }
                }
            }
            return "";
        }

        public boolean connect() {
            String region = region();
            say("\n### Connecting VPN (PIA): " + geo.name + " -> region '" + (region.isEmpty() ? "?" : region) + "' ...");
            if (region.isEmpty()) {
                reason = "no PIA region found for country " + geo.country + " - add \"pia_region\": \"<name>\" "
                        + "to this geo in the config file (names: --pia-regions)";
                say("  ! " + reason + " - skipping this geo");
                return false;
            }
            ctl("disconnect");
            sleep(2000);
            Util.ProcResult set = ctl("set", "region", region);
            if (set.code() != 0) {
                reason = "PIA refused region '" + region + "': " + (set.err().isEmpty() ? set.out() : set.err());
                say("  ! " + reason + " - skipping this geo");
                return false;
            }
            ctl("connect");
            long deadline = System.currentTimeMillis() + VPN_CONNECT_TIMEOUT * 1000L;
            String state = "";
            boolean connected = false;
            while (System.currentTimeMillis() < deadline) {
                sleep(3000);
                state = ctl("get", "connectionstate").out();
                if (state.equals("Connected")) {
                    connected = true;
                    break;
                }
            }
            if (!connected) {
                reason = "PIA did not connect to '" + region + "' within " + VPN_CONNECT_TIMEOUT + "s (state: " + state + ")";
                say("  ! " + reason + " - skipping this geo");
                disconnect();
                return false;
            }
            Map<String, Object> info = Map.of();
            for (int i = 0; i < 4; i++) {            // give routing a moment, then check the IP
                sleep(3000);
                info = ipInfo();
                if (geo.okCountries().contains(country(info))) {
                    say("  VPN connected - IP location: " + ipText(info));
                    return true;
                }
            }
            reason = "PIA region '" + region + "' gave IP location " + ipText(info) + ", expected " + geo.country;
            say("  ! " + reason + " - skipping this geo");
            disconnect();
            return false;
        }

        public void disconnect() {
            say("### Disconnecting VPN: " + geo.name);
            ctl("disconnect");
            sleep(3000);
        }
    }

    public static void piaPreflight() {
        if (!new java.io.File(PIACTL_EXE).exists()) {
            throw new Util.Abort("Can't start - PIA command-line tool not found at " + PIACTL_EXE);
        }
        Util.ProcResult r = Pia.ctl("get", "connectionstate");
        if (r.code() != 0 || r.out().isEmpty()) {
            throw new Util.Abort("Can't start - the PIA app doesn't answer. Open Private Internet Access, make sure "
                    + "you're logged in, then run again. (" + (r.err().isEmpty() ? "no response" : r.err()) + ")");
        }
        say("PIA app ready (state: " + r.out() + ", " + Pia.regions(false).size() + " regions available)");
    }
}
