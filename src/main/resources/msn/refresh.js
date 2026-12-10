// ==UserScript==
// @name         MSN Ads Auto-Refresh with Shadow DOM
// @namespace    http://tampermonkey.net/
// @version      1.1
// @description  Refresh MSN ads inside Shadow DOM every 10 seconds (QA use only)
// @author       QA
// @match        http://*/*
// @match        https://*/*
// @grant        none
// ==/UserScript==

(function () {
    'use strict';

    const REFRESH_INTERVAL = __REFRESH_MS__; // set from Python config

    // --- Helper: clone & replace a node ---
    function recreateNode(el) {
        if (!el || !el.parentNode) return;
        const clone = document.createElement(el.tagName.toLowerCase());
        for (let attr of el.attributes) {
            clone.setAttribute(attr.name, attr.value);
        }
        el.parentNode.replaceChild(clone, el);
        console.log("[MSN-QA] Refreshed:", el.tagName);
    }

    // --- Traverse ShadowRoots recursively ---
    function walkDOM(root) {
        if (!root) return [];
        let all = [];
        try {
            if (root.querySelectorAll) {
                all = Array.from(root.querySelectorAll("msft-native-ad, display-ads, views-native-ad"));
            }
            (root.querySelectorAll ? root.querySelectorAll("*") : []).forEach(el => {
                if (el.shadowRoot) {
                    all = all.concat(walkDOM(el.shadowRoot));
                }
            });
        } catch (e) {
            console.warn("[MSN-QA] Shadow traversal failed", e);
        }
        return all;
    }

    function refreshOnce() {
        try {
            let adHosts = walkDOM(document);

            adHosts.forEach(el => {
                recreateNode(el);
            });

            let iframeCount = 0;
            document.querySelectorAll("iframe").forEach(f => {
                if (f.closest("msft-native-ad, display-ads, views-native-ad")) return;
                const orig = f.getAttribute("data-orig-src") || f.src;
                if (!orig) return;
                f.setAttribute("data-orig-src", orig);
                const ts = "qaTs=" + Date.now();
                let newSrc = orig.includes("qaTs=")
                    ? orig.replace(/([?&])qaTs=\d+/, "$1" + ts)
                    : orig + (orig.includes("?") ? "&" : "?") + ts;
                f.src = newSrc;
                iframeCount++;
                console.log("[MSN-QA] Refreshed external iframe:", f);
            });

            // Added for the runner: count refresh cycles in the top window
            if (window === window.top && (adHosts.length + iframeCount) > 0) {
                window.__qaRefreshCycles = (window.__qaRefreshCycles || 0) + 1;
                console.log("[AD-REFRESH] cycle " + window.__qaRefreshCycles +
                    " (ads: " + adHosts.length + ", iframes: " + iframeCount + ")");
            }

        } catch (e) {
            console.error("[MSN-QA] refreshOnce failed", e);
        }
    }

    console.log("[MSN-QA] Auto-refreshing MSN ads every", REFRESH_INTERVAL / 1000, "sec");
    setInterval(refreshOnce, REFRESH_INTERVAL);
})();