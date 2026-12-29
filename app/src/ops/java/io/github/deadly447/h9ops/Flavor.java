package io.github.deadly447.h9ops;

import android.content.Context;
import android.widget.LinearLayout;

/**
 * H9 OPS (the "ops" flavor): nothing extra. H9 OPS IS has its own Flavor in src/is that adds
 * APRS-IS; this app has no INTERNET permission and no network code.
 */
final class Flavor {
    private Flavor() {}

    static void start(Repo repo, Context c) { }

    /** How often new stations reach the map, at most. */
    static long mapPushMs() { return 400; }

    static Repo.Transmitter transmitter(Repo repo, Repo.Transmitter radio) { return radio; }

    /** A packet the radio heard (H9 OPS IS can pass it on to APRS-IS). */
    static void heardRf(io.github.deadly447.h9ops.aprs.AprsPacket p, byte[] ax25) { }

    static String status(Repo repo) { return null; }

    /** H9 OPS never acks messages an iGate brings from the internet: it isn't meant to be on it. */
    static boolean ackInternet(Repo repo) { return false; }

    // ---- beacon: H9 OPS sends one over the radio only, when you tap Send beacon now ----
    static String beaconPrefs() { return "beacon"; }

    static boolean hasAprsIs() { return false; }

    static boolean canBeaconIs(Repo repo) { return false; }

    static boolean sendBeaconIs(Repo repo, byte[] frame) { return false; }

    /** First part of the Beacon line in Settings; null: "By hand". */
    static String beaconSummary(Beacon b) { return null; }

    /** Extra parts of Settings → Beacon (H9 OPS IS: automatic, where to send); null: none. */
    static java.util.function.Supplier<String> beaconSettings(MainActivity a, LinearLayout box, Beacon b) { return null; }

    /** An extra ⋮ menu item (null: none) and what it does. */
    static String menuItem() { return null; }

    static void menuAction(MainActivity a) { }

    /** The first item of the bottom line; null = "NO INTERNET". */
    static String footer(Repo repo) { return null; }

    /** The online map: none (H9 OPS never goes online). */
    static byte[] onlineTile(Context c, int z, int x, int y) { return null; }

    static String onlineMapJson(Context c) { return null; }

    static void setOnlineMap(Context c, boolean on) { }

    /** Links on a station's details (H9 OPS: none; it has no internet). */
    static android.view.View stationLinks(MainActivity a, String name, String owner) { return null; }

    /** Extra settings pages: none. */
    static java.util.List<SettingsPages.Section> settingsSections(MainActivity a) {
        return java.util.Collections.emptyList();
    }

    /** Settings → Map: the online map part (none) and its summary. */
    static java.util.function.Supplier<String> mapSettings(MainActivity a, LinearLayout box) { return null; }

    static String mapSummary(MainActivity a) { return null; }
}
