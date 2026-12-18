package io.github.deadly447.h9ops;

import android.app.AlertDialog;
import android.text.InputType;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.Locale;
import java.util.function.Supplier;

/** Settings → Beacon (both apps), and Send beacon now from the ⋮ menu. */
final class BeaconPage {
    private BeaconPage() {}

    static SettingsPages.Section section(MainActivity a) {
        Beacon b = Beacon.get(a);
        return SettingsPages.section("Beacon", b::summary, (act, box) -> build(act, box, b));
    }

    static Supplier<String> build(MainActivity a, LinearLayout box, Beacon b) {
        box.addView(SettingsPages.heading(a, "SEND NOW"));
        SettingsPages.fullButton(a, box, "Send beacon now (saved settings)", v -> sendNow(a));
        box.addView(a.label(Flavor.hasAprsIs()
                ? "Your position for everyone: over the radio, to APRS-IS, or both."
                : "Your position for everyone who hears the radio, once, when you tap it. Any iGate that hears it "
                + "can put it on the internet (aprs.fi) unless NOGATE is on (Settings → Station)."));

        Supplier<String> flavorSave = Flavor.beaconSettings(a, box, b);   // H9 OPS IS: where to, automatic

        box.addView(SettingsPages.heading(a, "WHAT IT SAYS"));
        box.addView(a.label("Symbol (table and code, e.g. /[ person, /> car, /- house)"));
        EditText sym = a.edit(b.symbol(), "/[");
        sym.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(sym);
        box.addView(a.label("Comment"));
        EditText comment = a.edit(b.comment(), "H9 OPS");
        box.addView(comment);
        box.addView(a.label("Rounding: 0 exact, 1 ≈ 200 m, 2 ≈ 2 km, 3 ≈ 20 km, 4 ≈ 110 km"));
        EditText amb = a.edit(String.valueOf(b.ambiguity()), "0");
        amb.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(amb);
        CheckBox cse = check(a, "Include course and speed (only when not rounded)", b.courseSpeed());
        box.addView(cse);
        CheckBox alt = check(a, "Include altitude (only when not rounded)", b.altitude());
        box.addView(alt);

        box.addView(SettingsPages.heading(a, "FIXED POSITION"));
        CheckBox fixed = check(a, "Use a fixed position instead of the GPS (a home station, or no GPS)", b.fixedPosition());
        box.addView(fixed);
        box.addView(a.label("Latitude, longitude (decimal degrees, e.g. 37.871, -109.342)"));
        double fla = b.fixedLat(), flo = b.fixedLon();
        EditText fixedAt = a.edit(Double.isNaN(fla) || Double.isNaN(flo) ? ""
                : String.format(Locale.US, "%.5f, %.5f", fla, flo), "37.871, -109.342");
        fixedAt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(fixedAt);

        return () -> {
            int a2 = num(amb, -1);
            if (a2 < 0 || a2 > 4) return "Rounding: 0 to 4";
            String s = sym.getText().toString();
            if (s.length() != 2 || s.charAt(0) < 0x21 || s.charAt(0) > 0x7E || s.charAt(1) < 0x21 || s.charAt(1) > 0x7E)
                return "Symbol: two characters, e.g. /[";
            float flat = Float.NaN, flon = Float.NaN;
            String fa = fixedAt.getText().toString().trim();
            if (!fa.isEmpty()) {
                String[] ll = fa.split("[,\\s]+");
                try {
                    if (ll.length != 2) throw new NumberFormatException();
                    flat = Float.parseFloat(ll[0]);
                    flon = Float.parseFloat(ll[1]);
                } catch (NumberFormatException e) {
                    return "Fixed position: latitude, longitude in decimal degrees";
                }
                if (Math.abs(flat) > 90 || Math.abs(flon) > 180) return "Fixed position: out of range";
            }
            if (fixed.isChecked() && Float.isNaN(flat)) return "Fixed position: enter latitude, longitude";
            b.prefs.edit()
                    .putString("beacon_sym", s)
                    .putString("beacon_comment", comment.getText().toString())
                    .putInt("beacon_amb", a2)
                    .putBoolean("beacon_cse", cse.isChecked())
                    .putBoolean("beacon_alt", alt.isChecked())
                    .putBoolean("fixed_pos", fixed.isChecked())
                    .putFloat("fixed_lat", flat)
                    .putFloat("fixed_lon", flon)
                    .apply();
            return flavorSave == null ? null : flavorSave.get();
        };
    }

    /** ⋮ → Send beacon now: over the radio, to APRS-IS, or both (asks when more than one can go). */
    static void sendNow(MainActivity a) {
        Beacon b = Beacon.get(a);
        boolean rf = b.canRf(), is = b.canIs();
        if (!rf && !is) {
            a.toast(Repo.get(a).myCall() == null ? "Set your callsign in Settings → Station first"
                    : Flavor.hasAprsIs() ? "Connect the radio, or log in to APRS-IS with your passcode (Settings → APRS-IS)"
                    : "Connect the radio first");
            return;
        }
        if (rf && is) {
            new AlertDialog.Builder(a).setTitle("Send beacon now")
                    .setItems(new String[]{"Over the radio", "To APRS-IS", "Both"}, (d, w) -> go(a, b, w != 1, w != 0))
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        go(a, b, rf, is);
    }

    private static void go(MainActivity a, Beacon b, boolean rf, boolean is) {
        if (b.fixedPosition()) b.sendNow(rf, is, a::toast);
        else a.withLocation(() -> b.sendNow(rf, is, a::toast));
    }

    private static CheckBox check(MainActivity a, String text, boolean on) {
        CheckBox c = new CheckBox(a);
        c.setText(text);
        c.setChecked(on);
        return c;
    }

    private static int num(EditText e, int bad) {
        try {
            return Integer.parseInt(e.getText().toString().trim());
        } catch (NumberFormatException x) {
            return bad;
        }
    }
}
