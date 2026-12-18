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
import java.util.List;
import java.util.function.Consumer;

import io.github.deadly447.h9ops.aprs.Ax25;
import io.github.deadly447.h9ops.aprs.BeaconText;
import io.github.deadly447.h9ops.aprs.Messenger;

/**
 * The position beacon: one position report broadcast for everyone, over the radio (path from
 * Settings → Station, NOGATE when "Keep my messages off the internet" is on) and, in H9 OPS IS,
 * to APRS-IS. H9 OPS sends one only when you tap Send beacon now; H9 OPS IS can also send them
 * on a timer or SmartBeaconing (its IsLink runs that and calls {@link #send}).
 *
 * <p>Settings live in {@link Flavor#beaconPrefs()} (H9 OPS IS keeps its older "aprs_is" file so
 * nothing is lost), with the same key names in both apps.
 */
final class Beacon {
    static final long TAP_GAP_MS = 30_000;
    private static Beacon instance;

    private final Context ctx;
    private final Repo repo;
    final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String defaultComment;
    private long lastBeacon, lastTapped;
    private String lastResult;
    private android.location.LocationListener tapListener;

    private Beacon(Context c, Repo repo) {
        this.ctx = c.getApplicationContext();
        this.repo = repo;
        this.prefs = ctx.getSharedPreferences(Flavor.beaconPrefs(), Context.MODE_PRIVATE);
        this.defaultComment = ctx.getString(R.string.app_name);
    }

    static Beacon get(Context c) {
        if (instance == null) instance = new Beacon(c, Repo.get(c));
        return instance;
    }

    // ---- settings (same keys in both apps) ----
    int ambiguity() { return prefs.getInt("beacon_amb", 0); }
    String symbol() { return prefs.getString("beacon_sym", "/["); }
    String comment() { return prefs.getString("beacon_comment", defaultComment); }
    boolean courseSpeed() { return prefs.getBoolean("beacon_cse", false); }
    boolean altitude() { return prefs.getBoolean("beacon_alt", false); }
    boolean fixedPosition() { return prefs.getBoolean("fixed_pos", false); }
    double fixedLat() { return prefs.getFloat("fixed_lat", Float.NaN); }
    double fixedLon() { return prefs.getFloat("fixed_lon", Float.NaN); }
    /** H9 OPS IS: where beacons go: "rf", "is" or "both". H9 OPS: always the radio. */
    String via() { return Flavor.hasAprsIs() ? prefs.getString("beacon_via", "is") : "rf"; }

    long lastBeacon() { return lastBeacon; }
    String lastResult() { return lastResult; }

    // ---- where it can go right now ----
    boolean canRf() { return repo.myCall() != null && repo.radioConnected() && !repo.pinHold(); }
    boolean canIs() { return repo.myCall() != null && Flavor.canBeaconIs(repo); }

    // ---- sending ----

    /** What went out: over the radio, to APRS-IS; or why nothing did. */
    static final class Result {
        final boolean rf, is;
        final String problem;

        Result(boolean rf, boolean is, String problem) {
            this.rf = rf;
            this.is = is;
            this.problem = problem;
        }

        boolean sent() { return rf || is; }

        String text() {
            if (!sent()) return "Beacon not sent: " + problem;
            return "Beacon sent " + (rf && is ? "over the radio and to APRS-IS" : rf ? "over the radio" : "to APRS-IS");
        }
    }

