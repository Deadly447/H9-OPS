package io.github.deadly447.h9ops;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;

import java.nio.charset.StandardCharsets;
import java.util.Collections;

import io.github.deadly447.h9ops.aprs.Ax25;
import io.github.deadly447.h9ops.aprs.Messenger;
import io.github.deadly447.h9ops.aprs.SmartBeacon;
import io.github.deadly447.h9ops.is.AprsIsClient;
import io.github.deadly447.h9ops.is.IsBeacon;
import io.github.deadly447.h9ops.is.Passcode;
import io.github.deadly447.h9ops.is.Tnc2;

/**
 * H9 OPS IS: the APRS-IS connection, next to the radio.
 *
 * <ul>
 * <li>Receive: everything within the chosen range of the phone (the server's r/ filter), into
 * the same map, lists and messages as the radio, marked "APRS-IS".</li>
 * <li>Send (off by default): what the app sends (messages, acks, objects, bulletins, shared
 * positions) also goes to APRS-IS, where it's public. Needs the callsign's passcode (worked out
 * from the callsign) and "Keep my messages off the internet" turned off.</li>
 * <li>Beacon (off by default): the phone's position to APRS-IS every N minutes (at least 10),
 * optionally rounded.</li>
 * </ul>
 * Runs on the main thread except the client's own thread, whose callbacks are posted here.
 */
final class IsLink {
    private static IsLink instance;

    static void start(Repo repo, Context c) {
        if (instance == null) {
            instance = new IsLink(repo, c);
            instance.apply();
        }
    }

    static IsLink get() { return instance; }

    static final int DEFAULT_RANGE_KM = 50;
    private static final long LOCATION_CHECK_MS = 5 * 60_000L;
    private static final float REFILTER_M = 10_000f;

    private final Repo repo;
    private final Context ctx;
    final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private AprsIsClient client;
    private String state = "off";
    private Location filterCenter;
    private volatile int generation;        // callbacks from a replaced connection are ignored
    private android.location.LocationListener locListener;
    private long lastBeacon;
    private String lastBeaconResult;

    private IsLink(Repo repo, Context c) {
        this.repo = repo;
        this.ctx = c;
        this.prefs = c.getSharedPreferences("aprs_is", Context.MODE_PRIVATE);
    }

    // ---- settings ----
    boolean on() { return prefs.getBoolean("on", false); }
    String host() { return prefs.getString("host", AprsIsClient.DEFAULT_HOST); }
    int port() { return prefs.getInt("port", AprsIsClient.DEFAULT_PORT); }
    int rangeKm() { return prefs.getInt("range_km", DEFAULT_RANGE_KM); }
    boolean send() { return prefs.getBoolean("send", false); }
    /** Passcode typed in, or -2: work it out from the callsign. */
    int passcodeSetting() { return prefs.getInt("passcode", -2); }
    boolean beaconOn() { return prefs.getBoolean("beacon", false); }
    int beaconMinutes() { return Math.max(IsBeacon.MIN_MINUTES, prefs.getInt("beacon_min", 30)); }
    int beaconAmbiguity() { return prefs.getInt("beacon_amb", 0); }
    String beaconSymbol() { return prefs.getString("beacon_sym", "/["); }
    String beaconComment() { return prefs.getString("beacon_comment", "H9 OPS IS"); }
    /** The user's own APRS-IS filter parts, added to the range. */
    String filterExtra() { return prefs.getString("filter_extra", ""); }
    /** "fixed" (every N minutes), "drive" or "foot" (SmartBeaconing). */
    String beaconMode() { return prefs.getString("beacon_mode", "fixed"); }
    /** Beacon a fixed position (home station, no GPS) instead of the phone's. */
    boolean fixedPosition() { return prefs.getBoolean("fixed_pos", false); }
    double fixedLat() { return prefs.getFloat("fixed_lat", Float.NaN); }
    double fixedLon() { return prefs.getFloat("fixed_lon", Float.NaN); }
    boolean beaconCourseSpeed() { return prefs.getBoolean("beacon_cse", false); }
    boolean beaconAltitude() { return prefs.getBoolean("beacon_alt", false); }
    /** Notify when my own RF packets show up on APRS-IS through an iGate. */
    boolean heardAlerts() { return prefs.getBoolean("heard_alerts", true); }

