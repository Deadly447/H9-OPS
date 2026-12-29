package io.github.deadly447.h9ops;

import android.content.Context;
import android.widget.LinearLayout;

/** H9 OPS IS: APRS-IS, run by {@link IsLink}. */
final class Flavor {
    private Flavor() {}

    /** APRS-IS brings many more stations than the radio hears: keep 2000 (each is a map marker). */
    static final int STATIONS = 2000;

    static void start(Repo repo, Context c) {
        io.github.deadly447.h9ops.aprs.StationStore.maxStations = STATIONS;
        io.github.deadly447.h9ops.aprs.Station.rfLabels = true;          // RF and APRS-IS side by side
        IsLink.start(repo, c);
    }

    /** The APRS-IS stream is steady: update the map every 1.5 s rather than after each burst. */
    static long mapPushMs() { return 1500; }

    static Repo.Transmitter transmitter(Repo repo, Repo.Transmitter radio) {
        IsLink l = IsLink.get();
        return l == null ? radio : l.transmitter(radio);
    }

    static String menuItem() { return null; }                 // Send beacon now is in both apps' menus

    static void menuAction(MainActivity a) { }

    /**
     * Ack messages an iGate brings from the internet over the radio, when our packets may be
     * gated (NOGATE off): the iGate carries the ack back to the sender.
     */
    static boolean ackInternet(Repo repo) { return !repo.rfOnly(); }

    // ---- beacon: over the radio and/or to APRS-IS, by hand or automatic ----
    /** The beacon settings have always been in the APRS-IS file here: keep them. */
    static String beaconPrefs() { return "aprs_is"; }

    static boolean hasAprsIs() { return true; }

    static boolean canBeaconIs(Repo repo) {
        IsLink l = IsLink.get();
        return l != null && l.canBeacon();
    }

    static boolean sendBeaconIs(Repo repo, byte[] frame) {
        IsLink l = IsLink.get();
        return l != null && l.sendToIs(frame);
    }

    static String beaconSummary(Beacon b) { return IsSettings.beaconSummary(b); }

    static java.util.function.Supplier<String> beaconSettings(MainActivity a, LinearLayout box, Beacon b) {
        IsLink l = IsLink.get();
        return l == null ? null : IsSettings.beaconPage(a, box, l, b);
    }

    /** A packet the radio heard: on to APRS-IS if the iGate is on. */
    static void heardRf(io.github.deadly447.h9ops.aprs.AprsPacket p, byte[] ax25) {
        IsLink l = IsLink.get();
        if (l != null) l.gate(p, ax25);
    }

    static String footer(Repo repo) {
        IsLink l = IsLink.get();
        return l == null ? "APRS-IS OFF" : l.footer();
    }

    static String status(Repo repo) {
        IsLink l = IsLink.get();
        return l == null ? null : l.statusLine();
    }

    static byte[] onlineTile(Context c, int z, int x, int y) { return OnlineMap.get(c).tile(z, x, y); }

    static String onlineMapJson(Context c) { return OnlineMap.get(c).json(); }

    static void setOnlineMap(Context c, boolean on) { OnlineMap.get(c).setOn(on); }

    /** aprs.fi and QRZ.com for a station (QRZ by the base callsign of whoever sent it). */
    static android.view.View stationLinks(MainActivity a, String name, String owner) {
        android.widget.LinearLayout row = new android.widget.LinearLayout(a);
        row.setPadding(a.dp(20), a.dp(4), a.dp(20), 0);
        String enc;
        try {
            enc = java.net.URLEncoder.encode(name, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return null;
        }
        row.addView(a.button("aprs.fi", v -> a.openLink("https://aprs.fi/info/a/" + enc)),
                new android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        String base = owner == null ? "" : owner.replaceAll("-.*$", "").toUpperCase(java.util.Locale.US);
        if (base.matches("[A-Z0-9]{1,3}[0-9][A-Z0-9]{0,3}[A-Z]")) {         // looks like a real callsign
            android.widget.LinearLayout.LayoutParams lp =
                    new android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.leftMargin = a.dp(8);
            row.addView(a.button("QRZ.com", v -> a.openLink("https://www.qrz.com/db/" + base)), lp);
        }
        return row;
    }

    static java.util.List<SettingsPages.Section> settingsSections(MainActivity a) {
        IsLink l = IsLink.get();
        return l == null ? java.util.Collections.emptyList() : IsSettings.sections(l);
    }

    static java.util.function.Supplier<String> mapSettings(MainActivity a, LinearLayout box) {
        return IsSettings.mapPage(a, box);
    }

    static String mapSummary(MainActivity a) { return IsSettings.mapSummary(a); }
}
