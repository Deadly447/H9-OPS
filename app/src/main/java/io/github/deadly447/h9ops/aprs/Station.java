package io.github.deadly447.h9ops.aprs;

import java.util.ArrayDeque;
import java.util.Deque;

/** Everything heard from one station (or one object/item). */
public final class Station {
    public static final int KEEP_PACKETS = 30;

    public final String name;
    public long firstHeard, lastHeard;
    /** When it was heard before the latest packet (0 = never): for "heard again" alerts. */
    public long prevHeard;
    public int count;
    public AprsPacket last;          // most recent packet of any kind
    public AprsPacket lastPosition;  // most recent packet with a position
    public long lastPositionTime;
    public String status;            // latest '>' status text
    public AprsPacket.Weather wx;    // latest weather
    public Telemetry.Values telemetry;   // latest T# report
    public long telemetryTime;
    public Telemetry.Defs telemetryDefs; // what its channels mean (from its PARM/UNIT/EQNS/BITS)
    public String lastVia;           // null = last heard direct

    /** H9 OPS IS: packets come from RF and from APRS-IS, so say "RF direct" / "RF via X", not just "direct". */
    public static boolean rfLabels = false;
    public boolean object;
    public final Deque<Heard> history = new ArrayDeque<>();

    public static final class Heard {
        public final long time;
        public final AprsPacket packet;
        /** The same packet was already in the log from under a minute ago (another digipeater or iGate). */
        public boolean again;
        Heard(long time, AprsPacket packet) { this.time = time; this.packet = packet; }

        /** Packet-log tag: "144.410 · VIA RIDGE", "NET · PEAK", "AGAIN · VIA RIDGE", or null when heard direct
         *  and the frequency is unknown. */
        public String tag() {
            AprsPacket q = packet;
            if (q.sentVia() != null) return "SENT · " + q.sentVia();
            if (q.viaIs) {
                String t = q.isGate == null ? "APRS-IS" : "APRS-IS · " + q.isGate.toUpperCase(java.util.Locale.US);
                return again ? "AGAIN · " + t : t;
            }
            String t = q.thirdParty
                    ? (q.fromInternet ? "NET · " : "GATED · ") + q.gatedBy.toUpperCase(java.util.Locale.US)
                    : q.heardVia == null ? (rfLabels ? "RF" : null)
                    : (rfLabels ? "RF · VIA " : "VIA ") + q.heardVia.toUpperCase(java.util.Locale.US);
            if (again) t = t == null ? "AGAIN" : "AGAIN · " + t;
            String f = q.freqText();
            return f == null ? t : t == null ? f : f + " · " + t;
        }

        /** For the packet's details: "heard direct", "via RIDGE", "internet, gated by RIDGE", plus a note if heard again. */
        public String describe() {
            AprsPacket q = packet;
            if (q.sentVia() != null) return "your beacon, sent " + sentWords(q);
            return (q.viaIs || q.thirdParty ? q.route()
                    : q.heardVia == null ? (rfLabels ? "heard direct on RF" : "heard direct")
                    : (rfLabels ? "on RF via " : "via ") + q.heardVia)
                    + (q.freqText() != null ? " on " + q.freqText() + " MHz" : "")
                    + (again ? "\n\nHeard again: the same packet arrived under a minute earlier. Either the"
                    + " sender sent it again (a retry), or another digipeater or iGate repeated it." : "");
        }
    }

    /**
     * Station-list tag for how the last packet arrived: "DIRECT", "VIA RIDGE", or for a
     * packet relayed from the internet by an iGate, "NET · RIDGE" (the iGate's own RF
     * transmission may be heard direct, but the station itself never was).
     */
    public String routeTag() {
        AprsPacket q = last;
        if (q != null && q.sentVia() != null) return "SENT · " + q.sentVia();
        if (q != null && q.viaIs) return q.isGate == null ? "APRS-IS" : "APRS-IS · " + q.isGate.toUpperCase(java.util.Locale.US);
        if (q != null && q.thirdParty && q.gatedBy != null) {
            return (q.fromInternet ? "NET · " : "GATED · ") + q.gatedBy.toUpperCase(java.util.Locale.US);
        }
        if (rfLabels) return lastVia == null ? "RF DIRECT" : "RF · VIA " + lastVia.toUpperCase(java.util.Locale.US);
        return lastVia == null ? "DIRECT" : "VIA " + lastVia.toUpperCase(java.util.Locale.US);
    }

    /** One line for the station's details: "Heard direct", "Heard via RIDGE", "From the internet, gated by RIDGE". */
    public String routeLine() {
        AprsPacket q = last;
        if (q != null && q.sentVia() != null) return "Your beacon, sent " + sentWords(q);
        if (q != null && q.viaIs) return "Heard on APRS-IS" + (q.isGate == null ? "" : ", gated by " + q.isGate);
        if (q != null && q.thirdParty && q.gatedBy != null) {
            return (q.fromInternet ? "From the internet, gated by " : "Gated by ") + q.gatedBy
                    + (q.heardVia == null ? " (heard direct from " + q.gatedBy + ")" : ", via " + q.heardVia);
        }
        if (rfLabels) return lastVia == null ? "Heard direct on RF" : "Heard on RF via " + lastVia;
        return lastVia == null ? "Heard direct" : "Heard via " + lastVia;
    }

