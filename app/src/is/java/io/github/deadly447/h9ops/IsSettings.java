package io.github.deadly447.h9ops;

import android.text.InputType;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import io.github.deadly447.h9ops.is.AprsIsClient;
import io.github.deadly447.h9ops.aprs.BeaconText;

/** Settings pages for APRS-IS, the APRS-IS parts of Beacon, and the online map (H9 OPS IS only). */
final class IsSettings {
    private IsSettings() {}

    static List<SettingsPages.Section> sections(IsLink l) {
        List<SettingsPages.Section> out = new ArrayList<>();
        out.add(SettingsPages.section("APRS-IS", () -> isSummary(l), (a, box) -> isPage(a, box, l)));
        return out;
    }

    private static String isSummary(IsLink l) {
        if (!l.on()) return "Off";
        String f = l.footer();
        f = f.endsWith("RX ONLY") ? "Connected, RX only" : f.endsWith(" ON") ? "Connected, sending"
                : f.endsWith("CONNECTING") ? "Connecting" : "Off";
        return f + " · " + l.rangeKm() + " km" + (l.filterExtra().isEmpty() ? "" : " + filter");
    }

    /** The Beacon line in Settings (first part). */
    static String beaconSummary(Beacon b) {
        IsLink l = IsLink.get();
        String via = b.via().equals("rf") ? "radio" : b.via().equals("both") ? "radio + APRS-IS" : "APRS-IS";
        if (l == null || !l.beaconOn()) return "By hand · " + via;
        String m = l.fixedPosition() ? "every " + l.beaconMinutes() + " min"
                : l.beaconMode().equals("drive") ? "smart, driving" : l.beaconMode().equals("foot") ? "smart, on foot"
                : "every " + l.beaconMinutes() + " min";
        return "Automatic, " + m + " · " + via;
    }

    static String mapSummary(MainActivity a) {
        OnlineMap om = OnlineMap.get(a);
        String src = om.sourceId().equals("usgs") ? "USGS Topo" : om.sourceId().equals("custom") ? "own tiles" : "OpenStreetMap";
        return om.on() ? src : src + " (off)";
    }