    /** (Re)starts the connection with the current settings. */
    void apply() {
        generation++;
        received = skipped = 0;
        synchronized (pending) { pending.clear(); }
        if (client != null) {
            client.stop();
            client = null;
        }
        main.removeCallbacks(tick);
        stopLocationUpdates();
        stopFix();
        stopTap();
        String call = repo.myCall();
        if (!on()) {
            setState("APRS-IS off");
            return;
        }
        if (call == null) {
            setState("APRS-IS: set your callsign first");
            return;
        }
        Location here = filterLocation();
        filterCenter = here;
        String filter = filterFor(here);
        int pass = send() || beaconOn() ? passcode(call) : AprsIsClient.RECEIVE_ONLY;
        final int gen = generation;
        client = new AprsIsClient(new AprsIsClient.Config(host(), port(), call, pass, filter, BuildConfig.VERSION_NAME),
                new AprsIsClient.Listener() {
                    @Override public void onLine(String line) { queue(gen, line); }

                    @Override public void onState(AprsIsClient.State st, String text) {
                        main.post(() -> { if (gen == generation) setState("APRS-IS: " + text); });
                    }
                });
        client.start();
        if (beaconOn() && !fixedPosition()) startLocationUpdates();
        if (here == null && filterExtra().trim().isEmpty())
            setState("APRS-IS: no phone location yet, so nothing around you to receive (yet)");
        main.postDelayed(tick, 30_000);
    }

    int passcode(String call) {
        int p = passcodeSetting();
        return p >= 0 ? p : Passcode.of(call);
    }

    /** What sending needs that's missing, or null when it can send. */
    String sendBlocker() {
        if (!send() && !beaconOn()) return "sending is off";
        if (repo.rfOnly()) return "\"Keep my messages off the internet\" is on";
        if (client == null || !client.verified())
            return client != null && client.state() == AprsIsClient.State.CONNECTED ? "the server didn't accept the passcode" : "not connected";
        return null;
    }

    private boolean canSend() { return send() && sendBlocker() == null; }

    /**
     * Acks (and rejects) go to APRS-IS whenever we're logged in with the passcode (sending or the
     * beacon on) and "Keep my messages off the internet" is off, even with "Send to APRS-IS" off:
     * a message that reached us over APRS-IS can only be acked there, or the sender keeps retrying.
     */
    private boolean canAck() { return client != null && client.verified() && !repo.rfOnly(); }

    /** An APRS ack or reject: ":ADDRESSEE:ack12" / ":ADDRESSEE:rej12". */
    static boolean isAck(byte[] ax25) {
        io.github.deadly447.h9ops.aprs.Ax25 f = io.github.deadly447.h9ops.aprs.Ax25.parse(ax25);
        if (f == null) return false;
        String i = f.infoLatin1();
        return i.length() > 14 && i.charAt(0) == ':' && i.charAt(10) == ':'
                && (i.startsWith("ack", 11) || i.startsWith("rej", 11));
    }

    String statusLine() {
        if (!on()) return null;
        String s = state;
        if (client != null && client.state() == AprsIsClient.State.CONNECTED && !canAck())
            s += repo.rfOnly() ? " · messages from APRS-IS aren't acked (\"Keep my messages off the internet\" is on)"
                    : " · messages from APRS-IS aren't acked (turn on sending or the beacon, with your passcode)";
        if (client != null && client.state() == AprsIsClient.State.CONNECTED) {
            s += centre.isEmpty()
                    ? (filterExtra().trim().isEmpty() ? " · nothing around you to show yet: allow location, or open the map at your area"
                    : " · showing your filter only")
                    : " · showing " + rangeKm() + " km around " + centre;
            s += " · " + received + (received == 1 ? " packet" : " packets") + (skipped > 0 ? " (+" + skipped + " not shown)" : "");
            String b = sendBlocker();
            s += send() ? (b == null ? " · sending" : " · not sending: " + b) : "";
            if (beaconOn()) s += " · beacon " + (fixedPosition() || beaconMode().equals("fixed")
                    ? "every " + beaconMinutes() + " min" : "smart (" + (beaconMode().equals("foot") ? "on foot" : "driving") + ")")
                    + (lastBeacon > 0 ? ", last " + ((System.currentTimeMillis() - lastBeacon) / 60_000) + " min ago (" + lastBeaconResult + ")" : "");
        }
        if (lastHeard > 0) {
            s += "\nYour last packet heard on RF: " + ((System.currentTimeMillis() - lastHeard) / 60_000) + " min ago, " + lastHeardText;
        }
        return s;
    }

    /** The radio's transmitter plus APRS-IS when sending is on; null if neither can send. */
    Repo.Transmitter transmitter(Repo.Transmitter radio) {
        if (radio == null && !canSend() && !canAck()) return null;
        return new Repo.Transmitter() {
            @Override public boolean transmit(byte[] ax25) {
                boolean ok = radio != null && radio.transmit(ax25);
                if (canSend() || (canAck() && isAck(ax25))) ok |= client.send(Tnc2.forIs(ax25));
                return ok;
            }

            @Override public boolean sendCommand(byte[] kiss) { return radio != null && radio.sendCommand(kiss); }
        };
    }

