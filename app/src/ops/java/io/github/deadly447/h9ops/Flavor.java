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

    static String status(Repo repo) { return null; }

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

    /** Extra settings: none. */
    static java.util.function.Supplier<String> settings(MainActivity a, LinearLayout box) { return null; }
}