    private static Supplier<String> isPage(MainActivity a, LinearLayout box, IsLink l) {
        String st = l.statusLine();
        box.addView(SettingsPages.heading(a, "CONNECTION"));
        box.addView(a.label(st == null ? "Off." : st));
        CheckBox on = check(a, "Connect to APRS-IS: stations, weather and messages around you from the internet, "
                + "next to what the radio hears (marked APRS-IS)", l.on());
        box.addView(on);
        box.addView(a.label("Server (host or host:port)"));
        boolean defPort = l.port() == AprsIsClient.DEFAULT_PORT;
        EditText server = a.edit(l.host() + (defPort ? "" : ":" + l.port()), AprsIsClient.DEFAULT_HOST);
        server.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        box.addView(server);

        box.addView(a.label("While APRS-IS or the automatic beacon is on, it keeps running with the app closed and "
                + "after the phone restarts, with an \"APRS-IS\" notification (Turn off is there too)."));
        android.os.PowerManager pm = (android.os.PowerManager) a.getSystemService(android.content.Context.POWER_SERVICE);
        if (pm != null && !pm.isIgnoringBatteryOptimizations(a.getPackageName())) {
            SettingsPages.fullButton(a, box, "Let it run in the background (battery: unrestricted)…", v -> {
                try {
                    a.startActivity(new android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:" + a.getPackageName())));
                } catch (RuntimeException e) {
                    a.toast("Open the phone's Settings → Apps → H9 OPS IS → Battery and choose Unrestricted");
                }
            });
        }

        box.addView(SettingsPages.heading(a, "WHAT TO SHOW"));
        box.addView(a.label("Range around you, km (1 to 500)"));
        EditText range = a.edit(String.valueOf(l.rangeKm()), String.valueOf(IsLink.DEFAULT_RANGE_KM));
        range.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(range);
        box.addView(a.label("More to show (APRS-IS filter, added to the range)"));
        EditText extra = a.edit(l.filterExtra(), "b/N0CALL* t/w");
        extra.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(extra);
        box.addView(SettingsPages.whatsThis(a, "Examples: b/N0CALL* buddies, p/K7 callsigns starting K7, t/w all "
                + "weather, g/BLN* bulletins, a/38/-110/37/-108 an area box. Leave empty for just the range. The range "
                + "is centred on your fixed position, else the phone's location, else where the map was last showing."));
        SettingsPages.fullButton(a, box, "Filter guide (aprs-is.net)…",
                v -> a.openLink("https://www.aprs-is.net/javAPRSFilter.aspx"));
        CheckBox heard = check(a, "Tell me when my own radio packets show up on APRS-IS (which iGate heard me, and via "
                + "which digipeater)", l.heardAlerts());
        box.addView(heard);

        box.addView(SettingsPages.heading(a, "SENDING"));
        CheckBox send = check(a, "Send to APRS-IS too: my messages, acknowledgements, objects, bulletins and shared "
                + "positions also go to APRS-IS", l.send());
        box.addView(send);
        TextView warn = a.label("Anything sent to APRS-IS is public: it shows on sites like aprs.fi for anyone to see "
                + "and keep, and can't be taken back. Sending also needs \"Keep my messages off the internet\" "
                + "(Settings → Station) turned off, and works only with your own callsign.");
        warn.setTextColor(Ui.accent);
        box.addView(warn);
        box.addView(a.label("Passcode (leave empty: worked out from your callsign)"));
        int pc = l.passcodeSetting();
        EditText pass = a.edit(pc >= 0 ? String.valueOf(pc) : "", "automatic");
        pass.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(pass);

        return () -> {
            String host = server.getText().toString().trim();
            int port = AprsIsClient.DEFAULT_PORT;
            if (host.isEmpty()) host = AprsIsClient.DEFAULT_HOST;
            int colon = host.lastIndexOf(':');
            if (colon > 0) {
                try {
                    port = Integer.parseInt(host.substring(colon + 1));
                } catch (NumberFormatException e) {
                    return "Server: the port after : must be a number";
                }
                host = host.substring(0, colon);
            }
            if (port < 1 || port > 65535 || !host.matches("[A-Za-z0-9.-]+")) return "Server isn't valid";
            int km = num(range, -1);
            if (km < 1 || km > 500) return "Range: 1 to 500 km";
            String ferr = AprsIsClient.checkFilter(extra.getText().toString());
            if (ferr != null) return "Filter: " + ferr;
            String p = pass.getText().toString().trim();
            int passcode = p.isEmpty() ? -2 : num(pass, -3);
            if (passcode < -2 || passcode > 32767) return "Passcode: a number 0 to 32767, or empty";
            l.prefs.edit()
                    .putBoolean("on", on.isChecked())
                    .putString("host", host.toLowerCase(Locale.US))
                    .putInt("port", port)
                    .putInt("range_km", km)
                    .putString("filter_extra", extra.getText().toString().trim().replaceAll("\\s+", " "))
                    .putBoolean("heard_alerts", heard.isChecked())
                    .putBoolean("send", send.isChecked())
                    .putInt("passcode", passcode)
                    .apply();
            l.apply();
            return null;
        };
    }

    /** H9 OPS IS's part of Settings → Beacon: where beacons go, and the automatic beacon. */
    static Supplier<String> beaconPage(MainActivity a, LinearLayout box, IsLink l, Beacon b) {
        box.addView(SettingsPages.heading(a, "SEND OVER"));
        android.widget.RadioGroup via = new android.widget.RadioGroup(a);
        String[][] vias = {{"rf", "The radio (no internet needed)"}, {"is", "APRS-IS (internet, public on aprs.fi)"},
                {"both", "Both"}};
        for (int i = 0; i < vias.length; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(a);
            rb.setId(3000 + i);
            rb.setText(vias[i][1]);
            via.addView(rb);
            if (vias[i][0].equals(b.via())) via.check(rb.getId());
        }
        if (via.getCheckedRadioButtonId() == -1) via.check(3001);
        box.addView(via);
        box.addView(SettingsPages.whatsThis(a, "For the automatic beacon. Send beacon now asks each time when both "
                + "are possible. Over the radio the beacon uses your path (Settings → Station), with NOGATE when "
                + "\"Keep my messages off the internet\" is on. To APRS-IS it needs your passcode, and that setting off."));

        box.addView(SettingsPages.heading(a, "AUTOMATIC"));
        CheckBox auto = check(a, "Automatic position beacon", l.beaconOn());
        box.addView(auto);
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
        box.addView(a.label("Every how many minutes (at least " + BeaconText.MIN_MINUTES + "; also the most often "
                + "for a fixed position)"));
        EditText minutes = a.edit(String.valueOf(l.beaconMinutes()), "30");
        minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(minutes);

        return () -> {
            int every = num(minutes, -1);
            if (every < BeaconText.MIN_MINUTES || every > 1440) return "Every " + BeaconText.MIN_MINUTES + " to 1440 minutes";
            l.prefs.edit()
                    .putString("beacon_via", vias[Math.max(0, via.getCheckedRadioButtonId() - 3000)][0])
                    .putBoolean("beacon", auto.isChecked())
                    .putString("beacon_mode", modes[Math.max(0, mode.getCheckedRadioButtonId() - 2000)][0])
                    .putInt("beacon_min", every)
                    .apply();
            l.apply();
            return null;
        };
    }

    static Supplier<String> mapPage(MainActivity a, LinearLayout box) {
        OnlineMap om = OnlineMap.get(a);
        box.addView(SettingsPages.heading(a, "ONLINE MAP"));
        box.addView(a.label("The main map, with your offline map underneath wherever there's no online tile. The "
                + "globe button on the map turns it off and on."));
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
        box.addView(SettingsPages.whatsThis(a, "Tiles you've looked at stay on the phone and keep working without the "
                + "internet. When the space is full the oldest go first."));
        SettingsPages.fullButton(a, box, "Clear the online map tiles", v -> {
            new Thread(() -> om.cache.clear()).start();
            a.toast("Online map tiles cleared");
        });

        return () -> {
            String srcId = choices[Math.max(0, srcGroup.getCheckedRadioButtonId() - 1000)][0];
            String tmpl = custom.getText().toString().trim();
            if (srcId.equals("custom") && !OnlineMap.validTemplate(tmpl))
                return "Own tile server: an http(s) address with {z}, {x} and {y} in it";
            int mb = num(cacheMb, -1);
            if (mb < 10 || mb > 5000) return "Tiles kept: 10 to 5000 MB";
            boolean mapChanged = !srcId.equals(om.sourceId()) || !tmpl.equals(om.custom()) || dark.isChecked() != om.dark();
            om.prefs.edit().putString("source", srcId).putString("custom", tmpl).putBoolean("dark", dark.isChecked())
                    .putInt("cache_mb", mb).apply();
            new Thread(() -> om.cache.setMaxBytes(mb * 1024L * 1024L)).start();   // may delete files: off the main thread
            if (mapChanged) a.reloadMap();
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
}
