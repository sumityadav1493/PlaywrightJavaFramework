package com.qa.sumit.msn;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * One geo (or section) from the config/*.json files. JSON keys use snake_case
 * (pia_region, accept_countries, vpn_app) - the same names as the Python dicts.
 */
public class Geo {
    public String name = "";
    public String country = "";
    public Boolean enabled;                         // missing = enabled
    public List<String> links = new ArrayList<>();  // Copilot run / sections
    public String article = "";                     // MSN geos run
    public String piaRegion;                        // exact PIA server name (optional)
    public List<String> acceptCountries = new ArrayList<>();
    public String vpn;                              // "app" = connect a VPN app by hand
    public String vpnApp;                           // e.g. "CyberGhost"
    public String note;                             // free text, ignored by the code

    public boolean isEnabled() {
        return enabled == null || enabled;
    }

    public boolean byHand() {
        return "app".equals(vpn);
    }

    /** IP countries accepted for this geo: its own country plus "accept_countries". */
    public Set<String> okCountries() {
        Set<String> s = new LinkedHashSet<>();
        s.add(country == null ? "" : country);
        if (acceptCountries != null) {
            s.addAll(acceptCountries);
        }
        return s;
    }

    public Geo copy() {
        Geo g = new Geo();
        g.name = name;
        g.country = country;
        g.enabled = enabled;
        g.links = links == null ? new ArrayList<>() : new ArrayList<>(links);
        g.article = article;
        g.piaRegion = piaRegion;
        g.acceptCountries = acceptCountries == null ? new ArrayList<>() : new ArrayList<>(acceptCountries);
        g.vpn = vpn;
        g.vpnApp = vpnApp;
        g.note = note;
        return g;
    }

    public static Geo named(String name, String country) {
        Geo g = new Geo();
        g.name = name;
        g.country = country == null ? "" : country;
        return g;
    }
}
