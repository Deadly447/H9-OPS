package io.github.deadly447.h9ops;

import android.content.Context;
import android.widget.LinearLayout;

/** H9 OPS IS: APRS-IS, run by {@link IsLink}. */
final class Flavor {
    private Flavor() {}

    static void start(Repo repo, Context c) { IsLink.start(repo, c); }

    static Repo.Transmitter transmitter(Repo repo, Repo.Transmitter radio) {
        IsLink l = IsLink.get();
        return l == null ? radio : l.transmitter(radio);
    }

    static String status(Repo repo) {
        IsLink l = IsLink.get();
        return l == null ? null : l.statusLine();
    }

    static java.util.function.Supplier<String> settings(MainActivity a, LinearLayout box) {
        IsLink l = IsLink.get();
        return l == null ? null : IsSettings.add(a, box, l);
    }
}
