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

    static Repo.Transmitter transmitter(Repo repo, Repo.Transmitter radio) { return radio; }

    static String status(Repo repo) { return null; }

    /** Extra settings: none. */
    static java.util.function.Supplier<String> settings(MainActivity a, LinearLayout box) { return null; }
}