    private int received, skipped;

    // Lines arrive on the socket thread, many a second with a wide range. They wait here and go to the
    // app in one batch a second: one screen refresh per batch, not one per packet (which froze the app).
    private final java.util.ArrayDeque<String> pending = new java.util.ArrayDeque<>();
    private boolean drainPosted;
    private static final int MAX_PENDING = 3000;
    private static final long DRAIN_MS = 1000;

    private void queue(int gen, String line) {
        synchronized (pending) {
            if (gen != generation) return;
            pending.addLast(line);
            while (pending.size() > MAX_PENDING) {
                pending.removeFirst();                           // far behind: drop the oldest
                skipped++;
            }
            if (drainPosted) return;
            drainPosted = true;
        }
        main.postDelayed(this::drain, DRAIN_MS);
    }

    private void drain() {
        java.util.List<String> batch;
        synchronized (pending) {
            drainPosted = false;
            batch = new java.util.ArrayList<>(pending);
            pending.clear();
        }
        if (batch.isEmpty()) return;
        repo.beginBatch();
        try {
            for (String line : batch) {
                try {
                    received(line);
                } catch (RuntimeException e) {                   // one odd packet must not stop the rest
                    skipped++;
                    repo.dev.log("IS", "packet not shown: " + e.getClass().getSimpleName());
                }
            }
        } finally {
            repo.endBatch();
        }
    }

    private void received(String line) {
        Tnc2.In in = Tnc2.parse(line);
        if (in == null) {
            skipped++;                                           // not AX.25 (internet-only names) or malformed
            return;
        }
        received++;
        heardMine(in);
        repo.addIsFrame(System.currentTimeMillis(), in.frame, in.gate);
    }

    /** The bottom line's first item: APRS-IS OFF / CONNECTING / RX ONLY / ON. */
    String footer() {
        if (!on() || client == null) return "APRS-IS OFF";
        if (client.state() != AprsIsClient.State.CONNECTED) return "APRS-IS CONNECTING";
        return client.verified() && send() ? "APRS-IS ON" : "APRS-IS RX ONLY";
    }

    private void setState(String s) {
        state = s;
        repo.transmittersChanged();
    }