    /**
     * Sends the beacon now with the current position: rf over the radio, is to APRS-IS (each only
     * where it can go). Never an old position: without a fixed one, the phone's must be under 15
     * minutes old. Main thread.
     */
    Result send(long now, String why, boolean rf, boolean is) {
        String call = repo.myCall();
        if (call == null) return done(now, why, new Result(false, false, "set your callsign in Settings → Station"));
        rf &= canRf();
        is &= canIs();
        if (!rf && !is) return done(now, why, new Result(false, false, "nowhere to send it (radio not connected)"));
        double lat, lon, cse = Double.NaN, spd = Double.NaN, alt = Double.NaN;
        if (fixedPosition()) {
            lat = fixedLat();
            lon = fixedLon();
            if (Double.isNaN(lat) || Double.isNaN(lon))
                return done(now, why, new Result(false, false, "check the fixed position in Settings → Beacon"));
        } else {
            Location here = location();
            if (here == null || now - here.getTime() > 15 * 60_000L)
                return done(now, why, new Result(false, false, "no current location"));
            lat = here.getLatitude();
            lon = here.getLongitude();
            if (courseSpeed() && here.hasSpeed()) {
                spd = here.getSpeed() * 1.943844;             // m/s to knots
                cse = here.hasBearing() && spd >= 1 ? here.getBearing() : Double.NaN;
                if (Double.isNaN(cse)) spd = Double.NaN;
            }
            if (altitude() && here.hasAltitude()) alt = here.getAltitude();
        }
        String sym = symbol();
        byte[] frame;
        try {
            String info = BeaconText.info(lat, lon, ambiguity(),
                    sym.length() > 0 ? sym.charAt(0) : '/', sym.length() > 1 ? sym.charAt(1) : '[', comment(),
                    cse, spd, alt);
            List<String> path = repo.txPath();                  // WIDE1-1 (and NOGATE): what the radio sends
            frame = Ax25.encode(call, Messenger.TOCALL, path, info.getBytes(StandardCharsets.US_ASCII));
        } catch (IllegalArgumentException e) {
            return done(now, why, new Result(false, false, e.getMessage()));
        }
        boolean rfOk = rf && repo.sendRf(frame);
        boolean isOk = is && Flavor.sendBeaconIs(repo, frame);
        if (rfOk || isOk) repo.addMyBeacon(now, frame, rfOk, isOk);
        return done(now, why, new Result(rfOk, isOk, rf ? "the radio didn't take it" : "APRS-IS didn't take it"));
    }

    private Result done(long now, String why, Result r) {
        if (r.sent()) lastBeacon = now;
        lastResult = r.sent() ? (r.rf && r.is ? "sent, radio and APRS-IS" : r.rf ? "sent, radio" : "sent, APRS-IS")
                : "not sent: " + r.problem;
        repo.dev.log("POS", "beacon " + lastResult + " (" + why + ")");
        return r;
    }

    // ---- "Send beacon now" ----

    /**
     * One beacon now, from the menu or Settings, over rf and/or to APRS-IS. Gets a location fix
     * first if there's none from the last 2 minutes (up to a minute). Main thread; {@code then}
     * gets what happened (maybe twice: "Getting a location fix…", then the result).
     */
    void sendNow(boolean rf, boolean is, Consumer<String> then) {
        long now = System.currentTimeMillis();
        if (repo.myCall() == null) { then.accept("Set your callsign in Settings → Station first"); return; }
        if (now - lastTapped < TAP_GAP_MS) {
            then.accept("A beacon went out " + (now - lastTapped) / 1000 + " s ago: wait 30 s between beacons");
            return;
        }
        if (fixedPosition()) { tapSend(now, rf, is, then); return; }
        Location l = location();
        if (l != null && now - l.getTime() < 120_000) { tapSend(now, rf, is, then); return; }
        if (tapListener != null) { then.accept("Still getting a location fix…"); return; }
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null || ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            then.accept("No location: allow location for this app, or set a fixed position in Settings → Beacon");
            return;
        }
        String prov = lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER
                : lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ? LocationManager.NETWORK_PROVIDER : null;
        if (prov == null) { then.accept("Turn on location in the phone's settings"); return; }
        final android.location.LocationListener[] me = new android.location.LocationListener[1];
        me[0] = loc -> {
            if (tapListener != me[0]) return;
            stopTap();
            tapSend(System.currentTimeMillis(), rf, is, then);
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

    private void tapSend(long now, boolean rf, boolean is, Consumer<String> then) {
        Result r = send(now, "sent by hand", rf, is);
        if (r.sent()) lastTapped = now;
        then.accept(r.text());
        repo.beaconSent();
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

    /** For the settings list. */
    String summary() {
        String s = Flavor.beaconSummary(this);
        String sym = symbol();
        return (s == null ? "By hand (⋮ → Send beacon now)" : s) + " · " + sym
                + (ambiguity() > 0 ? " · rounded" : "") + (fixedPosition() ? " · fixed position" : "");
    }
}
