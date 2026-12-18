package io.github.deadly447.h9ops;

import android.graphics.Typeface;
import android.text.InputType;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;
import java.util.function.Supplier;

import io.github.deadly447.h9ops.is.AprsIsClient;
import io.github.deadly447.h9ops.is.IsBeacon;

/** Settings → APRS-IS (H9 OPS IS only). */
final class IsSettings {
    private IsSettings() {}

    static Supplier<String> add(MainActivity a, LinearLayout box, IsLink l) {
        TextView head = a.label("APRS-IS (INTERNET)");
        head.setTextColor(Ui.accent);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setPadding(0, a.dp(20), 0, a.dp(2));
        box.addView(head);
        String st = l.statusLine();
        box.addView(a.label(st == null ? "Off." : st));

        CheckBox on = check(a, "Connect to APRS-IS: stations, weather and messages around you from the internet, "
                + "next to what the radio hears (marked APRS-IS)", l.on());
        box.addView(on);
        box.addView(a.label("Server (host or host:port)"));
        boolean defPort = l.port() == AprsIsClient.DEFAULT_PORT;
        EditText server = a.edit(l.host() + (defPort ? "" : ":" + l.port()), AprsIsClient.DEFAULT_HOST);
        server.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        box.addView(server);
        box.addView(a.label("Range around the phone, km"));
        EditText range = a.edit(String.valueOf(l.rangeKm()), String.valueOf(IsLink.DEFAULT_RANGE_KM));
        range.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(range);
        box.addView(a.label("More to show (APRS-IS filter, added to the range): e.g. b/N0CALL* buddies, "
                + "p/K7 callsigns starting K7, t/w all weather, g/BLN* bulletins, a/38/-110/37/-108 an area box. "
                + "Leave empty for just the range."));
        EditText extra = a.edit(l.filterExtra(), "b/N0CALL* t/w");
        extra.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(extra);
        box.addView(a.button("Filter guide (aprs-is.net)…", v -> a.openLink("https://www.aprs-is.net/javAPRSFilter.aspx")));
        CheckBox heard = check(a, "Tell me when my own radio packets show up on APRS-IS (which iGate heard me, and via "
                + "which digipeater)", l.heardAlerts());
        box.addView(heard);

        CheckBox send = check(a, "Send to APRS-IS too: my messages, acknowledgements, objects, bulletins and shared "
                + "positions also go to APRS-IS", l.send());
        box.addView(send);
        TextView warn = a.label("Anything sent to APRS-IS is public: it shows on sites like aprs.fi for anyone to see "
                + "and keep, and can't be taken back. That's the opposite of keeping it local. Sending also needs "
                + "\"Keep my messages off the internet\" (above) turned off, and works only with your own callsign.");
        warn.setTextColor(Ui.accent);
        box.addView(warn);
        box.addView(a.label("Passcode (leave empty: worked out from your callsign)"));
        int pc = l.passcodeSetting();
        EditText pass = a.edit(pc >= 0 ? String.valueOf(pc) : "", "automatic");
        pass.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(pass);

        CheckBox beacon = check(a, "Position beacon to APRS-IS (public)", l.beaconOn());
        box.addView(beacon);
        box.addView(a.button("Send beacon now (saved settings)", v -> beaconNow(a)));
        android.widget.RadioGroup mode = new android.widget.RadioGroup(a);
        String[][] modes = {{"fixed", "Every N minutes"}, {"drive", "Smart: driving (more often when fast, at corners)"},
                {"foot", "Smart: on foot"}};
        for (int i = 0; i < modes.length; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(a);
            rb.setId(2000 + i);
            rb.setText(modes[i][1]);
            mode.addView(rb);
            if (modes[i][0].equals(l.beaconMode())) mode.check(rb.getId());
        }
        if (mode.getCheckedRadioButtonId() == -1) mode.check(2000);
        box.addView(mode);
        box.addView(a.label("Every how many minutes (at least " + IsBeacon.MIN_MINUTES + "; also the most often "
                + "for a fixed position)"));
        EditText minutes = a.edit(String.valueOf(l.beaconMinutes()), "30");
        minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(minutes);
        box.addView(a.label("Rounding: 0 exact, 1 ≈ 200 m, 2 ≈ 2 km, 3 ≈ 20 km, 4 ≈ 110 km"));
        EditText amb = a.edit(String.valueOf(l.beaconAmbiguity()), "0");
        amb.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(amb);
        box.addView(a.label("Symbol (table and code, e.g. /[ person, /> car, /- house)"));
        EditText sym = a.edit(l.beaconSymbol(), "/[");
        sym.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(sym);
        box.addView(a.label("Comment"));
        EditText comment = a.edit(l.beaconComment(), "H9 OPS IS");
        box.addView(comment);
        CheckBox cse = check(a, "Include course and speed (only when not rounded)", l.beaconCourseSpeed());
        box.addView(cse);
        CheckBox alt = check(a, "Include altitude (only when not rounded)", l.beaconAltitude());
        box.addView(alt);
        CheckBox fixed = check(a, "Use a fixed position instead of the GPS (a home station, or no GPS)", l.fixedPosition());
        box.addView(fixed);
        box.addView(a.label("Fixed position: latitude, longitude (decimal degrees, e.g. 37.871, -109.342)"));
        double fla = l.fixedLat(), flo = l.fixedLon();
        EditText fixedAt = a.edit(Double.isNaN(fla) || Double.isNaN(flo) ? ""
                : String.format(Locale.US, "%.5f, %.5f", fla, flo), "37.871, -109.342");
        fixedAt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(fixedAt);

        // ---- online map ----
        OnlineMap om = OnlineMap.get(a);
        TextView mhead = a.label("ONLINE MAP");
        mhead.setTextColor(Ui.accent);
        mhead.setTypeface(Typeface.DEFAULT_BOLD);
        mhead.setPadding(0, a.dp(20), 0, a.dp(2));
        box.addView(mhead);
        box.addView(a.label("The main map, with your offline map file underneath wherever there's no online "
                + "tile. Tiles you've looked at stay on the phone and keep working without the internet. The globe "
                + "button on the map turns it off and on."));
        android.widget.RadioGroup srcGroup = new android.widget.RadioGroup(a);
        String[][] choices = {{"osm", "OpenStreetMap (worldwide)"}, {"usgs", "USGS Topo (US only, public domain)"},
                {"custom", "My own tile server"}};
        for (int i = 0; i < choices.length; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(a);
            rb.setId(1000 + i);
            rb.setText(choices[i][1]);
            srcGroup.addView(rb);
            if (choices[i][0].equals(om.sourceId())) srcGroup.check(rb.getId());
        }
        if (srcGroup.getCheckedRadioButtonId() == -1) srcGroup.check(1000);
        box.addView(srcGroup);
        box.addView(a.label("Own tile server address, with {z} {x} {y}"));
        EditText custom = a.edit(om.custom(), "https://example.org/{z}/{x}/{y}.png");
        custom.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        box.addView(custom);
        CheckBox dark = check(a, "Dark online map (matches the app)", om.dark());
        box.addView(dark);
        box.addView(a.label("Tiles kept on the phone, MB (now " + (om.cache.size() / (1024 * 1024)) + " MB)"));
        EditText cacheMb = a.edit(String.valueOf(om.cacheMb()), String.valueOf(OnlineMap.DEFAULT_CACHE_MB));
        cacheMb.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(cacheMb);
        box.addView(a.button("Clear the online map tiles", v -> {
            new Thread(() -> om.cache.clear()).start();
            android.widget.Toast.makeText(a, "Online map tiles cleared", android.widget.Toast.LENGTH_SHORT).show();
        }));

        return () -> {
            String srcId = choices[Math.max(0, srcGroup.getCheckedRadioButtonId() - 1000)][0];
            String tmpl = custom.getText().toString().trim();
            if (srcId.equals("custom") && !OnlineMap.validTemplate(tmpl))
                return "Own tile server: an http(s) address with {z}, {x} and {y} in it";
            int mb = num(cacheMb, -1);
            if (mb < 10 || mb > 5000) return "Online map tiles: 10 to 5000 MB";
            boolean mapChanged = !srcId.equals(om.sourceId()) || !tmpl.equals(om.custom()) || dark.isChecked() != om.dark();
            om.prefs.edit().putString("source", srcId).putString("custom", tmpl).putBoolean("dark", dark.isChecked())
                    .putInt("cache_mb", mb).apply();
            new Thread(() -> om.cache.setMaxBytes(mb * 1024L * 1024L)).start();   // may delete files: off the main thread
            if (mapChanged) a.reloadMap();

            String host = server.getText().toString().trim();
            int port = AprsIsClient.DEFAULT_PORT;
            if (host.isEmpty()) host = AprsIsClient.DEFAULT_HOST;
            int colon = host.lastIndexOf(':');
            if (colon > 0) {
                try {
                    port = Integer.parseInt(host.substring(colon + 1));
                } catch (NumberFormatException e) {
                    return "APRS-IS server: the port after : must be a number";
                }
                host = host.substring(0, colon);
            }
            if (port < 1 || port > 65535 || !host.matches("[A-Za-z0-9.-]+")) return "APRS-IS server isn't valid";
            int km = num(range, -1);
            if (km < 1 || km > 500) return "APRS-IS range: 1 to 500 km";
            String p = pass.getText().toString().trim();
            int passcode = p.isEmpty() ? -2 : num(pass, -3);
            if (passcode < -2 || passcode > 32767) return "APRS-IS passcode: a number 0 to 32767, or empty";
            int every = num(minutes, -1);
            if (every < IsBeacon.MIN_MINUTES || every > 1440) return "Beacon: every " + IsBeacon.MIN_MINUTES + " to 1440 minutes";
            int a2 = num(amb, -1);
            if (a2 < 0 || a2 > 4) return "Beacon rounding: 0 to 4";
            String s = sym.getText().toString();
            if (s.length() != 2 || s.charAt(0) < 0x21 || s.charAt(0) > 0x7E || s.charAt(1) < 0x21 || s.charAt(1) > 0x7E)
                return "Beacon symbol: two characters, e.g. /[";
            String ferr = AprsIsClient.checkFilter(extra.getText().toString());
            if (ferr != null) return "APRS-IS filter: " + ferr;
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
            String bm = modes[Math.max(0, mode.getCheckedRadioButtonId() - 2000)][0];
            l.prefs.edit()
                    .putBoolean("on", on.isChecked())
                    .putString("host", host.toLowerCase(Locale.US))
                    .putInt("port", port)
                    .putInt("range_km", km)
                    .putBoolean("send", send.isChecked())
                    .putInt("passcode", passcode)
                    .putBoolean("beacon", beacon.isChecked())
                    .putInt("beacon_min", every)
                    .putInt("beacon_amb", a2)
                    .putString("beacon_sym", s)
                    .putString("beacon_comment", comment.getText().toString())
                    .putString("filter_extra", extra.getText().toString().trim().replaceAll("\\s+", " "))
                    .putBoolean("heard_alerts", heard.isChecked())
                    .putString("beacon_mode", bm)
                    .putBoolean("beacon_cse", cse.isChecked())
                    .putBoolean("beacon_alt", alt.isChecked())
                    .putBoolean("fixed_pos", fixed.isChecked())
                    .putFloat("fixed_lat", flat)
                    .putFloat("fixed_lon", flon)
                    .apply();
            l.apply();
            return null;
        };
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

    /** "Send beacon now": asks for location access when it needs a GPS fix, then sends to APRS-IS. */
    static void beaconNow(MainActivity a) {
        IsLink l = IsLink.get();
        if (l == null) {
            a.toast("APRS-IS isn't running");
            return;
        }
        if (l.fixedPosition()) l.beaconNow(a::toast);
        else a.withLocation(() -> l.beaconNow(a::toast));
    }
}
