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
    private int generation;                 // callbacks from a replaced connection are ignored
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

    /** (Re)starts the connection with the current settings. */
    void apply() {
        generation++;
        if (client != null) {
            client.stop();
            client = null;
        }
        main.removeCallbacks(tick);
        stopLocationUpdates();
        String call = repo.myCall();
        if (!on()) {
            setState("APRS-IS off");
            return;
        }
        if (call == null) {
            setState("APRS-IS: set your callsign first");
            return;
        }
        Location here = location();
        filterCenter = here;
        String filter = here == null ? "" : AprsIsClient.rangeFilter(here.getLatitude(), here.getLongitude(), rangeKm());
        int pass = send() || beaconOn() ? passcode(call) : AprsIsClient.RECEIVE_ONLY;
        final int gen = generation;
        client = new AprsIsClient(new AprsIsClient.Config(host(), port(), call, pass, filter, BuildConfig.VERSION_NAME),
                new AprsIsClient.Listener() {
                    @Override public void onLine(String line) { main.post(() -> { if (gen == generation) received(line); }); }

                    @Override public void onState(AprsIsClient.State st, String text) {
                        main.post(() -> { if (gen == generation) setState("APRS-IS: " + text); });
                    }
                });
        client.start();
        if (beaconOn()) startLocationUpdates();
        if (here == null) setState("APRS-IS: no phone location yet, so nothing around you to receive");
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

    String statusLine() {
        if (!on()) return null;
        String s = state;
        if (client != null && client.state() == AprsIsClient.State.CONNECTED) {
            String b = sendBlocker();
            s += send() ? (b == null ? " · sending" : " · not sending: " + b) : "";
            if (beaconOn()) s += " · beacon every " + beaconMinutes() + " min"
                    + (lastBeacon > 0 ? " (last " + ((System.currentTimeMillis() - lastBeacon) / 60_000) + " min ago, " + lastBeaconResult + ")" : "");
        }
        return s;
    }

    /** The radio's transmitter plus APRS-IS when sending is on; null if neither can send. */
    Repo.Transmitter transmitter(Repo.Transmitter radio) {
        if (radio == null && !canSend()) return null;
        return new Repo.Transmitter() {
            @Override public boolean transmit(byte[] ax25) {
                boolean ok = radio != null && radio.transmit(ax25);
                if (canSend()) ok |= client.send(Tnc2.forIs(ax25));
                return ok;
            }

            @Override public boolean sendCommand(byte[] kiss) { return radio != null && radio.sendCommand(kiss); }
        };
    }

    private void received(String line) {
        Tnc2.In in = Tnc2.parse(line);
        if (in != null) repo.addIsFrame(System.currentTimeMillis(), in.frame, in.gate);
    }

    private void setState(String s) {
        state = s;
        repo.transmittersChanged();
    }

    // ---- every 30 s: move the range with the phone, send the beacon when due ----
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Location here = location();
            if (client != null && here != null
                    && (filterCenter == null || filterCenter.distanceTo(here) > REFILTER_M)) {
                if (client.setFilter(AprsIsClient.rangeFilter(here.getLatitude(), here.getLongitude(), rangeKm())))
                    filterCenter = here;
            }
            long now = System.currentTimeMillis();
            if (beaconOn() && now - lastBeacon >= beaconMinutes() * 60_000L) beacon(now, here);
            main.postDelayed(this, 30_000);
        }
    };

    private void beacon(long now, Location here) {
        String call = repo.myCall();
        if (call == null || client == null || repo.rfOnly() || !client.verified()) return;
        if (here == null || now - here.getTime() > 15 * 60_000L) {
            repo.dev.log("IS", "beacon waiting for a current location");
            return;                                            // never beacon an old position
        }
        String sym = beaconSymbol();
        String info;
        try {
            info = IsBeacon.info(here.getLatitude(), here.getLongitude(), beaconAmbiguity(),
                    sym.length() > 0 ? sym.charAt(0) : '/', sym.length() > 1 ? sym.charAt(1) : '[', beaconComment());
            byte[] f = Ax25.encode(call, Messenger.TOCALL, Collections.emptyList(), info.getBytes(StandardCharsets.US_ASCII));
            boolean ok = client.send(Tnc2.forIs(f));
            lastBeacon = now;
            lastBeaconResult = ok ? "sent" : "not sent";
            repo.dev.log("IS", "beacon " + lastBeaconResult);
        } catch (IllegalArgumentException e) {
            repo.dev.log("IS", "beacon not sent: " + e.getMessage());
        }
    }

    /** The phone's newest known position (GPS, network or other apps'), or null. */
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
        return best;
    }

    /** While the beacon is on: GPS fixes about as often as the beacon needs them. */
    private void startLocationUpdates() {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;
        locListener = loc -> { };                           // fixes land in getLastKnownLocation
        long every = Math.max(60_000L, beaconMinutes() * 60_000L / 2);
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
