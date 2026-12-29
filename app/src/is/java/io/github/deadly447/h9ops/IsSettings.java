package io.github.deadly447.h9ops;

import android.content.SharedPreferences;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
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
import io.github.deadly447.h9ops.aprs.SmartBeacon;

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
        f = f.endsWith("IGATE") ? l.send() ? "Connected, iGate, sending" : "Connected, iGate" : f.endsWith("RX ONLY") ? "Connected, RX only" : f.endsWith(" ON") ? "Connected, sending"
                : f.endsWith("CONNECTING") ? "Connecting" : "Off";
        return f + " · " + l.rangeKm() + " km" + (l.filterExtra().isEmpty() ? "" : " + filter");
    }

    /** The Beacon line in Settings (first part). */
    static String beaconSummary(Beacon b) {
        IsLink l = IsLink.get();
        String via = b.via().equals("rf") ? "radio" : b.via().equals("both") ? "radio + APRS-IS" : "APRS-IS";
        if (l == null || !l.beaconOn()) return "Automatic off · by hand";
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

    /** The APRS-IS Tier 2 server groups, by region; the last one is the user's own server. */
    static final String[][] REGIONS = {
            {"noam.aprs2.net", "North America"}, {"soam.aprs2.net", "South America"},
            {"euro.aprs2.net", "Europe and Africa"}, {"asia.aprs2.net", "Asia"},
            {"aunz.aprs2.net", "Australia and New Zealand"},
            {AprsIsClient.DEFAULT_HOST, "Anywhere (could be on the other side of the world)"},
            {"", "My own server"}};

    /** Which of {@link #REGIONS} a server address is. */
    static int regionOf(String host) {
        for (int i = 0; i < REGIONS.length - 1; i++) if (REGIONS[i][0].equalsIgnoreCase(host)) return i;
        return REGIONS.length - 1;
    }

    private static Supplier<String> isPage(MainActivity a, LinearLayout box, IsLink l) {
        String st = l.statusLine();
        box.addView(SettingsPages.heading(a, "CONNECTION"));
        box.addView(a.label(st == null ? "Off." : st));
        CheckBox on = check(a, "Connect to APRS-IS: stations, weather and messages around you from the internet, "
                + "next to what the radio hears (marked APRS-IS)", l.on());
        box.addView(on);
        box.addView(a.label("Server: pick where you are"));
        boolean defPort = l.port() == AprsIsClient.DEFAULT_PORT;
        android.widget.RadioGroup region = new android.widget.RadioGroup(a);
        for (int i = 0; i < REGIONS.length; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(a);
            rb.setId(5000 + i);
            rb.setText(REGIONS[i][1]);
            region.addView(rb);
        }
        final int own = REGIONS.length - 1, now0 = defPort ? regionOf(l.host()) : own;
        region.check(5000 + now0);
        box.addView(region);
        EditText server = a.edit(now0 == own ? l.host() + (defPort ? "" : ":" + l.port()) : "", "host or host:port");
        server.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        server.setVisibility(now0 == own ? View.VISIBLE : View.GONE);
        region.setOnCheckedChangeListener((g, id) -> server.setVisibility(id == 5000 + own ? View.VISIBLE : View.GONE));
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

        box.addView(SettingsPages.heading(a, "IGATE"));
        CheckBox gate = check(a, "iGate: pass on what my radio hears to APRS-IS", l.gateOn());
        box.addView(gate);
        TextView gwarn = a.label("Most useful where no other iGate hears your area. It publishes other people's packets, "
                + "your team's included: where they are and what they send, for anyone to see. Packets marked NOGATE "
                + "are left out.");
        gwarn.setTextColor(Ui.accent);
        box.addView(gwarn);
        box.addView(SettingsPages.whatsThis(a, "Every packet the radio hears goes on unchanged, with your callsign as "
                + "the iGate. Held back: packets marked NOGATE or RFONLY, packets that came from the internet, "
                + "questions to every station, your own packets repeated by a digipeater, and placeholder callsigns. "
                + "With \"Keep my messages off the internet\" on, messages to you are held back too. If the internet is "
                + "down, packets are skipped, not sent late.\n\nIs it working? The Log tab marks each packet "
                + "IGATED (sent to the server), HELD (kept back) or MISSED (no connection); tap one to see why. Sites "
                + "like aprs.fi show only the first copy of a packet. If another iGate got it in first, you see its "
                + "callsign and not yours, and that's normal. Pick your region under Server: a far-away server makes "
                + "you last more often.\n\nWhen to leave it off: it only goes one way, so messages from the internet "
                + "aren't transmitted by your radio. Where other iGates already hear the same stations it adds little, "
                + "and it can keep messages from reaching those stations."));
        gate.setOnCheckedChangeListener((c, now) -> {
            if (!now) return;
            new android.app.AlertDialog.Builder(a)
                    .setTitle("Publish what your radio hears?")
                    .setMessage("Every station your radio hears will show on public sites like aprs.fi, with your "
                            + "callsign as the iGate. That includes your team, unless their packets are marked NOGATE. "
                            + "It can't be taken back.")
                    .setPositiveButton("Turn on", null)
                    .setNegativeButton("Cancel", (d, w) -> gate.setChecked(false))
                    .setOnCancelListener(d -> gate.setChecked(false))
                    .show();
        });

        box.addView(SettingsPages.heading(a, "PASSCODE"));
        box.addView(a.label("Passcode (leave empty: worked out from your callsign)"));
        int pc = l.passcodeSetting();
        EditText pass = a.edit(pc >= 0 ? String.valueOf(pc) : "", "automatic");
        pass.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(pass);

        return () -> {
            int rg = Math.max(0, region.getCheckedRadioButtonId() - 5000);
            String host = rg == own ? server.getText().toString().trim() : REGIONS[rg][0];
            int port = AprsIsClient.DEFAULT_PORT;
            if (host.isEmpty()) return "Type your own server's address, or pick a region";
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
            if (gate.isChecked() && !on.isChecked()) return "The iGate needs \"Connect to APRS-IS\" on";
            if (gate.isChecked() && io.github.deadly447.h9ops.is.IGate.isPlaceholder(l.myCall()))
                return "The iGate needs your own callsign (Settings → Station)";
            l.prefs.edit()
                    .putBoolean("igate", gate.isChecked())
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
        box.addView(SettingsPages.heading(a, "AUTOMATIC BEACON"));
        android.widget.RadioGroup mode = new android.widget.RadioGroup(a);
        String[][] modes = {{"off", "Off (Send beacon now in the ⋮ menu still works)"}, {"fixed", "Every N minutes"}, {"drive", "Smart: driving (more often when fast, at corners)"},
                {"foot", "Smart: on foot"}};
        for (int i = 0; i < modes.length; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(a);
            rb.setId(2000 + i);
            rb.setText(modes[i][1]);
            mode.addView(rb);
            if (modes[i][0].equals(l.beaconOn() ? l.beaconMode() : "off")) mode.check(rb.getId());
        }
        if (mode.getCheckedRadioButtonId() == -1) mode.check(2000);
        box.addView(mode);
        LinearLayout when = new LinearLayout(a);                 // only while the beacon is on
        when.setOrientation(LinearLayout.VERTICAL);
        box.addView(when);
        when.addView(a.label("Every how many minutes (at least " + BeaconText.MIN_MINUTES + "; also the most often "
                + "for a fixed position)"));
        EditText minutes = a.edit(String.valueOf(l.beaconMinutes()), "30");
        minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
        when.addView(minutes);
        CheckBox note = check(a, "Show a notification after each automatic beacon (where it went, or why not)",
                l.beaconNote());
        when.addView(note);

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
        // what stops it right now, said where you choose it
        android.widget.TextView warn = a.label("");
        warn.setTextColor(0xFFFF9F0A);
        box.addView(warn);
        Runnable check = () -> {
            String v = vias[Math.max(0, via.getCheckedRadioButtonId() - 3000)][0];
            StringBuilder w = new StringBuilder();
            String isWhy = v.equals("rf") ? null : l.isBlocker(), rfWhy = v.equals("is") ? null : l.rfBlocker();
            if (isWhy != null) w.append("⚠ APRS-IS: ").append(isWhy).append(". Beacons won't reach APRS-IS until that changes.");
            if (rfWhy != null && !rfWhy.equals("radio not connected"))
                w.append(w.length() > 0 ? "\n" : "").append("⚠ Radio: ").append(rfWhy).append('.');
            warn.setText(w);
            warn.setVisibility(w.length() == 0 ? View.GONE : View.VISIBLE);
        };
        via.setOnCheckedChangeListener((g, id) -> check.run());
        check.run();
        box.addView(SettingsPages.whatsThis(a, "For the automatic beacon, when it's on. Send beacon now asks each time when both "
                + "are possible. Over the radio the beacon uses your path (Settings → Station), with NOGATE when "
                + "\"Keep my messages off the internet\" is on. To APRS-IS it needs your passcode, and that setting off."));

        // ---- smart beaconing numbers ----
        LinearLayout smart = new LinearLayout(a);                // only for the smart modes
        smart.setOrientation(LinearLayout.VERTICAL);
        box.addView(smart);
        smart.addView(SettingsPages.heading(a, "SMART BEACONING"));
        android.widget.RadioGroup tune = new android.widget.RadioGroup(a);
        String[][] tunes = {{"default", "Classic: driving every 3 min at 60 mph (100 km/h), 30 min when parked; "
                + "on foot every 5 min, 30 min standing"},
                {"more", "More often: driving every minute at 50 mph (80 km/h), 10 min when parked, earlier at "
                        + "corners; on foot every 2 min, 10 min standing"},
                {"custom", "My own numbers (below, for the smart mode chosen above)"}};
        for (int i = 0; i < tunes.length; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(a);
            rb.setId(4000 + i);
            rb.setText(tunes[i][1]);
            tune.addView(rb);
            if (tunes[i][0].equals(l.smartTune())) tune.check(rb.getId());
        }
        if (tune.getCheckedRadioButtonId() == -1) tune.check(4000);
        smart.addView(tune);
        LinearLayout own = new LinearLayout(a);
        own.setOrientation(LinearLayout.VERTICAL);
        CheckBox kmh = check(a, "Speeds in km/h (off: mph)", l.kmh());
        own.addView(kmh);
        android.widget.TextView forMode = a.label("");
        own.addView(forMode);
        own.addView(a.label("Fast speed and above: one beacon every … seconds"));
        EditText fastSpd = a.edit("", "80"), fastSec = a.edit("", "60");
        own.addView(pair(a, fastSpd, fastSec));
        own.addView(a.label("Slow speed and below (parked): one beacon every … minutes"));
        EditText slowSpd = a.edit("", "8"), slowMin = a.edit("", "10");
        own.addView(pair(a, slowSpd, slowMin));
        own.addView(a.label("A corner: heading change of at least … degrees, at most one every … seconds"));
        EditText turnDeg = a.edit("", "20"), turnSec = a.edit("", "15");
        own.addView(pair(a, turnDeg, turnSec));
        own.addView(SettingsPages.whatsThis(a, "In between the two speeds the time between beacons shrinks as you go "
                + "faster. A corner sends one early: the sharper the turn and the slower you go, the sooner. The fast "
                + "rate can be 30 seconds at the least; over the radio, every beacon uses the channel, so don't go "
                + "lower than you need."));
        smart.addView(own);
        for (EditText e : new EditText[]{fastSpd, fastSec, slowSpd, slowMin, turnDeg, turnSec})
            e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        String[] shown = {""};
        boolean[] shownKmh = {l.kmh()};
        Runnable fill = () -> {
            String m = modes[Math.max(0, mode.getCheckedRadioButtonId() - 2000)][0].equals("foot") ? "foot" : "drive";
            shown[0] = m;
            shownKmh[0] = kmh.isChecked();
            SmartBeacon.Tuning t = l.smartTune().equals("custom") ? l.tuning(m)
                    : SmartBeacon.Tuning.moreOften(m.equals("foot") ? SmartBeacon.Profile.ON_FOOT : SmartBeacon.Profile.DRIVING);
            double f = kmh.isChecked() ? 1.609344 : 1;
            forMode.setText("For " + (m.equals("foot") ? "on foot" : "driving") + " (" + (kmh.isChecked() ? "km/h" : "mph") + "):");
            fastSpd.setText(fmt(t.fastMph * f));
            fastSec.setText(String.valueOf(t.fastMs / 1000));
            slowSpd.setText(fmt(t.slowMph * f));
            slowMin.setText(fmt(t.slowMs / 60_000.0));
            turnDeg.setText(fmt(t.turnMinDeg));
            turnSec.setText(String.valueOf(t.minTurnMs / 1000));
        };
        Runnable showOwn = () -> own.setVisibility(tune.getCheckedRadioButtonId() == 4002 ? View.VISIBLE : View.GONE);
        // switching the unit converts what's typed; switching the mode shows that mode's numbers
        kmh.setOnCheckedChangeListener((c, on) -> {
            double f = on ? 1.609344 : 1 / 1.609344;
            for (EditText e : new EditText[]{fastSpd, slowSpd}) {
                double v = dbl(e);
                if (!Double.isNaN(v)) e.setText(fmt(v * f));
            }
            shownKmh[0] = on;
            forMode.setText("For " + (shown[0].equals("foot") ? "on foot" : "driving") + " (" + (on ? "km/h" : "mph") + "):");
        });
        Runnable showMode = () -> {
            String m = modes[Math.max(0, mode.getCheckedRadioButtonId() - 2000)][0];
            when.setVisibility(m.equals("off") ? View.GONE : View.VISIBLE);
            smart.setVisibility(m.equals("drive") || m.equals("foot") ? View.VISIBLE : View.GONE);
        };
        mode.setOnCheckedChangeListener((g, id) -> { fill.run(); showMode.run(); });
        showMode.run();
        tune.setOnCheckedChangeListener((g, id) -> showOwn.run());
        fill.run();
        showOwn.run();

        return () -> {
            int every = num(minutes, -1);
            if (every < BeaconText.MIN_MINUTES || every > 1440) return "Every " + BeaconText.MIN_MINUTES + " to 1440 minutes";
            String tn = tunes[Math.max(0, tune.getCheckedRadioButtonId() - 4000)][0];
            String md = modes[Math.max(0, mode.getCheckedRadioButtonId() - 2000)][0];
            SharedPreferences.Editor ed = l.prefs.edit();
            if (tn.equals("custom") && (md.equals("drive") || md.equals("foot"))) {
                double f = shownKmh[0] ? 1 / 1.609344 : 1;
                SmartBeacon.Profile p = shown[0].equals("foot") ? SmartBeacon.Profile.ON_FOOT : SmartBeacon.Profile.DRIVING;
                SmartBeacon.Tuning t = new SmartBeacon.Tuning(dbl(slowSpd) * f, Math.round(dbl(slowMin) * 60_000),
                        dbl(fastSpd) * f, Math.round(dbl(fastSec) * 1000), dbl(turnDeg),
                        SmartBeacon.Tuning.moreOften(p).turnSlope, Math.round(dbl(turnSec) * 1000));
                String why = t.problem();
                if (why != null) return "Smart beaconing: " + why;
                String k = "sb_" + shown[0] + "_";
                ed.putFloat(k + "slow_mph", (float) t.slowMph).putLong(k + "slow_ms", t.slowMs)
                        .putFloat(k + "fast_mph", (float) t.fastMph).putLong(k + "fast_ms", t.fastMs)
                        .putFloat(k + "turn_deg", (float) t.turnMinDeg).putLong(k + "turn_ms", t.minTurnMs);
            }
            ed.putString("beacon_via", vias[Math.max(0, via.getCheckedRadioButtonId() - 3000)][0])
                    .putBoolean("beacon", !md.equals("off"))
                    .putString("beacon_mode", md.equals("off") ? l.beaconMode() : md)
                    .putInt("beacon_min", every)
                    .putBoolean("beacon_note", note.isChecked())
                    .putString("sb_tune", tn)
                    .putBoolean("sb_kmh", kmh.isChecked())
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

    /** Two number boxes side by side. */
    private static LinearLayout pair(MainActivity a, EditText left, EditText right) {
        LinearLayout row = new LinearLayout(a);
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        android.widget.TextView gap = new android.widget.TextView(a);
        gap.setText("   ");
        row.addView(gap);
        row.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    private static String fmt(double v) {
        if (Double.isNaN(v)) return "";
        return Math.abs(v - Math.round(v)) < 0.05 ? String.valueOf(Math.round(v))
                : String.format(java.util.Locale.US, "%.1f", v);
    }

    private static double dbl(EditText e) {
        try {
            return Double.parseDouble(e.getText().toString().trim().replace(',', '.'));
        } catch (NumberFormatException x) {
            return Double.NaN;
        }
    }

    private static int num(EditText e, int bad) {
        try {
            return Integer.parseInt(e.getText().toString().trim());
        } catch (NumberFormatException x) {
            return bad;
        }
    }
}
