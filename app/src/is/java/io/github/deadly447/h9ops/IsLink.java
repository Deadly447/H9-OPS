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
import io.github.deadly447.h9ops.aprs.AprsPacket;
import io.github.deadly447.h9ops.is.AprsIsClient;
import io.github.deadly447.h9ops.is.IGate;
import io.github.deadly447.h9ops.aprs.BeaconText;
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
 * <li>iGate (off by default): packets the radio hears go on to APRS-IS ({@link IGate}). Receive
 * only: nothing from the internet is transmitted because of it.</li>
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
    /** The iGate: pass on what the radio hears. */
    boolean gateOn() { return prefs.getBoolean("igate", false); }
    boolean beaconOn() { return prefs.getBoolean("beacon", false); }
    int beaconMinutes() { return Math.max(BeaconText.MIN_MINUTES, prefs.getInt("beacon_min", 30)); }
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
    /** A small notification after each automatic beacon: where it went, or why not. */
    boolean beaconNote() { return prefs.getBoolean("beacon_note", true); }
    /** Smart beaconing numbers: "default" (classic), "more" (more often) or "custom". */
    String smartTune() { return prefs.getString("sb_tune", "default"); }
    /** Speeds on the Adjust page in km/h (else mph). */
    boolean kmh() { return prefs.getBoolean("sb_kmh", true); }

    /** The numbers smart beaconing runs on for this mode ("drive" or "foot"). */
    SmartBeacon.Tuning tuning(String mode) {
        SmartBeacon.Profile p = mode.equals("foot") ? SmartBeacon.Profile.ON_FOOT : SmartBeacon.Profile.DRIVING;
        switch (smartTune()) {
            case "more": return SmartBeacon.Tuning.moreOften(p);
            case "custom": {
                SmartBeacon.Tuning d = SmartBeacon.Tuning.moreOften(p);
                String k = "sb_" + mode + "_";
                SmartBeacon.Tuning t = new SmartBeacon.Tuning(
                        prefs.getFloat(k + "slow_mph", (float) d.slowMph), prefs.getLong(k + "slow_ms", d.slowMs),
                        prefs.getFloat(k + "fast_mph", (float) d.fastMph), prefs.getLong(k + "fast_ms", d.fastMs),
                        prefs.getFloat(k + "turn_deg", (float) d.turnMinDeg), d.turnSlope,
                        prefs.getLong(k + "turn_ms", d.minTurnMs));
                return t.problem() == null ? t : SmartBeacon.Tuning.of(p);
            }
            default: return SmartBeacon.Tuning.of(p);
        }
    }

    /** Why a beacon can't go to APRS-IS right now, or null. */
    String isBlocker() {
        if (!on()) return "APRS-IS is off (Settings → APRS-IS)";
        if (repo.rfOnly()) return "\"Keep my messages off the internet\" is on (Settings → Station)";
        if (client == null || !client.verified())
            return client != null && client.state() == AprsIsClient.State.CONNECTED
                    ? "the server didn't accept the passcode" : "not connected to APRS-IS";
        return null;
    }

    /** Why a beacon can't go over the radio right now, or null. */
    String rfBlocker() {
        if (!repo.radioConnected()) return "radio not connected";
        if (repo.pinHold()) return "the radio has a PIN: save it in Settings → Radio";
        return null;
    }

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
        if (wantsBackground()) IsService.start(ctx);           // keeps running with the app closed
        else IsService.stop(ctx);
        String call = repo.myCall();
        if (!on()) {
            setState("APRS-IS off");
            if (beaconOn() && !Beacon.get(ctx).via().equals("is")) {   // the automatic beacon over the radio still runs
                if (!fixedPosition()) startLocationUpdates();
                main.postDelayed(tick, 30_000);
            }
            return;
        }
        if (call == null) {
            setState("APRS-IS: set your callsign first");
            return;
        }
        Location here = filterLocation();
        filterCenter = here;
        String filter = filterFor(here);
        int pass = send() || beaconOn() || gateOn() ? passcode(call) : AprsIsClient.RECEIVE_ONLY;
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

    String myCall() { return repo.myCall(); }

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
    private boolean canAck() { return (send() || beaconOn()) && client != null && client.verified() && !repo.rfOnly(); }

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
        }
        if (gateOn()) s += "\n" + gateStatus();
        if (beaconOn()) s += "\nBeacon " + (fixedPosition() || beaconMode().equals("fixed")
                ? "every " + beaconMinutes() + " min" : "smart (" + (beaconMode().equals("foot") ? "on foot" : "driving")
                + (smartTune().equals("default") ? "" : smartTune().equals("more") ? ", more often" : ", adjusted") + ")")
                + (!lastNote.isEmpty() ? ": last " + lastNote : ": none sent yet");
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

    // ---- iGate: packets the radio hears, on to APRS-IS ----
    private int gated, held, missed;

    /** Why the iGate can't pass anything on right now, or null. */
    String gateBlocker() {
        if (!on()) return "APRS-IS is off";
        if (IGate.isPlaceholder(repo.myCall())) return "set your own callsign first";
        if (client == null || !client.verified())
            return client != null && client.state() == AprsIsClient.State.CONNECTED
                    ? "the server didn't accept the passcode" : "not connected to APRS-IS";
        return null;
    }

    /** One packet the radio just heard. Now or never: a packet is never kept for later. Main thread. */
    void gate(AprsPacket p, byte[] ax25) {
        if (!gateOn() || !on()) return;
        IGate.Result r = IGate.check(ax25, repo.myCall(), repo.rfOnly());
        if (r.line == null) {
            held++;
            p.igate = "held back: " + r.held;
            repo.dev.log("IGATE", "held back " + p.sender + ": " + r.held);
            return;
        }
        String why = gateBlocker();
        if (why == null) {
            p.igate = "passing on to APRS-IS…";
            if (client.sendFresh(r.line, ok -> main.post(() -> gateDone(p, ok ? null : "the connection dropped")))) return;
            why = "the connection dropped";
        }
        gateDone(p, why);
    }

    private void gateDone(AprsPacket p, String why) {
        p.igated = why == null;
        if (why == null) gated++;
        else missed++;
        p.igate = why == null ? "passed on to APRS-IS" : "not passed on: " + why;
        repo.dev.log("IGATE", (why == null ? "passed on " + p.sender : "not passed on " + p.sender + ": " + why));
        repo.igateChanged();
    }

    /** "iGate on · 42 passed on · 6 held back". */
    String gateStatus() {
        String why = gateBlocker();
        return (why != null ? "iGate waiting: " + why : repo.radioConnected() ? "iGate on" : "iGate on, radio not connected")
                + " · " + gated + " passed on" + (held > 0 ? " · " + held + " held back" : "")
                + (missed > 0 ? " · " + missed + " missed" : "");
    }

    /** The bottom line's first item: APRS-IS OFF / CONNECTING / RX ONLY / ON / IGATE. */
    String footer() {
        if (!on() || client == null) return "APRS-IS OFF";
        if (client.state() != AprsIsClient.State.CONNECTED) return "APRS-IS CONNECTING";
        if (gateBlocker() == null && gateOn()) return "APRS-IS IGATE";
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
            if (now - Beacon.get(ctx).lastBeacon() >= beaconMinutes() * 60_000L && now - lastFailed >= RETRY_MS)
                beacon(now, "every " + beaconMinutes() + " min");
            return;
        }
        SmartBeacon.Profile prof = mode.equals("foot") ? SmartBeacon.Profile.ON_FOOT : SmartBeacon.Profile.DRIVING;
        String key = mode + "|" + smartTune() + "|" + prefs.getAll().hashCode();
        if (smart == null || !key.equals(smartMode)) {
            smart = new SmartBeacon(prof, tuning(mode));
            smartMode = key;
        }
        if (now - lastCheck < prof.checkMs - 5_000) return;
        lastCheck = now;
        Location l = location();
        if (l == null || now - l.getTime() > 2 * prof.checkMs + 60_000) return;     // no current fix
        String why = smart.check(l.getLatitude(), l.getLongitude(), l.getTime(),
                l.hasSpeed() ? l.getSpeed() : Double.NaN, l.hasBearing() ? l.getBearing() : Double.NaN, Beacon.get(ctx).lastBeacon(), now);
        if (why != null && now - Beacon.get(ctx).lastBeacon() >= 30_000 && now - lastFailed >= RETRY_MS
                && beacon(now, why)) smart.sent();
    }

    /** After an automatic beacon that went nowhere, wait this long before trying again. */
    private static final long RETRY_MS = 2 * 60_000L;
    private long lastFailed;
    private String lastNote = "";
    private long lastNoteAt;

    /** What the last automatic beacon did ("12:14 → radio ✓ · APRS-IS ✗ (why)"), for the status line. */
    String lastAttempt() { return lastNote; }

    /** The automatic beacon: over the radio and/or to APRS-IS, as Settings → Beacon says. True if it went out. */
    private boolean beacon(long now, String why) {
        String via = Beacon.get(ctx).via();
        boolean wantRf = !via.equals("is"), wantIs = !via.equals("rf");
        String rfWhy = wantRf ? rfBlocker() : null, isWhy = wantIs ? isBlocker() : null;
        Beacon.Result r = Beacon.get(ctx).send(now, why, wantRf, wantIs);
        lastFailed = r.sent() ? 0 : now;
        String t = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(new java.util.Date(now));
        String note;
        if (!r.sent() && (rfWhy == null || !wantRf) && (isWhy == null || !wantIs)) {
            note = t + " not sent: " + r.problem;                 // no location, no callsign, …
        } else {
            StringBuilder b = new StringBuilder(t + " →");
            if (wantRf) b.append(" radio ").append(r.rf ? "✓" : "✗ (" + (rfWhy != null ? rfWhy : "the radio didn't take it") + ")");
            if (wantRf && wantIs) b.append(" ·");
            if (wantIs) b.append(" APRS-IS ").append(r.is ? "✓" : "✗ (" + (isWhy != null ? isWhy : "the server didn't take it") + ")");
            note = b.toString();
        }
        // a failure that keeps repeating: tell once, then again only every 30 minutes
        boolean same = note.substring(5).equals(lastNote.length() > 5 ? lastNote.substring(5) : "");
        lastNote = note;
        if (beaconNote() && (r.sent() || !same || now - lastNoteAt > 30 * 60_000L)) {
            lastNoteAt = now;
            BeaconNotice.show(ctx, r.sent() ? "Beacon sent" : "Beacon not sent", note.substring(6) + " · " + why);
        }
        repo.transmittersChanged();                                 // status line
        return r.sent();
    }

    /** APRS-IS or the automatic beacon is on: run with the app closed too. */
    boolean wantsBackground() { return on() || beaconOn(); }

    /** A beacon can go to APRS-IS now: logged in with the passcode, NOGATE off. */
    boolean canBeacon() { return on() && client != null && client.verified() && !repo.rfOnly(); }

    /** One of our own frames to APRS-IS (path left off). */
    boolean sendToIs(byte[] frame) {
        String line = Tnc2.forIs(frame);
        return client != null && line != null && client.send(line);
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
                "On APRS-IS: " + lastHeardText + ". " + BeaconText.cleanForNotice(f.infoLatin1()));
    }

    /** The phone's newest known position, no older than 10 minutes, or null. */
    Location location() { return Beacon.get(ctx).location(); }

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