    // ---- every 30 s: move the range with the phone, send the beacon when due ----
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Location here = filterLocation();
            if (client != null && here != null
                    && (filterCenter == null || filterCenter.distanceTo(here) > REFILTER_M)) {
                if (client.setFilter(filterFor(here))) filterCenter = here;
            }
            long now = System.currentTimeMillis();
            if (beaconOn()) beaconTick(now);
            main.postDelayed(this, 30_000);
        }
    };

    private SmartBeacon smart;
    private String smartMode;
    private long lastCheck;

    /** Every 30 s: is a beacon due? Fixed interval, or SmartBeaconing from the GPS. */
    private void beaconTick(long now) {
        String mode = fixedPosition() ? "fixed" : beaconMode();
        if (mode.equals("fixed")) {
            if (now - lastBeacon >= beaconMinutes() * 60_000L) beacon(now, "every " + beaconMinutes() + " min");
            return;
        }
        SmartBeacon.Profile prof = mode.equals("foot") ? SmartBeacon.Profile.ON_FOOT : SmartBeacon.Profile.DRIVING;
        if (smart == null || !mode.equals(smartMode)) {
            smart = new SmartBeacon(prof);
            smartMode = mode;
        }
        if (now - lastCheck < prof.checkMs - 5_000) return;
        lastCheck = now;
        Location l = location();
        if (l == null || now - l.getTime() > 2 * prof.checkMs + 60_000) return;     // no current fix
        String why = smart.check(l.getLatitude(), l.getLongitude(), l.getTime(),
                l.hasSpeed() ? l.getSpeed() : Double.NaN, l.hasBearing() ? l.getBearing() : Double.NaN, lastBeacon, now);
        if (why != null && now - lastBeacon >= 60_000 && beacon(now, why)) smart.sent();
    }

    /** Sends the position report now; true if it went out. */
    private boolean beacon(long now, String why) {
        String call = repo.myCall();
        if (call == null || client == null || repo.rfOnly() || !client.verified()) return false;
        double lat, lon, cse = Double.NaN, spd = Double.NaN, alt = Double.NaN;
        if (fixedPosition()) {
            lat = fixedLat();
            lon = fixedLon();
            if (Double.isNaN(lat) || Double.isNaN(lon)) return false;
        } else {
            Location here = location();
            if (here == null || now - here.getTime() > 15 * 60_000L) {
                repo.dev.log("IS", "beacon waiting for a current location");
                return false;                                  // never beacon an old position
            }
            lat = here.getLatitude();
            lon = here.getLongitude();
            if (beaconCourseSpeed() && here.hasSpeed()) {
                spd = here.getSpeed() * 1.943844;             // m/s to knots
                cse = here.hasBearing() && spd >= 1 ? here.getBearing() : Double.NaN;
                if (Double.isNaN(cse)) spd = Double.NaN;
            }
            if (beaconAltitude() && here.hasAltitude()) alt = here.getAltitude();
        }
        String sym = beaconSymbol();
        try {
            String info = IsBeacon.info(lat, lon, beaconAmbiguity(),
                    sym.length() > 0 ? sym.charAt(0) : '/', sym.length() > 1 ? sym.charAt(1) : '[', beaconComment(),
                    cse, spd, alt);
            byte[] f = Ax25.encode(call, Messenger.TOCALL, Collections.emptyList(), info.getBytes(StandardCharsets.US_ASCII));
            boolean ok = client.send(Tnc2.forIs(f));
            if (ok) repo.addMyIsBeacon(now, f);                  // show it here too: APRS-IS doesn't send it back
            lastBeacon = now;
            lastBeaconResult = ok ? "sent" : "not sent";
            repo.dev.log("IS", "beacon " + lastBeaconResult + " (" + why + ")");
            return ok;
        } catch (IllegalArgumentException e) {
            repo.dev.log("IS", "beacon not sent: " + e.getMessage());
            return false;
        }
    }

    // ---- "Send beacon now" ----
    private long lastTapped;
    private android.location.LocationListener tapListener;
    static final long TAP_GAP_MS = 30_000;

    /** One beacon now, from the menu or Settings. Main thread; {@code then} gets what happened (maybe twice). */
    void beaconNow(java.util.function.Consumer<String> then) {
        long now = System.currentTimeMillis();
        if (!on()) { then.accept("APRS-IS is off: turn it on in Settings"); return; }
        if (repo.myCall() == null) { then.accept("Set your callsign in Settings first"); return; }
        if (!send() && !beaconOn()) {
            then.accept("Turn on sending or the beacon under APRS-IS in Settings: only then does the app log in with your passcode");
            return;
        }
        String b = sendBlocker();
        if (b != null) { then.accept("Beacon not sent: " + b); return; }
        if (now - lastTapped < TAP_GAP_MS) {
            then.accept("A beacon went out " + (now - lastTapped) / 1000 + " s ago: wait 30 s between beacons");
            return;
        }
        if (fixedPosition()) { tapSend(now, then); return; }
        Location l = location();
        if (l != null && now - l.getTime() < 120_000) { tapSend(now, then); return; }
        if (tapListener != null) { then.accept("Still getting a location fix…"); return; }
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null || ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            then.accept("No location: allow location for this app, or set a fixed position under APRS-IS");
            return;
        }
        String prov = lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER
                : lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ? LocationManager.NETWORK_PROVIDER : null;
        if (prov == null) { then.accept("Turn on location in the phone's settings"); return; }
        final android.location.LocationListener[] me = new android.location.LocationListener[1];
        me[0] = loc -> {
            if (tapListener != me[0]) return;
            stopTap();
            tapSend(System.currentTimeMillis(), then);
        };
        try {
            lm.requestLocationUpdates(prov, 0, 0, me[0], Looper.getMainLooper());
            tapListener = me[0];
            then.accept("Getting a location fix…");
            main.postDelayed(() -> {
                if (tapListener != me[0]) return;
                stopTap();
                then.accept("Beacon not sent: no location fix within a minute");
            }, 60_000);
        } catch (SecurityException | IllegalArgumentException e) {
            then.accept("Beacon not sent: couldn't get a location");
        }
    }

    private void stopTap() {
        if (tapListener == null) return;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm != null) lm.removeUpdates(tapListener);
        tapListener = null;
    }

    private void tapSend(long now, java.util.function.Consumer<String> then) {
        String b = sendBlocker();                            // the link may have changed while waiting
        if (b != null) { then.accept("Beacon not sent: " + b); return; }
        boolean ok = beacon(now, "sent by hand");
        if (ok) lastTapped = now;
        then.accept(ok ? "Beacon sent to APRS-IS" : fixedPosition()
                ? "Beacon not sent: check the fixed position under APRS-IS" : "Beacon not sent: no current location");
        repo.transmittersChanged();
    }

    /** The APRS-IS filter for this spot (null: no position for the range parts). */
    private String filterFor(Location here) {
        return AprsIsClient.filter(here == null ? 0 : here.getLatitude(), here == null ? 0 : here.getLongitude(),
                here != null, rangeKm(), filterExtra());
    }

    /** What the receive range is centred on, for the status line. */
    private String centre = "";

    /**
     * Where to centre the range: the fixed position when the beacon uses one, else the phone,
     * else wherever the map was last showing (so moving the map to your area is enough).
     */
    private Location filterLocation() {
        if (fixedPosition() && !Double.isNaN(fixedLat()) && !Double.isNaN(fixedLon())) {
            centre = "your fixed position";
            return point("fixed", fixedLat(), fixedLon());
        }
        Location l = location();
        if (l != null) {
            centre = "the phone";
            return l;
        }
        requestFix();
        SharedPreferences map = ctx.getSharedPreferences("map", Context.MODE_PRIVATE);
        if (map.contains("lat") && map.contains("lon")) {
            centre = "the map (no phone location yet)";
            return point("map", map.getFloat("lat", 0), map.getFloat("lon", 0));
        }
        centre = "";
        return null;
    }

    private static Location point(String prov, double lat, double lon) {
        Location l = new Location(prov);
        l.setLatitude(lat);
        l.setLongitude(lon);
        l.setTime(System.currentTimeMillis());
        return l;
    }

    /** Asks for one location fix (network first: quick), if there's none newer than 10 minutes. */
    private android.location.LocationListener fixListener;

    private void requestFix() {
        if (fixListener != null) return;
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            return;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;
        String prov = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ? LocationManager.NETWORK_PROVIDER
                : LocationManager.GPS_PROVIDER;
        fixListener = loc -> {
            stopFix();
            Location here = filterLocation();
            if (client != null && here != null && client.setFilter(filterFor(here))) {
                filterCenter = here;
                repo.transmittersChanged();                         // status line
            }
        };
        try {
            lm.requestLocationUpdates(prov, 0, 0, fixListener, Looper.getMainLooper());
            main.postDelayed(this::stopFix, 120_000);               // give up after 2 minutes
        } catch (SecurityException | IllegalArgumentException e) {
            fixListener = null;
        }
    }

    private void stopFix() {
        if (fixListener == null) return;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm != null) lm.removeUpdates(fixListener);
        fixListener = null;
    }

    // ---- "your packet was heard": my own RF packets showing up on APRS-IS through an iGate ----
    private long lastHeard;
    private String lastHeardText;

    private void heardMine(Tnc2.In in) {
        Ax25 f = Ax25.parse(in.frame);
        String me = repo.myCall();
        if (f == null || me == null || in.gate == null || !f.source.equalsIgnoreCase(me)) return;
        String via = f.heardVia();
        lastHeard = System.currentTimeMillis();
        lastHeardText = "gated by " + in.gate + (via == null ? " (heard you direct)" : " (via " + via + ")");
        repo.dev.log("IS", "my packet heard: " + lastHeardText);
        if (heardAlerts()) HeardNotice.show(ctx, "Your packet was heard",
                "On APRS-IS: " + lastHeardText + ". " + IsBeacon.cleanForNotice(f.infoLatin1()));
    }

    /** The phone's newest known position (GPS, network or other apps'), no older than 10 minutes, or null. */
    Location location() {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            return null;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return null;
        Location best = null;
        for (String prov : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER}) {
            try {
                Location l = lm.getLastKnownLocation(prov);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (SecurityException | IllegalArgumentException ignored) { }
        }
        if (best != null && System.currentTimeMillis() - best.getTime() > 10 * 60_000L) return null;
        return best;
    }

    /** While the beacon is on: GPS fixes about as often as the beacon needs them. */
    private void startLocationUpdates() {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;
        locListener = loc -> { };                           // fixes land in getLastKnownLocation
        long every = beaconMode().equals("fixed") ? Math.max(60_000L, beaconMinutes() * 60_000L / 2)
                : (beaconMode().equals("foot") ? SmartBeacon.Profile.ON_FOOT : SmartBeacon.Profile.DRIVING).checkMs / 2;
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, every, 50f, locListener, Looper.getMainLooper());
        } catch (SecurityException | IllegalArgumentException e) {
            locListener = null;
        }
    }

    private void stopLocationUpdates() {
        if (locListener == null) return;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm != null) lm.removeUpdates(locListener);
        locListener = null;
    }
}