    /** For the map: how the last packet came, or null for the plain "direct" / "via X". */
    public String mapHow() {
        AprsPacket q = last;
        if (q != null && q.sentVia() != null) return "your beacon (" + q.sentVia() + ")";
        if (q != null && q.viaIs) return q.isGate == null ? "APRS-IS" : "APRS-IS, gated by " + q.isGate;
        if (!rfLabels || (q != null && q.mine)) return null;
        return lastVia == null ? "RF direct" : "RF via " + lastVia;
    }

    /** Your own radio heard it straight from the station: on RF, no digipeater, not gated in by an
     *  iGate, and (H9 OPS IS) not from APRS-IS. */
    public static boolean rfDirect(AprsPacket p) {
        return p != null && !p.viaIs && !p.thirdParty && p.heardVia == null;
    }

    /** For the Direct filter: any of its recent packets (the last {@value #KEEP_PACKETS}) was heard
     *  direct by your radio, so a later copy from a digipeater or APRS-IS doesn't move it. */
    public boolean heardDirect() {
        if (rfDirect(last)) return true;
        for (Heard h : history) if (rfDirect(h.packet)) return true;
        return false;
    }

    public Station(String name) {
        this.name = name;
    }

    void add(long now, AprsPacket p) {
        if (count == 0) firstHeard = now;
        count++;
        prevHeard = lastHeard;
        lastHeard = now;
        last = p;
        lastVia = p.heardVia;
        object = p.type == AprsPacket.Type.OBJECT || p.type == AprsPacket.Type.ITEM;
        if (p.hasPosition()) { lastPosition = p; lastPositionTime = now; }
        if (p.status != null) status = p.status;
        if (p.wx != null) wx = p.wx;
        if (p.type == AprsPacket.Type.TELEMETRY && p.telemetryFor == null) {
            Telemetry.Values v = Telemetry.Values.parse(p.telemetry);
            if (v != null) { telemetry = v; telemetryTime = now; }
        }
        history.addFirst(new Heard(now, p));
        while (history.size() > KEEP_PACKETS) history.removeLast();
    }

    /** A position this station sent us by message (PositionShare). Kept if it is the newest. */
    void sharedPosition(long t, AprsPacket p) {
        if (count == 0) firstHeard = t;
        if (p.type == AprsPacket.Type.OBJECT || p.type == AprsPacket.Type.ITEM) object = true;
        if (t >= lastPositionTime) { lastPosition = p; lastPositionTime = t; }
        if (t > lastHeard) lastHeard = t;
        if (last == null) last = p;
    }

    public char symTable() { return lastPosition != null ? lastPosition.symTable : '/'; }
    public char symCode() { return lastPosition != null ? lastPosition.symCode : ' '; }

    /** One line for the list: what this station said most recently. */
    public String summary() {
        AprsPacket p = last;
        StringBuilder sb = new StringBuilder();
        switch (p.type) {
            case MESSAGE:
                sb.append("Message to ").append(p.msgTo).append(": ").append(p.msgText);
                break;
            case STATUS:
                sb.append(p.status);
                break;
            case TELEMETRY: {
                // with the station's PARM/EQNS: its first two channels; without, the numbers mean little
                String t = telemetryDefs != null && telemetryDefs.any() && telemetry != null
                        ? Telemetry.brief(telemetry, telemetryDefs) : "";
                if (!t.isEmpty()) sb.append(t);
                else if (lastPosition != null && lastPosition.comment != null) sb.append(lastPosition.comment);
                else sb.append("Telemetry");
                break;
            }
            case OTHER:
                sb.append(p.raw.substring(p.raw.indexOf(':') + 1));
                break;
            default:
                if (p.killed) sb.append("Deleted. ");
                if (p.wx != null && !p.wx.summary().isEmpty()) sb.append(p.wx.summary()).append(". ");
                String sc = Format.speedCourse(p.speedKnots, p.courseDeg);
                if (!sc.isEmpty()) sb.append(sc).append(". ");
                if (p.miceStatus != null && !"Off Duty".equals(p.miceStatus)) sb.append(p.miceStatus).append(". ");
                if (p.comment != null) sb.append(p.comment);
        }
        return sb.toString().trim();
    }

    /** "over the radio", "to APRS-IS", "over the radio and to APRS-IS". */
    static String sentWords(AprsPacket q) {
        return q.sentRf && q.viaIs ? "over the radio and to APRS-IS" : q.sentRf ? "over the radio" : "to APRS-IS";
    }
}
