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

    static String menuItem() { return "Send beacon now"; }

    static void menuAction(MainActivity a) { IsSettings.beaconNow(a); }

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
